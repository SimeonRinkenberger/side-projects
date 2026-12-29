import AppIntents

/// "Hey Siri, search Couch for something funny." Meant to pass on every word after "for". Apple opens the app for a search.
/// In the simulator Apple's servers still answer that Couch doesn't support it. Not tried on an iPhone yet.
struct SearchCouch: ShowInAppSearchResultsIntent {
    static let title: LocalizedStringResource = "Search Couch"
    static let searchScopes: [StringSearchScope] = [.general, .movies, .tv]

    @Parameter(title: "Request")
    var criteria: StringSearchCriteria

    @MainActor
    func perform() async throws -> some IntentResult {
        Voice.shared.ask(criteria.term)
        return .result()
    }
}
