import Foundation

struct Reply: Equatable {
    var text: String
    /// Claude asked something back ("Which one?"), so Siri should keep listening.
    var wantsAnswer = false
    /// Pages Claude's answer came from.
    var sources: [Source] = []
    struct Source: Equatable, Hashable { let title: String; let url: URL }
}

/// Turns what someone said into things the TV does. Claude picks the actions; this carries them out.
@MainActor
final class Brain {
    static let shared = Brain()

    /// The conversation so far, exactly as sent and received, so "the second one" makes sense a minute later.
    /// Claude's thinking blocks are tied to everything before them, so it's only ever added to, or dropped whole.
    private var messages: [[String: Any]] = []
    private var system = ""
    private var tools: [[String: Any]] = []
    /// Pages from the TV's own memory that Claude has been told about, so it may open them.
    private var seen: Set<String> = []
    private var lastUsed = Date.distantPast
    private var claudeBase = Claude.defaultBase

    static let memory: TimeInterval = 10 * 60
    private static let maxTurns = 25, maxMessages = 60

    init() {}
    init(claudeBase: URL) { self.claudeBase = claudeBase }

    func handle(_ request: String, within seconds: TimeInterval = 240) async throws -> Reply {
        let said = request.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !said.isEmpty else { return Reply(text: "I didn't catch that.") }

        if let quick = Quick.match(said) {
            let tv = try await TV.connect()
            defer { Task { await tv.close() } }
            if quick.button != .powerOff { try await tv.wake() }
            if let b = quick.button { try await tv.press(b, times: quick.times) }
            return Reply(text: quick.done)
        }

        if let link = Links.typed(said) { return try await run(["t": "open", "q": link], says: "Opening \(link).") }

        guard let key = Settings.claudeKey else {
            // Without Claude, a title can still go to their site's own search.
            guard let title = Quick.title(in: said), let u = Settings.siteURL(for: title) else { throw ClaudeError.noKey }
            return try await run(["t": "open", "q": u.absoluteString], says: "Looking for \(title).")
        }
        let deadline = Date().addingTimeInterval(seconds)
        let tv = try await TV.connect()
        defer { Task { await tv.close() } }
        // Asking for something is reason enough to turn it on.
        try await tv.wake()
        let apps = await tv.apps()
        Settings.tvApps = apps
        let state = await tv.state

        if Date().timeIntervalSince(lastUsed) > Self.memory || messages.count > Self.maxMessages || system.isEmpty { startOver() }
        let before = messages
        let pages = await tv.visited(said)
        seen.formUnion(pages.compactMap { Links.normal($0.url) })
        do {
            messages.append(["role": "user", "content": [
                ["type": "text", "text": Prompt.tvNow(state, apps: apps, seen: pages)],
                ["type": "text", "text": said],
            ]])
            let reply = try await converse(Claude(key: key, base: claudeBase), tv: tv, apps: apps, said: said, deadline: deadline)
            lastUsed = Date()
            if !reply.wantsAnswer, let title = Quick.title(in: said) ?? Quick.show(in: said) { Titles.remember(title) }
            return reply
        } catch {
            messages = before // forget the whole failed turn, never half of one
            throw error
        }
    }

    func open(_ app: TVApp) async throws -> Reply { try await run(["t": "launch", "pkg": app.pkg], says: "Opening \(app.label).", orElse: "\(app.label) didn't open.") }

    func sleep(in minutes: Int) async throws -> Reply {
        try await run(["t": "sleep", "min": minutes], says: minutes == 0 ? "The timer is off." : "The TV will turn off in \(minutes) minutes.", wake: minutes > 0)
    }

    /// One thing the TV does without Claude.
    private func run(_ command: [String: Any], says done: String, orElse failed: String = "The TV didn't take that. Its Home app may need an update.", wake: Bool = true) async throws -> Reply {
        let tv = try await TV.connect()
        defer { Task { await tv.close() } }
        if wake { try await tv.wake() }
        let answer = try await tv.send(command)
        return Reply(text: answer == "ok" ? done : failed)
    }

    /// Settings changed, or it's been a while: the next request starts a fresh conversation.
    func startOver() {
        messages = []
        seen = []
        let site = !Settings.siteSearch.isEmpty
        system = Prompt.system(hasSite: site)
        tools = Tools.all(hasSite: site)
    }

    private func converse(_ claude: Claude, tv: TV, apps: [TVApp], said: String, deadline: Date) async throws -> Reply {
        for _ in 0..<Self.maxTurns {
            let r = try await claude.message([
                "model": Settings.model,
                "max_tokens": 4000,
                "output_config": ["effort": "low"],
                "cache_control": ["type": "ephemeral"], // pages read earlier in the job cost a twentieth to send again
                "fallbacks": "default", // if a safety filter declines by mistake, another model gets a try
                "system": system,
                "tools": tools,
                "messages": messages,
            ], deadline: deadline)
            let content = r["content"] as? [[String: Any]] ?? []
            let stop = r["stop_reason"] as? String ?? ""

            switch stop {
            case "refusal": throw ClaudeError.refused
            case "max_tokens": throw ClaudeError.other("the answer ran too long")
            case "pause_turn": // a long search; sending it back as it is carries on
                messages.append(["role": "assistant", "content": content])
            case "tool_use":
                messages.append(["role": "assistant", "content": content])
                var results: [[String: Any]] = []
                for block in content where block["type"] as? String == "tool_use" {
                    let name = block["name"] as? String ?? "", input = block["input"] as? [String: Any] ?? [:]
                    var result: [String: Any] = ["type": "tool_result", "tool_use_id": block["id"] ?? ""]
                    do {
                        result["content"] = try await Tools.run(name, input, on: tv, apps: apps, known: Links.found(in: messages).union(seen), said: said)
                    } catch let e as ToolError {
                        result["content"] = e.message
                        result["is_error"] = true
                    }
                    results.append(result)
                }
                messages.append(["role": "user", "content": results])
            default:
                messages.append(["role": "assistant", "content": content])
                return Self.reply(from: content)
            }
        }
        throw ClaudeError.slow
    }

