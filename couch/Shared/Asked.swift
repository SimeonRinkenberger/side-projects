import Foundation

/// Words on their way from Siri to Couch. Siri hands "ask Couch to…" to the add-on in Talk/, which has only seconds to live,
/// so it leaves the words here and wakes the app, which has time to see the job through.
struct Asked: Codable, Equatable {
    /// Siri's own, new each time something is said, even when it's the same words.
    var id: String
    var words: String
    var at = Date()
    /// The app has them.
    var taken = false

    static let group = "group.com.simeon.couch"
    static let session = "couch.wake."
    /// Older than this and nobody is waiting for it any more.
    static let fresh: TimeInterval = 120

    static var file: URL? { FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?.appending(path: "asked.json") }

    static var last: Asked? {
        guard let file, let d = try? Data(contentsOf: file) else { return nil }
        return try? JSONDecoder().decode(Asked.self, from: d)
    }

    /// False if the words couldn't be left. Siri asks the add-on about a request again when they say "send it", which still counts once.
    func leave() -> Bool {
        if let l = Self.last, l.id == id, l.words == words { return true }
        return save()
    }

    /// The words, the first time only.
    static func take(now: Date = Date()) -> String? {
        guard var a = last, !a.taken else { return nil }
        a.taken = true
        guard a.save(), now.timeIntervalSince(a.at) < fresh else { return nil }
        return a.words
    }

    private func save() -> Bool {
        guard let file = Self.file, let d = try? JSONEncoder().encode(self) else { return false }
        // Readable while the phone is locked, like the Claude key.
        return (try? d.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])) != nil
    }

    static func wakeSession(_ id: String) -> URLSessionConfiguration {
        let c = URLSessionConfiguration.background(withIdentifier: id)
        c.sharedContainerIdentifier = group
        c.sessionSendsLaunchEvents = true
        c.isDiscretionary = false
        return c
    }
}
