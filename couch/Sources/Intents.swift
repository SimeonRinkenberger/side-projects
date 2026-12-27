import AppIntents

/// "Hey Siri, ask Couch" → "What should the TV do?" → anything at all. Works from the lock screen, without opening the app.
struct AskCouch: AppIntent {
    static let title: LocalizedStringResource = "Ask Couch"
    static let description = IntentDescription("Say what you want on the TV: a film, an app, the volume, a sleep timer.")
    static let supportedModes: IntentModes = .background

    @Parameter(title: "Request", requestValueDialog: "What should the TV do?")
    var request: String

    static var parameterSummary: some ParameterSummary { Summary("Ask Couch \(\.$request)") }

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let reply: Reply
        do {
            // Siri gives up on an app after about 30 seconds.
            reply = try await Brain.shared.handle(request, within: 25)
        } catch {
            return .result(dialog: "\(error.localizedDescription)")
        }
        // Claude asked something back: Siri says it and listens for the answer.
        if reply.wantsAnswer { throw $request.needsValueError("\(reply.text)") }
        return .result(dialog: "\(reply.text)")
    }
}

/// "Hey Siri, play Arrival on Couch", in one go. iOS opens the app for this one.
struct PlayOnCouch: PlayVideoIntent {
    static let title: LocalizedStringResource = "Play on the TV"
    static let supportedCategories: [VideoCategory] = [.movies, .tv, .freeform]

    @Parameter(title: "Title")
    var term: String

    @MainActor
    func perform() async throws -> some IntentResult {
        Voice.shared.ask("Find \(term)")
        return .result()
    }
}

/// "Hey Siri, search Couch for Arrival."
struct SearchCouch: ShowInAppSearchResultsIntent {
    static let title: LocalizedStringResource = "Find on the TV"
    static let searchScopes: [StringSearchScope] = [.movies, .tv, .general]

    @Parameter(title: "Search")
    var criteria: StringSearchCriteria

    @MainActor
    func perform() async throws -> some IntentResult {
        Voice.shared.ask("Find \(criteria.term)")
        return .result()
    }
}

/// The buttons worth saying in one breath: "Hey Siri, pause on Couch."
enum QuickButton: String, AppEnum {
    case pause, play, mute, home, back, louder, quieter, on, off

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Button"
    static let caseDisplayRepresentations: [QuickButton: DisplayRepresentation] = [
        .pause: "Pause", .play: "Resume", .mute: "Mute", .home: "Go home", .back: "Go back",
        .louder: DisplayRepresentation(title: "Volume up", synonyms: ["Louder", "Turn it up"]),
        .quieter: DisplayRepresentation(title: "Volume down", synonyms: ["Quieter", "Turn it down"]),
        .on: DisplayRepresentation(title: "Turn on", synonyms: ["Turn on the TV", "Wake up"]),
        .off: DisplayRepresentation(title: "Turn off", synonyms: ["Turn off the TV"]),
    ]

    var said: String {
        switch self {
        case .on: "turn on"
        case .off: "turn off"
        default: rawValue
        }
    }
}

struct PressOnCouch: AppIntent {
    static let title: LocalizedStringResource = "Press a TV button"
    static let supportedModes: IntentModes = .background

    @Parameter(title: "Button")
    var button: QuickButton

    static var parameterSummary: some ParameterSummary { Summary("\(\.$button) on the TV") }

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        do {
            let reply = try await Brain.shared.handle(button.said, within: 25)
            return .result(dialog: "\(reply.text)")
        } catch {
            return .result(dialog: "\(error.localizedDescription)")
        }
    }
}

struct CouchShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: AskCouch(), phrases: [
            "Ask \(.applicationName)",
            "Talk to \(.applicationName)",
            "Tell \(.applicationName)",
            "Hey \(.applicationName)",
            "Use \(.applicationName)",
        ], shortTitle: "Ask Couch", systemImageName: "waveform")
        AppShortcut(intent: PressOnCouch(), phrases: [
            "\(\.$button) on \(.applicationName)",
            "\(\.$button) with \(.applicationName)",
            "Ask \(.applicationName) to \(\.$button)",
            "Tell \(.applicationName) to \(\.$button)",
        ], shortTitle: "Press a button", systemImageName: "playpause.fill")
    }
    static let shortcutTileColor = ShortcutTileColor.orange
}
