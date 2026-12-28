import Intents
import SwiftUI
import WebKit

struct MainView: View {
    @State private var showSettings = Settings.claudeKey == nil
    @AppStorage("tvAddress") private var address = Settings.tvAddress // follows Settings as soon as it is saved
    @State private var reload = 0
    @State private var offeredKey: String?
    @Environment(\.scenePhase) private var scene

    var body: some View {
        RemotePage(address: address, reload: reload)
            .ignoresSafeArea(.container, edges: .top)
            .ignoresSafeArea(.keyboard)
            .safeAreaInset(edge: .bottom, spacing: 0) { VoiceBar(showSettings: $showSettings) }
            .background(Color.night.ignoresSafeArea())
            .sheet(isPresented: $showSettings) { SettingsView(offered: $offeredKey) }
            .onOpenURL { if let k = KeyCode.key(from: $0) { offeredKey = k; showSettings = true } }
            .onChange(of: scene) { _, now in if now == .active { reload += 1; getSiriReady(); takeUpAsked() } }
            .onChange(of: showSettings) { getSiriReady() }
    }

    /// Siri opened the app to get something done, because it couldn't be woken.
    private func takeUpAsked() { if let words = Asked.take() { Voice.shared.ask(words) } }

    /// "Play … on Couch" needs a yes to Siri, and "open … on Couch" needs the names of the TV's apps.
    private func getSiriReady() {
        guard !showSettings else { return }
        // Asking without the entitlement crashes, and the installer may have built without it.
        let canPlay = !(Bundle.main.object(forInfoDictionaryKey: "SiriEntitlements") as? String ?? "").isEmpty
        if canPlay, INPreferences.siriAuthorizationStatus() == .notDetermined { INPreferences.requestSiriAuthorization { _ in } }
        Task { await Titles.refresh() }
        Task {
            guard let tv = try? await TV.connect() else { return }
            Settings.tvApps = await tv.apps()
            await tv.close()
        }
    }
}

/// The TV's own remote page (the TV serves it), so the app and the browser remote never drift apart.
struct RemotePage: UIViewRepresentable {
    let address: String
    let reload: Int

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> WKWebView {
        let w = WKWebView()
        w.navigationDelegate = context.coordinator
        w.isOpaque = false
        w.backgroundColor = .clear
        w.scrollView.bounces = false
        w.scrollView.contentInsetAdjustmentBehavior = .never
        return w
    }

    func updateUIView(_ w: WKWebView, context: Context) {
        let c = context.coordinator
        if c.address != address { c.address = address; c.load(w) } else if c.reload != reload, !c.loaded { c.load(w) }
        c.reload = reload
    }

    @MainActor
    final class Coordinator: NSObject, WKNavigationDelegate {
        var address = "", reload = 0, loaded = false
        private var retry: Task<Void, Never>?

        func load(_ w: WKWebView) {
            retry?.cancel()
            loaded = false
            guard let u = URL(string: "http://\(address)/") else { return }
            w.load(URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 6))
        }

        func webView(_ w: WKWebView, didFinish n: WKNavigation!) { if w.url?.host != nil { loaded = true } }
        func webView(_ w: WKWebView, didFail n: WKNavigation!, withError e: Error) { failed(w, e) }
        func webView(_ w: WKWebView, didFailProvisionalNavigation n: WKNavigation!, withError e: Error) { failed(w, e) }
        func webViewWebContentProcessDidTerminate(_ w: WKWebView) { load(w) }

        /// The TV is off: say so, and keep trying until it's back.
        private func failed(_ w: WKWebView, _ e: Error) {
            guard (e as NSError).code != NSURLErrorCancelled else { return }
            w.loadHTMLString("""
            <meta name=viewport content="width=device-width,initial-scale=1,viewport-fit=cover">
            <body style="margin:0;height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;text-align:center;
            padding:0 36px;box-sizing:border-box;background:#0A0B18;color:#A9A3C6;font:16px/1.45 -apple-system">
            <div style="font-size:21px;color:#F4F1FA;margin-bottom:8px">Can't reach the TV</div>
            If it's off, turn it on with its own remote. Your phone needs to be on the same Wi-Fi. This connects by itself.</body>
            """, baseURL: nil)
            retry = Task { [weak self, weak w] in
                try? await Task.sleep(for: .seconds(4))
                if !Task.isCancelled, let w { self?.load(w) }
            }
        }
    }
}

struct VoiceBar: View {
    @Binding var showSettings: Bool
    @ObservedObject private var voice = Voice.shared
    @State private var typing = false
    @State private var draft = ""
    @FocusState private var focused: Bool

