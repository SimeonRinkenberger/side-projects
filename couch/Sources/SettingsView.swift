import SwiftUI

struct SettingsView: View {
    /// A key from another phone's code, waiting for a yes.
    @Binding var offered: String?
    @Environment(\.dismiss) private var dismiss
    @State private var key = ""
    @State private var hasKey = Settings.claudeKey != nil
    @State private var address = Settings.tvAddress
    @State private var site = Settings.siteSearch
    @State private var checking = false
    @State private var sharing: String?
    @State private var results: [(ok: Bool, text: String)] = []

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if hasKey {
                        LabeledContent("Claude key", value: "Saved")
                        SwiftUI.Button("Share with another phone") { Task { if await KeyCode.ownerIsHere() { sharing = Settings.claudeKey } } }
                        SwiftUI.Button("Remove key", role: .destructive) { Settings.claudeKey = nil; hasKey = false }
                    } else {
                        SecureField("Paste your key", text: $key).accessibilityLabel("Claude key").textInputAutocapitalization(.never).autocorrectionDisabled()
                        Link("Get a key from the Claude Console", destination: URL(string: "https://platform.claude.com/keys/api-keys")!)
                    }
                } header: { Text("Claude") } footer: {
                    Text(hasKey ? "Stays in this phone's Keychain unless you share it." : "Or scan it from a phone that has one: there, open Couch's settings and tap Share with another phone. Pause, volume, Home and Back work without a key.")
                }
                Section {
                    TextField("192.168.1.20:8080", text: $address).accessibilityLabel("TV address").keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                } header: { Text("TV address") } footer: { Text("The TV's home screen shows it at the bottom.") }
                Section {
                    TextField("https://example.com/search?q={title}", text: $site, axis: .vertical).accessibilityLabel("Where you watch").keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                } header: { Text("Where you watch") } footer: {
                    Text("Your site's search page, with {title} where the title goes. Couch picks from the results and plays it. Leave it empty to have Claude find a page.")
                }
                Section("Say to Siri") {
                    Text("“Hey Siri, ask Couch”, then anything")
                    Text("“Hey Siri, play Arrival on Couch”")
                    Text("“Hey Siri, pause on Couch”")
                    Text("“Hey Siri, ask Couch to turn on the TV”")
                }
                Section {
                    SwiftUI.Button { Task { await check() } } label: { HStack { Text("Check the TV and key"); Spacer(); if checking { ProgressView() } } }.disabled(checking)
                    ForEach(results, id: \.text) { r in
                        Label(r.text, systemImage: r.ok ? "checkmark.circle.fill" : "exclamationmark.triangle.fill").foregroundStyle(r.ok ? .green : .orange)
                    }
                }
            }
            .navigationTitle("Couch")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { SwiftUI.Button("Done") { save(); dismiss() } } }
            .onDisappear(perform: save)
            .sheet(isPresented: Binding { sharing != nil } set: { if !$0 { sharing = nil } }) { ShareKeyView(key: sharing ?? "") }
            .alert("Use the Claude key you scanned?", isPresented: Binding { offered != nil } set: { if !$0 { offered = nil } }, presenting: offered) { k in
                SwiftUI.Button("Use this key") { key = ""; Settings.claudeKey = k; hasKey = Settings.claudeKey != nil; Task { await check() } }
                SwiftUI.Button("Cancel", role: .cancel) {}
            } message: { _ in Text((hasKey ? "It replaces the key on this phone. " : "") + "Only say yes if you just scanned it from someone you know.") }
        }
        .tint(.ember)
    }

    private func save() {
        if !key.isEmpty { Settings.claudeKey = key; key = ""; hasKey = Settings.claudeKey != nil }
        let changed = Settings.siteSearch != site
        Settings.tvAddress = address
        Settings.siteSearch = site
        if changed { Brain.shared.startOver() }
    }

    private func check() async {
        save()
        address = Settings.tvAddress
        checking = true
        results = []
        do {
            let tv = try await TV.connect()
            let version = await tv.state.version
            await tv.close()
            results.append(version >= 6 ? (true, "TV connected") : (false, "TV connected, but its Home app needs updating before Couch can use web pages"))
        } catch { results.append((false, error.localizedDescription)) }
        do {
            guard let k = Settings.claudeKey else { throw ClaudeError.noKey }
            try await Claude(key: k).check()
            results.append((true, "Claude key works"))
        } catch { results.append((false, error.localizedDescription)) }
        if !site.isEmpty, Settings.siteURL(for: "Arrival") == nil { results.append((false, "The site address needs {title} in it")) }
        checking = false
    }
}
