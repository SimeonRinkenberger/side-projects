import Foundation

/// The films and shows Siri knows by name. In one breath Siri only takes words an app gave it beforehand, so Couch
/// gives it what's popular now, from Apple's public charts, and whatever you've asked for before.
enum Titles {
    /// Apple allows an app about 1,000 phrases in all. This many titles, in each way of asking, leaves room for the rest.
    static let most = 100, mostShows = 60, mostOwn = 40

    static var all: [String] {
        // The first isn't a title, but it's said in the same place: "ask Couch to turn on the TV and play the next episode".
        merge(["the next episode"] + asked, with: Array(knownShows.prefix(10)) + popular + knownShows + knownFilms)
    }

    /// For "the next episode of…". Whatever you've asked for is in here too, films as well: Couch can't tell which is which.
    static var shows: [String] { merge(asked, with: Array(knownShows.prefix(10)) + popularShows + knownShows, most: mostShows) }

    /// Yours first. The charts' spelling wins: "the bear" is "The Bear".
    static func merge(_ own: [String], with charts: some Sequence<String>, most: Int = most) -> [String] {
        let spelled = Dictionary(charts.map { ($0.lowercased(), $0) }, uniquingKeysWith: { a, _ in a })
        var seen = Set<String>()
        return Array((own.map { spelled[$0.lowercased()] ?? $0 } + charts).filter { seen.insert($0.lowercased()).inserted }.prefix(most))
    }

    /// After something was asked for by name and it worked.
    static func remember(_ title: String) {
        let t = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard (2...40).contains(t.count), t.split(separator: " ").count <= 6 else { return }
        let before = Set(all + shows)
        asked = Array(([t] + asked.filter { $0.lowercased() != t.lowercased() }).prefix(mostOwn))
        if before != Set(all + shows) { CouchShortcuts.updateAppShortcutParameters() }
    }

    /// Every few days. Without the charts, the last ones do.
    static func refresh() async {
        let last = UserDefaults.standard.object(forKey: "titlesFrom") as? Date ?? .distantPast
        guard popularShows.isEmpty || Date().timeIntervalSince(last) > 3 * 24 * 3600 else { return }
        async let shows = chart("toptvseasons"), films = chart("topmovies")
        let (s, f) = await (shows, films)
        guard !s.isEmpty, !f.isEmpty else { return }
        // Turn about, so the cut at `most` takes from both.
        popular = (0..<max(s.count, f.count)).flatMap { i in [s, f].compactMap { i < $0.count ? $0[i] : nil } }
        popularShows = s
        UserDefaults.standard.set(Date(), forKey: "titlesFrom")
        CouchShortcuts.updateAppShortcutParameters()
    }

    private static func chart(_ name: String) async -> [String] {
        guard let u = URL(string: "https://itunes.apple.com/us/rss/\(name)/limit=100/json"),
              let (data, _) = try? await URLSession.shared.data(from: u) else { return [] }
        return titles(inChart: data)
    }

    /// A show's own name is in the artist field: its title there is "Lioness, Season 3".
    static func titles(inChart data: Data) -> [String] {
        let feed = (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["feed"] as? [String: Any]
        return (feed?["entry"] as? [[String: Any]] ?? []).compactMap { e in
            func label(_ k: String) -> String? { (e[k] as? [String: Any])?["label"] as? String }
            let kind = ((e["im:contentType"] as? [String: Any])?["attributes"] as? [String: Any])?["term"] as? String
            return (kind == "Movie" ? label("im:name") : label("im:artist")).map(plain).flatMap { $0.isEmpty ? nil : $0 }
        }
    }

    /// The way people say it: no "(2026)", no "Superfan Extended Episodes".
    static func plain(_ title: String) -> String {
        title.replacing(/\s*[(\[].*?[)\]]/, with: "")
            .replacing(/(?i)\s*[:,-]\s*[^:,-]*\b(season|series|edition|cut|episodes|collection|unrated|extended)\b.*$/, with: "")
            .trimmingCharacters(in: .whitespaces)
    }

    private static var asked: [String] {
        get { UserDefaults.standard.stringArray(forKey: "titlesAsked") ?? [] }
        set { UserDefaults.standard.set(newValue, forKey: "titlesAsked") }
    }
    private static var popular: [String] {
        get { UserDefaults.standard.stringArray(forKey: "titlesPopular") ?? [] }
        set { UserDefaults.standard.set(newValue, forKey: "titlesPopular") }
    }
    private static var popularShows: [String] {
        get { UserDefaults.standard.stringArray(forKey: "titlesPopularShows") ?? [] }
        set { UserDefaults.standard.set(newValue, forKey: "titlesPopularShows") }
    }

    /// The charts miss much of what only streams.
    private static let knownShows = [
        "Paradise", "Severance", "The Bear", "Silo", "The Last of Us", "Slow Horses", "Shrinking", "Ted Lasso", "The White Lotus", "Andor",
        "The Pitt", "Fallout", "Stranger Things", "The Office", "Friends", "Parks and Recreation", "Breaking Bad", "Better Call Saul",
        "Game of Thrones", "House of the Dragon", "Succession", "Bluey",
    ]
    private static let knownFilms = [
        "Arrival", "Interstellar", "Inception", "Dune", "The Martian", "Oppenheimer", "Top Gun Maverick", "The Dark Knight", "Knives Out", "Project Hail Mary",
    ]
}
