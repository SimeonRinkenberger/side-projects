import AppIntents
import UIKit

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
        let reply = await Self.answer(request)
        // Claude asked something back: Siri says it and listens for the answer.
        if reply.wantsAnswer { throw $request.needsValueError("\(reply.text)") }
        return .result(dialog: "\(reply.text)")
    }
}

extension AskCouch {
    /// Siri gives up on an app after about 30 seconds, and a job on a web page can take longer.
    /// So it gets an answer before that, and the job carries on.
    @MainActor
    static func answer(_ words: String, waiting seconds: TimeInterval = 24, brain: Brain = .shared) async -> Reply {
        await withCheckedContinuation { done in
            var answered = false
            func answer(_ r: Reply) {
                guard !answered else { return }
                answered = true
                done.resume(returning: r)
            }
            Task {
                await Awake.during {
                    do { answer(try await brain.handle(words)) } catch { answer(Reply(text: error.localizedDescription)) }
                }
            }
            Task { try? await Task.sleep(for: .seconds(seconds)); answer(Reply(text: "Still working on it. Watch the TV.")) }
        }
    }
}

/// The buttons worth saying in one breath: "Hey Siri, pause on Couch."
enum QuickButton: String, AppEnum {
    case pause, play, mute, home, back, louder, quieter
    /// Not real buttons, but things worth saying in one go. Claude does them.
    case nextEpisode = "play the next episode", previousEpisode = "play the previous episode", startOver = "start this over from the beginning"
    case skipIntro = "skip the intro", ahead = "skip ahead 30 seconds", rewind = "go back 30 seconds"
    case fullScreen = "make the video full screen", subtitlesOn = "turn on subtitles", subtitlesOff = "turn off subtitles"

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Button"
    static let caseDisplayRepresentations: [QuickButton: DisplayRepresentation] = [
        .pause: "Pause", .play: "Resume", .mute: "Mute", .home: "Go home", .back: "Go back",
        .louder: DisplayRepresentation(title: "Volume up", synonyms: ["Louder", "Turn it up"]),
        .nextEpisode: DisplayRepresentation(title: "Play the next episode", synonyms: ["Next episode", "Play next episode", "Go to the next episode", "Skip to the next episode"]),
        .quieter: DisplayRepresentation(title: "Volume down", synonyms: ["Quieter", "Turn it down"]),
        .previousEpisode: DisplayRepresentation(title: "Play the previous episode", synonyms: ["Previous episode", "Play the last episode", "Go back an episode"]),
        .startOver: DisplayRepresentation(title: "Start over", synonyms: ["Start it over", "Start from the beginning", "Restart it"]),
        .skipIntro: DisplayRepresentation(title: "Skip the intro", synonyms: ["Skip intro"]),
        .ahead: DisplayRepresentation(title: "Skip ahead", synonyms: ["Fast forward", "Skip forward", "Go forward"]),
        .rewind: DisplayRepresentation(title: "Rewind", synonyms: ["Skip back", "Go back a bit", "Go back 30 seconds"]),
        .fullScreen: DisplayRepresentation(title: "Make it full screen", synonyms: ["Full screen", "Go full screen"]),
        .subtitlesOn: DisplayRepresentation(title: "Turn on subtitles", synonyms: ["Turn subtitles on", "Subtitles on", "Turn on captions"]),
        .subtitlesOff: DisplayRepresentation(title: "Turn off subtitles", synonyms: ["Turn subtitles off", "Subtitles off", "Turn off captions"]),
    ]
}

struct PressOnCouch: AppIntent {
    static let title: LocalizedStringResource = "Press a TV button"
    static let supportedModes: IntentModes = .background

    @Parameter(title: "Button")
    var button: QuickButton

    static var parameterSummary: some ParameterSummary { Summary("\(\.$button) on the TV") }

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        .result(dialog: "\(await AskCouch.answer(button.rawValue).text)")
    }
}

/// On and off are their own actions, because Siri otherwise goes looking for a smart-home TV.
struct TurnOnCouch: AppIntent {
    static let title: LocalizedStringResource = "Turn on the TV"
    static let supportedModes: IntentModes = .background

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        do {
            return .result(dialog: "\(try await Brain.shared.handle("turn on", within: 25).text)")
        } catch {
            return .result(dialog: "\(error.localizedDescription)")
        }
    }
}

struct TurnOffCouch: AppIntent {
    static let title: LocalizedStringResource = "Turn off the TV"
    static let supportedModes: IntentModes = .background

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        do {
            return .result(dialog: "\(try await Brain.shared.handle("turn off", within: 25).text)")
        } catch {
            return .result(dialog: "\(error.localizedDescription)")
        }
    }
}

/// "Hey Siri, open YouTube on Couch." The apps are the ones the TV listed last time.
struct TVAppChoice: AppEntity {
    let id: String
    let name: String

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "TV app"
    static let defaultQuery = Choices()
    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(name)") }

