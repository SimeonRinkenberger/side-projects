import Foundation

enum ClaudeError: LocalizedError {
    case noKey, badKey, noCredit, busy, slow, offline, refused, other(String)

    var errorDescription: String? {
        switch self {
        case .noKey: "Add your Claude key in Couch's settings first."
        case .badKey: "Claude didn't accept the key. Check it in Couch's settings."
        case .noCredit: "Your Claude account is out of credit."
        case .busy: "Claude is busy. Try again in a moment."
        case .slow: "That took too long. Try again."
        case .offline: "I can't reach Claude. Check your phone's internet."
        case .refused: "Claude wouldn't do that one. Try asking another way."
        case .other(let m): "Claude couldn't do that: \(m)"
        }
    }
}

/// The Messages API over plain HTTP (there's no official Swift SDK). Bodies stay as raw JSON on purpose:
/// Claude's thinking and search blocks have to be sent back exactly as they came.
struct Claude {
    var key: String
    var base = Claude.defaultBase
    var session = URLSession.shared

    static var defaultBase: URL {
        #if DEBUG
        // Lets tests stand in for the API.
        if let s = ProcessInfo.processInfo.environment["COUCH_API"], let u = URL(string: s) { return u }
        #endif
        return URL(string: "https://api.anthropic.com")!
    }

    func message(_ body: [String: Any], deadline: Date) async throws -> [String: Any] {
        var r = request("/v1/messages")
        r.httpMethod = "POST"
        r.httpBody = try JSONSerialization.data(withJSONObject: body)
        return try await send(r, deadline: deadline)
    }

    /// Costs nothing: asks for the model's details, which fails if the key is wrong.
    func check() async throws {
        _ = try await send(request("/v1/models/\(Settings.model)"), deadline: Date().addingTimeInterval(10))
    }

    private func request(_ path: String) -> URLRequest {
        var r = URLRequest(url: base.appending(path: path))
        r.setValue(key, forHTTPHeaderField: "x-api-key")
        r.setValue("2026-10-21", forHTTPHeaderField: "anthropic-version")
        r.setValue("server-side-fallback-2026-07-01", forHTTPHeaderField: "anthropic-beta")
        r.setValue("application/json", forHTTPHeaderField: "content-type")
        return r
    }

    private func send(_ request: URLRequest, deadline: Date) async throws -> [String: Any] {
        for attempt in 0... {
            var r = request
            r.timeoutInterval = min(45, deadline.timeIntervalSinceNow)
            guard r.timeoutInterval > 1 else { throw ClaudeError.slow }
            let data: Data, response: URLResponse
            do { (data, response) = try await session.data(for: r) } catch let e as URLError {
                throw e.code == .timedOut ? ClaudeError.slow : ClaudeError.offline
            }
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
            if status == 200 { return json }
            let message = (json["error"] as? [String: Any])?["message"] as? String ?? "error \(status)"
            switch status {
            case 401, 403: throw ClaudeError.badKey
            case 429, 500...599:
                if attempt == 1 { throw ClaudeError.busy }
                try await Task.sleep(for: .seconds(1))
            default: throw message.contains("credit balance") ? ClaudeError.noCredit : ClaudeError.other(message)
            }
        }
        throw ClaudeError.busy
    }
}
