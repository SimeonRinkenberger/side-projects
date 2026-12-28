import SwiftUI

/// What the voice bar shows. Shared, so a request that came through Siri appears in the app too.
@MainActor
final class Voice: ObservableObject {
    static let shared = Voice()

    enum Phase: Equatable { case idle, listening, thinking, done(Reply), failed(String) }

    @Published private(set) var phase = Phase.idle
    @Published private(set) var heard = ""

    private let listener = Listener()
    private var run: Task<Void, Never>?
    private var quiet: Task<Void, Never>?
    private var pressedAt = Date.distantPast
    private var handsFree = false

    /// Finger down: listen. Or, if a tap left it listening, stop and go.
    func press() {
        if phase == .listening { handsFree = false; submitHeard(); return }
        pressedAt = Date()
        guard Listener.allowed else {
            Task { if !(await Listener.askPermission()) { phase = .failed(Listener.Failure.notAllowed.localizedDescription) } }
            return
        }
        run?.cancel()
        heard = ""
        handsFree = false
        do {
            try listener.start(hints: Self.hints) { [weak self] in self?.hear($0) }
            phase = .listening
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        } catch { phase = .failed(error.localizedDescription) }
    }

    /// Listen without a finger on the button, until they stop talking.
    func listen() {
        guard phase != .listening else { return }
        press()
        guard phase == .listening else { return }
        handsFree = true
        waitForQuiet(6)
    }

    /// Finger up: go. A quick tap instead keeps listening until they stop talking.
    func release() {
        guard phase == .listening, !handsFree else { return }
        if Date().timeIntervalSince(pressedAt) < 0.35 {
            handsFree = true
            waitForQuiet(6)
        } else {
            submitHeard()
        }
    }

    private func hear(_ words: String) {
        guard phase == .listening else { return }
        heard = words
        if handsFree { waitForQuiet(1.4) }
    }

    private func waitForQuiet(_ seconds: Double) {
        quiet?.cancel()
        quiet = Task {
            try? await Task.sleep(for: .seconds(seconds))
            if !Task.isCancelled { submitHeard() }
        }
    }

    private func submitHeard() {
        quiet?.cancel()
        phase = .thinking
        Task {
            let words = await listener.finish()
            if words.isEmpty { phase = .failed("I didn't hear anything. Hold the button while you talk.") } else { ask(words) }
        }
    }

    /// Typed, corrected, or from Siri with the app open.
    func ask(_ words: String) {
        run?.cancel()
        heard = words
        phase = .thinking
        run = Task {
            do {
                let reply = try await Awake.during { try await Brain.shared.handle(words) }
                guard !Task.isCancelled else { return }
                phase = .done(reply)
                UINotificationFeedbackGenerator().notificationOccurred(.success)
                // Make room for the remote again, once there's been time to read it or tap to fix it.
                guard !reply.wantsAnswer, reply.sources.isEmpty else { return }
                Task {
                    try? await Task.sleep(for: .seconds(9))
                    if phase == .done(reply) { phase = .idle }
                }
            } catch {
                guard !Task.isCancelled else { return }
                phase = .failed(error.localizedDescription)
                UINotificationFeedbackGenerator().notificationOccurred(.error)
            }
        }
    }

    /// Whether it worked. For a request that came in while the app is in the background.
    func askAndWait(_ words: String) async -> Bool {
        ask(words)
        await run?.value
        if case .failed = phase { return false }
        return true
    }

    func dismiss() {
        run?.cancel()
        listener.cancel()
        heard = ""
        phase = .idle
    }

    private static let hints = ["Couch", "YouTube", "Netflix", "Prime Video", "Tubi", "Plex", "sleep timer", "pause", "resume", "mute"]
}