    struct Choices: EntityQuery {
        func entities(for ids: [String]) async throws -> [TVAppChoice] { try await suggestedEntities().filter { ids.contains($0.id) } }
        func suggestedEntities() async throws -> [TVAppChoice] { Settings.tvApps.map { TVAppChoice(id: $0.pkg, name: $0.label) } }
    }
}

struct OpenOnCouch: AppIntent {
    static let title: LocalizedStringResource = "Open a TV app"
    static let supportedModes: IntentModes = .background

    @Parameter(title: "App")
    var app: TVAppChoice

    static var parameterSummary: some ParameterSummary { Summary("Open \(\.$app) on the TV") }

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        do {
            return .result(dialog: "\(try await Brain.shared.open(TVApp(label: app.name, pkg: app.id)).text)")
        } catch {
            return .result(dialog: "\(error.localizedDescription)")
        }
    }
}

/// Opens Couch already listening, for anything Siri won't take in one breath. Made for a double tap on the back of the phone.
struct ListenOnCouch: AppIntent {
    static let title: LocalizedStringResource = "Listen"
    static let description = IntentDescription("Opens Couch with the microphone on. Say what you want, all in one go.")
    static let supportedModes: IntentModes = .foreground

    @MainActor
    func perform() async throws -> some IntentResult {
        // The microphone won't start until Couch is really on screen.
        for _ in 0..<30 where UIApplication.shared.applicationState != .active { try await Task.sleep(for: .milliseconds(100)) }
        Voice.shared.listen()
        return .result()
    }
}

/// A film or show Siri knows by name. Siri takes only words it was told about in one breath, so these are the ones worth telling it.
struct WatchTitle: AppEntity {
    let id: String

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Film or show"
    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(id)") }
    static let defaultQuery = Lookup()

    struct Lookup: EntityStringQuery {
        func entities(for ids: [String]) async throws -> [WatchTitle] { ids.map(WatchTitle.init) }
        /// Any title will do when Siri asks for one: finding it is Claude's job.
        func entities(matching said: String) async throws -> [WatchTitle] { [WatchTitle(id: said)] }
        func suggestedEntities() async throws -> [WatchTitle] { Titles.all.map(WatchTitle.init) }
    }
}

/// "Hey Siri, ask Couch to turn on the TV and play Paradise", all in one breath.
struct PlayOnCouch: AppIntent {
    static let title: LocalizedStringResource = "Play a film or show"
    static let supportedModes: IntentModes = .background

    @Parameter(title: "Title", requestValueDialog: "Play what?")
    var show: WatchTitle

    static var parameterSummary: some ParameterSummary { Summary("Play \(\.$show) on the TV") }

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        .result(dialog: "\(await AskCouch.answer("Play \(show.id)").text)")
    }
}

/// The same, for shows only: "the next episode of…" once for every film would use up Apple's limit.
struct WatchShow: AppEntity {
    let id: String

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Show"
    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(id)") }
    static let defaultQuery = ShowLookup()

    struct ShowLookup: EntityStringQuery {
        func entities(for ids: [String]) async throws -> [WatchShow] { ids.map(WatchShow.init) }
        func entities(matching said: String) async throws -> [WatchShow] { [WatchShow(id: said)] }
        func suggestedEntities() async throws -> [WatchShow] { Titles.shows.map(WatchShow.init) }
    }
}

/// "Hey Siri, ask Couch to play the next episode of Paradise." Without this Siri takes it for "play Paradise" and drops the rest.
struct NextOnCouch: AppIntent {
    static let title: LocalizedStringResource = "Play a show's next episode"
    static let supportedModes: IntentModes = .background

    @Parameter(title: "Show", requestValueDialog: "Of which show?")
    var show: WatchShow

    static var parameterSummary: some ParameterSummary { Summary("Play the next episode of \(\.$show) on the TV") }

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        .result(dialog: "\(await AskCouch.answer("Play the next episode of \(show.id)").text)")
    }
}

/// "Hey Siri, turn off Couch in 45 minutes."
enum SleepTime: String, AppEnum {
    case m15, m30, m45, m60, m90, m120, never

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Sleep timer"
    static let caseDisplayRepresentations: [SleepTime: DisplayRepresentation] = [
        .m15: DisplayRepresentation(title: "15 minutes", synonyms: ["fifteen minutes", "a quarter of an hour"]),
        .m30: DisplayRepresentation(title: "30 minutes", synonyms: ["thirty minutes", "half an hour"]),
        .m45: DisplayRepresentation(title: "45 minutes", synonyms: ["forty five minutes"]),
        .m60: DisplayRepresentation(title: "1 hour", synonyms: ["an hour", "one hour", "60 minutes"]),
        .m90: DisplayRepresentation(title: "90 minutes", synonyms: ["an hour and a half", "ninety minutes"]),
        .m120: DisplayRepresentation(title: "2 hours", synonyms: ["two hours", "120 minutes"]),
        .never: DisplayRepresentation(title: "Never", synonyms: ["Off"]),
    ]
    var minutes: Int { Int(rawValue.dropFirst()) ?? 0 }
}

