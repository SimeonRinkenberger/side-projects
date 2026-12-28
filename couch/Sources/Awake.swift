import AVFoundation
import UIKit

/// Keeps the app going while the TV gets on with a job. iOS stops an app about 30 seconds after Siri has its answer or the phone is
/// locked, and slow pages take longer than that. An app that's playing sound may carry on, so it plays silence, under anything else that's on.
@MainActor
enum Awake {
    private static var jobs = 0
    private static var silence: AVAudioPlayer?
    private static var again: Task<Void, Never>?
    private static var watching: [NSObjectProtocol] = []

    static func during<T>(_ job: () async throws -> T) async rethrows -> T {
        let app = UIApplication.shared, stay = app.beginBackgroundTask()
        jobs += 1
        if watching.isEmpty {
            // Never while it's on screen, where it isn't needed and would get in the microphone's way.
            watching = [on(UIApplication.didEnterBackgroundNotification) { play() }, on(UIApplication.willEnterForegroundNotification) { hush() }]
        }
        if app.applicationState == .background { play() }
        defer {
            jobs -= 1
            if jobs == 0 {
                watching.forEach(NotificationCenter.default.removeObserver)
                watching = []
                hush()
            }
            app.endBackgroundTask(stay)
        }
        return try await job()
    }

    private static func on(_ name: Notification.Name, _ act: @escaping @MainActor () -> Void) -> NSObjectProtocol {
        NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { _ in MainActor.assumeIsolated(act) }
    }

    private static func play() {
        guard silence == nil else { return }
        do {
            try AVAudioSession.sharedInstance().setCategory(.playback, options: .mixWithOthers)
            try AVAudioSession.sharedInstance().setActive(true)
            silence = try AVAudioPlayer(data: second)
            silence?.numberOfLoops = -1
            silence?.play()
        } catch { silence = nil }
        // Siri may still be talking, or start to, and then sound has to wait. Look again until it's on.
        guard again == nil else { return }
        again = Task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(2))
                guard !Task.isCancelled, silence?.isPlaying != true else { continue }
                silence = nil
                play()
            }
        }
    }

    private static func hush() {
        again?.cancel()
        again = nil
        guard silence != nil else { return }
        silence?.stop()
        silence = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    /// One second of silence, as a WAV file: 8,000 samples of 8 bits, where 128 is no sound.
    private static let second: Data = {
        func n(_ v: UInt32, _ bytes: Int) -> [UInt8] { (0..<bytes).map { UInt8(truncatingIfNeeded: v >> (8 * $0)) } }
        let head = Array("RIFF".utf8) + n(36 + 8000, 4) + Array("WAVEfmt ".utf8) + n(16, 4) + n(1, 2) + n(1, 2) + n(8000, 4) + n(8000, 4) + n(1, 2) + n(8, 2)
        return Data(head + Array("data".utf8) + n(8000, 4) + [UInt8](repeating: 128, count: 8000))
    }()
}
