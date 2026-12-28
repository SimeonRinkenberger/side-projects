import AVFoundation
@preconcurrency import Speech

/// Turns speech into text while the button is held.
@MainActor
final class Listener {
    enum Failure: LocalizedError {
        case notAllowed, unavailable
        var errorDescription: String? {
            switch self {
            case .notAllowed: "Couch needs the microphone and speech recognition. Turn them on in Settings > Apps > Couch."
            case .unavailable: "Speech recognition isn't available right now."
            }
        }
    }

    private let engine = AVAudioEngine()
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?
    private(set) var text = ""
    private var finished: CheckedContinuation<Void, Never>?
    private var isFinal = false
    private var tapped = false

    /// True when both permissions are already given.
    static var allowed: Bool {
        SFSpeechRecognizer.authorizationStatus() == .authorized && AVAudioApplication.shared.recordPermission == .granted
    }

    static func askPermission() async -> Bool {
        let speech = await withCheckedContinuation { c in SFSpeechRecognizer.requestAuthorization { @Sendable status in c.resume(returning: status == .authorized) } }
        guard speech else { return false }
        return await AVAudioApplication.requestRecordPermission()
    }

    func start(hints: [String], heard: @escaping @MainActor (String) -> Void) throws {
        cancel()
        guard Self.allowed else { throw Failure.notAllowed }
        guard let recognizer = SFSpeechRecognizer(), recognizer.isAvailable else { throw Failure.unavailable }
        let audio = AVAudioSession.sharedInstance()
        try audio.setCategory(.record, mode: .measurement, options: .duckOthers)
        try audio.setActive(true, options: .notifyOthersOnDeactivation)

        let r = SFSpeechAudioBufferRecognitionRequest()
        r.shouldReportPartialResults = true
        r.taskHint = .search
        r.contextualStrings = hints
        r.requiresOnDeviceRecognition = recognizer.supportsOnDeviceRecognition
        request = r
        text = ""
        isFinal = false

        let input = engine.inputNode
        let format = input.outputFormat(forBus: 0)
        guard format.sampleRate > 0 else { throw Failure.unavailable }
        input.installTap(onBus: 0, bufferSize: 1024, format: format, block: Self.feed(r))
        tapped = true
        engine.prepare()
        do { try engine.start() } catch { cancel(); throw error }

        let id = ObjectIdentifier(r)
        task = recognizer.recognitionTask(with: r) { @Sendable [weak self] result, error in
            let words = result?.bestTranscription.formattedString, done = result?.isFinal ?? false || error != nil
            Task { @MainActor in
                guard let self, self.request.map(ObjectIdentifier.init) == id else { return }
                if let words, !words.isEmpty { self.text = words; heard(words) }
                if done { self.isFinal = true; self.finished?.resume(); self.finished = nil }
            }
        }
    }

    /// Made outside the main actor: the audio system calls it on a thread of its own.
    private nonisolated static func feed(_ r: SFSpeechAudioBufferRecognitionRequest) -> AVAudioNodeTapBlock {
        { buffer, _ in r.append(buffer) }
    }

    /// Stops the microphone and returns everything heard, waiting briefly for the last word to settle.
    func finish() async -> String {
        guard request != nil else { return "" }
        stopAudio()
        request?.endAudio()
        if !isFinal {
            let limit = Task { try await Task.sleep(for: .seconds(1.2)); finished?.resume(); finished = nil }
            await withCheckedContinuation { finished = $0 }
            limit.cancel()
        }
        let heard = text
        cancel()
        return heard
    }

    func cancel() {
        stopAudio()
        task?.cancel()
        task = nil
        request = nil
        finished?.resume()
        finished = nil
    }

    private func stopAudio() {
        // Not engine.isRunning: a phone call stops the engine but leaves the tap, and a second tap would crash.
        guard tapped else { return }
        tapped = false
        engine.stop()
        engine.inputNode.removeTap(onBus: 0)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
}