struct SleepOnCouch: AppIntent {
    static let title: LocalizedStringResource = "Set a sleep timer"
    static let supportedModes: IntentModes = .background

    @Parameter(title: "Turn off in", requestValueDialog: "In how long?")
    var time: SleepTime

    static var parameterSummary: some ParameterSummary { Summary("Turn off the TV in \(\.$time)") }

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        do {
            return .result(dialog: "\(try await Brain.shared.sleep(in: time.minutes).text)")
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
            "Ask \(.applicationName) something",
            "Find something on \(.applicationName)",
            "Play something on \(.applicationName)",
            "Watch something on \(.applicationName)",
        ], shortTitle: "Ask Couch", systemImageName: "waveform")
        // Second, so it's easy to find in the Shortcuts app, above all the titles.
        AppShortcut(intent: ListenOnCouch(), phrases: [
            "Listen with \(.applicationName)",
            "Start listening with \(.applicationName)",
        ], shortTitle: "Listen", systemImageName: "mic.fill")
        AppShortcut(intent: TurnOnCouch(), phrases: [
            "Turn on \(.applicationName)",
            "Turn \(.applicationName) on",
            "Wake up \(.applicationName)",
            "Wake \(.applicationName)",
            "Turn on the TV with \(.applicationName)",
            "Ask \(.applicationName) to turn on",
            "Ask \(.applicationName) to turn on the TV",
            "Tell \(.applicationName) to turn on the TV",
        ], shortTitle: "Turn on the TV", systemImageName: "power")
        AppShortcut(intent: TurnOffCouch(), phrases: [
            "Turn off \(.applicationName)",
            "Turn \(.applicationName) off",
            "Turn off the TV with \(.applicationName)",
            "Ask \(.applicationName) to turn off",
            "Ask \(.applicationName) to turn off the TV",
            "Tell \(.applicationName) to turn off the TV",
        ], shortTitle: "Turn off the TV", systemImageName: "power")
        AppShortcut(intent: PressOnCouch(), phrases: [
            "\(\.$button) on \(.applicationName)",
            "\(\.$button) with \(.applicationName)",
            "Ask \(.applicationName) to \(\.$button)",
            "Tell \(.applicationName) to \(\.$button)",
        ], shortTitle: "Press a button", systemImageName: "playpause.fill")
        AppShortcut(intent: OpenOnCouch(), phrases: [
            "Open \(\.$app) on \(.applicationName)",
            "Open \(\.$app) with \(.applicationName)",
            "Ask \(.applicationName) to open \(\.$app)",
            "Tell \(.applicationName) to open \(\.$app)",
            "Put \(\.$app) on \(.applicationName)",
        ], shortTitle: "Open a TV app", systemImageName: "square.grid.2x2.fill")
        AppShortcut(intent: SleepOnCouch(), phrases: [
            "Turn off \(.applicationName) in \(\.$time)",
            "Ask \(.applicationName) to turn off in \(\.$time)",
            "Tell \(.applicationName) to turn off in \(\.$time)",
            "Set a \(\.$time) sleep timer on \(.applicationName)",
            "Set a sleep timer on \(.applicationName)",
        ], shortTitle: "Sleep timer", systemImageName: "moon.zzz.fill")
        AppShortcut(intent: NextOnCouch(), phrases: [
            "Ask \(.applicationName) to play the next episode of \(\.$show)",
            "Ask \(.applicationName) to turn on the TV and play the next episode of \(\.$show)",
            "Ask \(.applicationName) to turn my TV on and play the next episode of \(\.$show)",
            "Tell \(.applicationName) to play the next episode of \(\.$show)",
            "Ask \(.applicationName) to pull up the next episode of \(\.$show)",
            "Ask \(.applicationName) to turn the TV on and play the next episode of \(\.$show)",
        ], shortTitle: "Next episode", systemImageName: "forward.end.fill")
        // Last: past Apple's limit Siri drops whatever comes at the end, and a missing title does the least harm.
        AppShortcut(intent: PlayOnCouch(), phrases: [
            // Each of these counts once for every title: see Titles.most. None ends in "on Couch", because
            // Siri offers those to media apps instead: see PlayRequests.
            "Ask \(.applicationName) to play \(\.$show)",
            "Ask \(.applicationName) to turn on the TV and play \(\.$show)",
            "Ask \(.applicationName) to turn my TV on and play \(\.$show)",
            "Tell \(.applicationName) to play \(\.$show)",
        ], shortTitle: "Play something", systemImageName: "play.tv.fill")
    }
    static let shortcutTileColor = ShortcutTileColor.orange
}