    static func reply(from content: [[String: Any]]) -> Reply {
        let texts = content.filter { $0["type"] as? String == "text" }
        let text = texts.compactMap { $0["text"] as? String }.joined().trimmingCharacters(in: .whitespacesAndNewlines)
        var sources: [Reply.Source] = []
        for c in texts.flatMap({ $0["citations"] as? [[String: Any]] ?? [] }) {
            guard let s = c["url"] as? String, let u = URL(string: s), !sources.contains(where: { $0.url == u }) else { continue }
            sources.append(.init(title: c["title"] as? String ?? u.host ?? s, url: u))
        }
        return Reply(text: text.isEmpty ? "Done." : text, wantsAnswer: text.hasSuffix("?"), sources: sources)
    }
}

/// The few commands that shouldn't wait for the internet. Everything else goes to Claude.
enum Quick {
    /// "Play Arrival" → "Arrival".
    static func title(in said: String) -> String? {
        guard let m = said.wholeMatch(of: /(?i)(?:play|find|watch|put on|search for|look for)\s+(.+?)[.!?]?/) else { return nil }
        let title = String(m.1)
        return title.lowercased().contains(/^(the )?(next|previous|last|first) (one|episode|season)/) ? nil : title
    }

    /// "Play the next episode of Paradise" → "Paradise".
    static func show(in said: String) -> String? {
        said.firstMatch(of: /(?i)\b(?:episode|season) (?:\d+ )?of (.+?)(?: on [\w ]+)?[.!?]?$/).map { String($0.1) }
    }

    struct Match: Equatable { let button: Button?; var times = 1; let done: String }

    static func match(_ said: String) -> Match? {
        let words = said.lowercased().filter { $0.isLetter || $0 == " " }.split(separator: " ").filter { $0 != "please" }
        // "Play it" can mean the film Claude just named, so only a bare "play" counts.
        if ["play", "resume", "unpause", "keep playing"].contains(words.joined(separator: " ")) {
            return Match(button: .play, done: "Playing.")
        }
        let skip: Set<Substring> = ["the", "tv", "it", "this", "movie", "film", "show", "video", "sound"]
        return switch words.filter({ !skip.contains($0) }).joined(separator: " ") {
        case "pause", "stop": Match(button: .pause, done: "Paused.")
        case "mute", "unmute": Match(button: .mute, done: "Done.")
        case "volume up", "louder", "turn up", "turn volume up", "turn up volume": Match(button: .volumeUp, times: 3, done: "Turned up.")
        case "volume down", "quieter", "turn down", "turn volume down", "turn down volume": Match(button: .volumeDown, times: 3, done: "Turned down.")
        case "home", "go home": Match(button: .home, done: "Home.")
        case "back", "go back": Match(button: .back, done: "Back.")
        case "turn on", "wake up": Match(button: nil, done: "It's on.")
        case "turn off": Match(button: .powerOff, done: "Turning off.")
        default: nil
        }
    }
}

/// Keeps made-up web addresses off the TV: a page has to come from Claude's search results, a site's front page is fine.
/// An address the person gives is always fine.
enum Links {
    /// An address on its own, or after "go to". It opens as typed, however odd it looks; the TV sorts out the rest.
    static func typed(_ said: String) -> String? {
        guard let m = said.wholeMatch(of: /(?i)(?:(?:go|navigate) to |open |visit |pull up )?(\S+)/) else { return nil }
        let s = String(m.1)
        if s.contains("://") { return s }
        let host = s.prefix { !"/?#".contains($0) }.split(separator: ":").first ?? ""
        return host.contains(/.\.\p{L}[\p{L}\d-]+$/) || host.contains(/^\d{1,3}(\.\d{1,3}){3}$/) ? s : nil
    }

    /// Whether the address is on a site the person named.
    static func named(_ url: String, in said: String) -> Bool {
        guard let c = URLComponents(string: url), ["http", "https"].contains(c.scheme?.lowercased()), let h = normal("https://\(c.host ?? "")") else { return false }
        let host = h.dropFirst("https://".count)
        return host.contains(".") && said.lowercased().contains(host)
    }

    static func found(in messages: [[String: Any]]) -> Set<String> {
        var out: Set<String> = []
        for m in messages {
            for b in m["content"] as? [[String: Any]] ?? [] where b["type"] as? String == "web_search_tool_result" {
                for r in b["content"] as? [[String: Any]] ?? [] {
                    if let s = r["url"] as? String, let n = normal(s) { out.insert(n) }
                }
            }
        }
        return out
    }

    static func allowed(_ url: String, known: Set<String>) -> Bool {
        guard let c = URLComponents(string: url), ["http", "https"].contains(c.scheme?.lowercased()), let host = c.host, host.contains(".") else { return false }
        if ["", "/"].contains(c.path), c.query == nil { return true }
        return normal(url).map(known.contains) ?? false
    }

    static func normal(_ s: String) -> String? {
        guard var c = URLComponents(string: s), let host = c.host?.lowercased() else { return nil }
        c.host = host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
        c.scheme = "https"
        c.fragment = nil
        if c.path.hasSuffix("/") { c.path.removeLast() }
        return c.string
    }
}
