import Intents
import SwiftUI

/// "Hey Siri, play Arrival on Couch", in one go. Siri hands anything with "play" to media apps, and this is how
/// Couch says it's one. iOS runs the app in the background for it.
final class PlayRequests: NSObject, UIApplicationDelegate, INPlayMediaIntentHandling {
    func application(_ application: UIApplication, handlerFor intent: INIntent) -> Any? {
        intent is INPlayMediaIntent ? self : nil
    }

    /// Any title will do: finding it is Claude's job.
    func resolveMediaItems(for intent: INPlayMediaIntent, with completion: @escaping ([INPlayMediaMediaItemResolutionResult]) -> Void) {
        guard let title = Self.title(intent) else {
            completion([INPlayMediaMediaItemResolutionResult(mediaItemResolutionResult: .notRequired())])
            return
        }
        completion([.success(with: INMediaItem(identifier: title, title: title, type: .movie, artwork: nil))])
    }

    /// Siri waits about ten seconds. A slower request carries on after it has answered.
    func handle(intent: INPlayMediaIntent, completion: @escaping (INPlayMediaIntentResponse) -> Void) {
        // Nothing named means "carry on": "Hey Siri, play on Couch."
        let words = Self.title(intent).map { "Play \($0)" } ?? "play"
        Task { @MainActor in
            let app = UIApplication.shared, stay = app.beginBackgroundTask()
            defer { app.endBackgroundTask(stay) }
            var answered = false
            func answer(_ code: INPlayMediaIntentResponseCode) {
                guard !answered else { return }
                answered = true
                completion(INPlayMediaIntentResponse(code: code, userActivity: nil))
            }
            Task { try? await Task.sleep(for: .seconds(7)); answer(.success) }
            answer(await Voice.shared.askAndWait(words) ? .success : .failure)
        }
    }

    /// What Siri also calls Couch, such as the site you watch on.
    static let otherNames = (Bundle.main.object(forInfoDictionaryKey: "INAlternativeAppNames") as? [[String: String]] ?? []).compactMap { $0["INAlternativeAppName"] }

    static func title(_ intent: INPlayMediaIntent) -> String? {
        let s = intent.mediaSearch
        let named = intent.mediaItems?.first?.title ?? s?.mediaName ?? s?.artistName ?? s?.genreNames?.first
        return named.map(clean).flatMap { $0.isEmpty ? nil : $0 }
    }

    /// Siri sometimes takes the app's name for part of the title: "Arrival with Couch".
    static func clean(_ title: String) -> String {
        var t = title.replacing(/(?i)\s+(?:on|with|in|using)\s+(?:the\s+)?couch(?:\s+(?:app|remote))?\s*$/, with: "").trimmingCharacters(in: .whitespaces)
        for name in otherNames where t.lowercased().hasSuffix(" on " + name.lowercased()) { t = String(t.dropLast(name.count + 4)) }
        return t
    }
}
