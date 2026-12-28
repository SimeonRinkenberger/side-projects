import Intents

/// "Hey Siri, ask Couch to…" with anything after it. Siri takes that for a message to someone called Couch, which is the one
/// kind of request where it passes on every word, so Couch says it's a messages app and does what the message says.
final class Handler: INExtension, INSendMessageIntentHandling {
    func resolveRecipients(for intent: INSendMessageIntent, with completion: @escaping ([INSendMessageRecipientResolutionResult]) -> Void) {
        completion([.success(with: INPerson(personHandle: INPersonHandle(value: "couch", type: .unknown), nameComponents: nil, displayName: "Couch",
                                            image: nil, contactIdentifier: nil, customIdentifier: "couch"))])
    }

    func resolveContent(for intent: INSendMessageIntent, with completion: @escaping (INStringResolutionResult) -> Void) {
        completion(intent.content.map { .success(with: $0) } ?? .needsValue())
    }

    /// Siri always asks "send it?" next, and an app can't turn that off. So the TV starts now, and the answer doesn't matter.
    func confirm(intent: INSendMessageIntent, completion: @escaping (INSendMessageIntentResponse) -> Void) {
        guard let words = intent.content, Asked(id: intent.identifier ?? UUID().uuidString, words: words).leave() else {
            completion(.init(code: .failure, userActivity: nil))
            return
        }
        completion(.init(code: .ready, userActivity: nil))
        if Asked.last?.taken == false { wakeCouch() }
    }

    /// Only after a "yes, send it". By then Couch has the words, unless iOS wouldn't wake it: it doesn't for an app that was swiped away.
    func handle(intent: INSendMessageIntent, completion: @escaping (INSendMessageIntentResponse) -> Void) {
        let here = Asked.last?.taken == true
        completion(.init(code: here ? .success : .failureRequiringAppLaunch, userActivity: here ? nil : NSUserActivity(activityType: "INSendMessageIntent")))
    }

    /// iOS wakes an app when a download it's waiting for arrives, so this starts one: any answer at all will do.
    /// iOS would tell the add-on instead if it were still here, so it leaves while the download is on its way.
    private func wakeCouch() {
        let session = URLSession(configuration: Asked.wakeSession(Asked.session + UUID().uuidString))
        session.downloadTask(with: URL(string: "https://api.anthropic.com/")!).resume()
        session.getAllTasks { onTheirWay in
            if !onTheirWay.isEmpty { exit(0) }
            self.wakeCouch() // it's here already, so once more
        }
    }
}
