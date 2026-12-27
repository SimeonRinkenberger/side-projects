import Foundation

struct TVApp: Codable, Equatable { let label: String; let pkg: String }

struct TVState {
    var app = "", title = "", url = ""
    var sleepMinutes: Int?
    /// False when the screen is off but the TV is still listening.
    var on = true
    /// From version 5 the TV answers commands and knows "sleep" and "search"; from 6, it can use web pages and look up pages seen before.
    var version = 0

    init() {}
    init(_ j: [String: Any]) {
        app = j["app"] as? String ?? ""
        title = j["title"] as? String ?? ""
        url = j["url"] as? String ?? ""
        sleepMinutes = j["sleepMin"] as? Int
        on = j["on"] as? Bool ?? true
        version = j["v"] as? Int ?? 0
    }
}

struct SeenPage: Equatable { let title: String; let url: String }

enum TVError: LocalizedError {
    case unreachable
    var errorDescription: String? { "I can't reach the TV. If it's off, it may have left the Wi-Fi: turn it on with its own remote." }
}

/// The remote's buttons, by the name Claude and Siri use for them.
enum Button: String, CaseIterable {
    case home, back, up, down, left, right, ok, menu, input
    case volumeUp = "volume_up", volumeDown = "volume_down", mute
    case play, pause, next, previous, rewind, fastForward = "fast_forward"
    case channelUp = "channel_up", channelDown = "channel_down"
    case pageUp = "page_up", pageDown = "page_down"
    case powerOff = "power_off"

    /// Android key codes.
    var code: Int {
        switch self {
        case .home: 3; case .back: 4; case .up: 19; case .down: 20; case .left: 21; case .right: 22; case .ok: 23
        case .menu: 82; case .input: 178; case .volumeUp: 24; case .volumeDown: 25; case .mute: 164
        case .play: 126; case .pause: 127; case .next: 87; case .previous: 88; case .rewind: 89; case .fastForward: 90
        case .channelUp: 166; case .channelDown: 167; case .pageUp: 92; case .pageDown: 93
        case .powerOff: 223 // sleep: unlike the power key, it can't turn the TV back on by mistake
        }
    }
}

/// One short conversation with the TV's remote server: connect, send a few commands, close.
actor TV {
    private(set) var state = TVState()
    private let socket: URLSessionWebSocketTask
    private let base: String
    private var nextID = 0

    private static let session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 5
        c.waitsForConnectivity = false
        return URLSession(configuration: c)
    }()

    private init(_ address: String) throws {
        guard let u = URL(string: "ws://\(address)/ws") else { throw TVError.unreachable }
        base = "http://\(address)"
        socket = Self.session.webSocketTask(with: u)
    }

    static func connect(_ address: String = Settings.tvAddress) async throws -> TV {
        let tv = try TV(address)
        do { try await tv.open() } catch { await tv.close(); throw TVError.unreachable }
        return tv
    }

    private func open() async throws {
        socket.resume()
        try await write(["t": "hello"])
        let end = Date().addingTimeInterval(4)
        while state.version == 0, state.app.isEmpty, end > Date() {
            guard let m = try await read(within: end.timeIntervalSinceNow) else { break }
            if m["t"] as? String == "state" { state = TVState(m); return }
        }
        throw TVError.unreachable
    }

    func close() { socket.cancel(with: .normalClosure, reason: nil) }

    func apps() async -> [TVApp] {
        guard let u = URL(string: base + "/apps"), let (d, _) = try? await Self.session.data(from: u) else { return [] }
        return (try? JSONDecoder().decode([TVApp].self, from: d)) ?? []
    }

    /// Sends a command and returns the TV's answer: "ok", "opened", "missing" or "unknown".
    @discardableResult
    func send(_ command: [String: Any], within seconds: TimeInterval = 5) async throws -> String {
        guard state.version >= 5 else {
            if ["sleep", "search"].contains(command["t"] as? String) { return "unknown" }
            try await write(command)
            return "ok"
        }
        nextID += 1
        try await write(command.merging(["id": nextID]) { a, _ in a })
        let end = Date().addingTimeInterval(seconds)
        while end > Date(), let m = try await read(within: end.timeIntervalSinceNow) {
            if m["t"] as? String == "state" { state = TVState(m) }
            if m["t"] as? String == "ack", m["id"] as? Int == nextID { return m["result"] as? String ?? "ok" }
        }
        throw TVError.unreachable
    }

    /// Pages stayed on before whose title has these words, best match first.
    func visited(_ words: String) async -> [SeenPage] {
        guard state.version >= 6, let s = try? await send(["t": "visited", "q": words]),
              let rows = (try? JSONSerialization.jsonObject(with: Data(s.utf8))) as? [[String]] else { return [] }
        return rows.filter { $0.count == 2 }.map { SeenPage(title: $0[1], url: $0[0]) }
    }

    /// Turns the screen on if it's off, and waits until it is.
    func wake() async throws {
        guard !state.on else { return }
        try await send(["t": "wake"])
        for _ in 0..<10 where !state.on {
            try await Task.sleep(for: .milliseconds(400))
            try await send(["t": "hello"])
        }
        guard state.on else { throw TVError.unreachable }
    }

    func press(_ b: Button, times: Int = 1) async throws {
        for i in 0..<max(1, min(times, 30)) {
            if i > 0 { try await Task.sleep(for: .milliseconds(120)) }
            try await send(["t": "key", "code": b.code])
        }
    }

    private func write(_ j: [String: Any]) async throws {
        let d = try JSONSerialization.data(withJSONObject: j)
        try await socket.send(.string(String(decoding: d, as: UTF8.self)))
    }

    /// The next message, or nil once time is up (which also ends the connection: a socket read can't be abandoned).
    private func read(within seconds: TimeInterval) async throws -> [String: Any]? {
        let socket = socket
        let timer = Task { try await Task.sleep(for: .seconds(max(0.1, seconds))); socket.cancel() }
        defer { timer.cancel() }
        guard case .string(let s) = try await socket.receive() else { return [:] }
        return (try? JSONSerialization.jsonObject(with: Data(s.utf8))) as? [String: Any] ?? [:]
    }
}