    var body: some View {
        VStack(spacing: 10) {
            if typing { typeField } else { bubble }
            HStack(spacing: 12) {
                round("keyboard", "Type a request") { edit("") }
                talk
                round("gearshape", "Settings") { showSettings = true }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(Color.night)
        .overlay(alignment: .top) { Rectangle().fill(.white.opacity(0.09)).frame(height: 1) }
        .animation(.snappy(duration: 0.2), value: voice.phase)
        .animation(.snappy(duration: 0.2), value: typing)
    }

    private var listening: Bool { voice.phase == .listening }

    private var talk: some View {
        HStack(spacing: 10) {
            Image(systemName: listening ? "waveform" : "mic.fill").symbolEffect(.variableColor.iterative, isActive: listening)
            Text(listening ? "Listening" : "Hold to talk")
        }
        .font(.system(size: 17, weight: .semibold))
        .foregroundStyle(.white)
        .frame(maxWidth: .infinity, minHeight: 54)
        .background(Color.ember.opacity(listening ? 1 : 0.88), in: .capsule)
        .scaleEffect(listening ? 1.03 : 1)
        .contentShape(.capsule)
        .modifier(HoldGesture(down: { typing = false; voice.press() }, up: voice.release))
        .accessibilityElement()
        .accessibilityLabel(listening ? "Stop listening" : "Talk to the TV")
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { voice.press(); voice.release() }
    }

    @ViewBuilder private var bubble: some View {
        switch voice.phase {
        case .idle: EmptyView()
        case .listening:
            card { Text(voice.heard.isEmpty ? "Say a film, an app, or “turn off in 45 minutes”" : voice.heard).foregroundStyle(voice.heard.isEmpty ? Color.dim : .cream) }
        case .thinking:
            card { heardLine; HStack(spacing: 8) { ProgressView().controlSize(.small); Text("Working on it").foregroundStyle(Color.dim) } }
        case .done(let reply):
            card {
                heardLine
                Text(reply.text).foregroundStyle(Color.cream)
                ForEach(reply.sources.prefix(2), id: \.self) { s in
                    Link(destination: s.url) { Label(s.title, systemImage: "link").lineLimit(1) }.font(.footnote).tint(.dim)
                }
            }
        case .failed(let why):
            card { heardLine; Text(why).foregroundStyle(Color.ember) }
        }
    }

    /// What it heard. One tap fixes it.
    @ViewBuilder private var heardLine: some View {
        if !voice.heard.isEmpty {
            SwiftUI.Button { edit(voice.heard) } label: {
                HStack(spacing: 6) { Text("“\(voice.heard)”").lineLimit(2).multilineTextAlignment(.leading); Image(systemName: "pencil") }
                    .font(.subheadline).foregroundStyle(Color.dim)
            }
            .accessibilityLabel("You said \(voice.heard). Edit")
        }
    }

    private func card(@ViewBuilder _ content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 6, content: content)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.trailing, 28)
            .padding(14)
            .background(Color.panel, in: .rect(cornerRadius: 18))
            .overlay(alignment: .topTrailing) {
                SwiftUI.Button { voice.dismiss() } label: { Image(systemName: "xmark").font(.footnote.bold()).foregroundStyle(Color.dim).frame(width: 44, height: 44) }
                    .accessibilityLabel("Close")
            }
            .transition(.move(edge: .bottom).combined(with: .opacity))
    }

    private var typeField: some View {
        HStack(spacing: 8) {
            TextField("What should the TV do?", text: $draft)
                .focused($focused)
                .submitLabel(.go)
                .onSubmit(sendDraft)
                .padding(.horizontal, 16)
                .frame(height: 48)
                .background(Color.panel, in: .capsule)
            SwiftUI.Button("Cancel") { typing = false }.foregroundStyle(Color.dim)
        }
    }

    private func edit(_ words: String) { draft = words; typing = true; focused = true }

    private func sendDraft() {
        typing = false
        let words = draft.trimmingCharacters(in: .whitespacesAndNewlines)
        if !words.isEmpty { voice.ask(words) }
    }

    private func round(_ icon: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        SwiftUI.Button(action: action) {
            Image(systemName: icon).font(.system(size: 18)).foregroundStyle(Color.cream).frame(width: 50, height: 50).background(Color.panel, in: .circle)
        }
        .accessibilityLabel(label)
    }
}

/// Finger down and finger up, each once.
private struct HoldGesture: ViewModifier {
    let down: () -> Void, up: () -> Void
    @GestureState private var held = false

    func body(content: Content) -> some View {
        content
            .gesture(DragGesture(minimumDistance: 0).updating($held) { _, h, _ in h = true })
            .onChange(of: held) { _, now in now ? down() : up() }
    }
}
