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
    /// So it gets an answer before that, and the job carries on: iOS gives the app about 30 seconds more.
    @MainActor
    static func answer(_ words: String, waiting seconds: TimeInterval = 24, brain: Brain = .shared) async -> Reply {
        let app = UIApplication.shared, stay = app.beginBackgroundTask()
        return await withCheckedContinuation { done in
            var answered = false
            func answer(_ r: Reply) {
                guard !answered else { return }
                answered = true
                done.resume(returning: r)
            }
            Task {
                defer { app.endBackgroundTask(stay) }
                do { answer(try await brain.handle(words, within: seconds + 26)) } catch { answer(Reply(text: error.localizedDescription)) }
            }
            Task { try? await Task.sleep(for: .seconds(seconds)); answer(Reply(text: "Still working on it. Watch the TV.")) }
        }
    }
}

/// The buttons worth saying in one breath: "Hey Siri, pause on Couch."
enum QuickButton: String, AppEnum {
    case pause, play, mute, home, back, louder, quieter

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Button"
    static let caseDisplayRepresentations: [QuickButton: DisplayRepresentation] = [
        .pause: "Pause", .play: "Resume", .mute: "Mute", .home: "Go home", .back: "Go back",
        .louder: DisplayRepresentation(title: "Volume up", synonyms: ["Louder", "Turn it up"]),
        .quieter: DisplayRepresentation(title: "Volume down", synonyms: ["Quieter", "Turn it down"]),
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
        do {
            let reply = try await Brain.shared.handle(button.rawValue, within: 25)
            return .result(dialog: "\(reply.text)")
        } catch {
            return .result(dialog: "\(error.localizedDescription)")
        }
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
    }
    static let shortcutTileColor = ShortcutTileColor.orange
}
