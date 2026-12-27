import XCTest
@testable import Couch

/// Words in, TV out: the app's own code against a real TV app and Tests/fake-claude.mjs. Skipped unless COUCH_TV says where a TV is.
@MainActor
final class EndToEndTests: XCTestCase {
    private var brain: Brain!
    private var saved: (key: String?, address: String, site: String)!

    override func setUp() async throws {
        guard let tv = ProcessInfo.processInfo.environment["COUCH_TV"] else { throw XCTSkip("no TV") }
        saved = (Settings.claudeKey, Settings.tvAddress, Settings.siteSearch)
        Settings.claudeKey = "test-key"
        Settings.tvAddress = tv
        Settings.siteSearch = "https://example.com/search?q={title}"
        brain = Brain(claudeBase: URL(string: "http://127.0.0.1:18090")!)
    }

    override func tearDown() async throws {
        guard let saved else { return }
        Settings.claudeKey = saved.key; Settings.tvAddress = saved.address; Settings.siteSearch = saved.site
    }

    /// The TV's state once it matches, or as it is after a few seconds.
    private func tv(_ until: (TVState) -> Bool) async throws -> TVState {
        var s = TVState()
        for _ in 0..<12 {
            let tv = try await TV.connect()
            s = await tv.state
            await tv.close()
            if until(s) { break }
            try await Task.sleep(for: .seconds(1))
        }
        return s
    }

    func testFindsAMisheardTitle() async throws {
        let r = try await brain.handle("Find a rival")
        XCTAssertEqual(r.text, "Arrival is up, pick the 2016 one.")
        let s = try await tv { $0.url.contains("Arrival") }
        XCTAssertEqual(s.url, "https://example.com/search?q=Arrival")
    }

    func testWithoutClaude() async throws {
        Settings.claudeKey = nil
        let site = try await brain.handle("Play Arrival")
        XCTAssertEqual(site.text, "Looking for Arrival.")
        let found = try await tv { $0.url.contains("Arrival") }
        XCTAssertEqual(found.url, "https://example.com/search?q=Arrival")
        _ = try await brain.handle("example.org/some page's (odd)/~x;y=1?z=[a|b]".replacingOccurrences(of: " ", with: "%20"))
        let odd = try await tv { $0.url.contains("example.org") }
        XCTAssertTrue(odd.url.hasPrefix("https://example.org/some%20page"), odd.url)
        let timer = try await brain.sleep(in: 30)
        XCTAssertEqual(timer.text, "The TV will turn off in 30 minutes.")
        let set = try await tv { $0.sleepMinutes == 30 }
        XCTAssertEqual(set.sleepMinutes, 30)
        _ = try await brain.sleep(in: 0)
        do { _ = try await brain.handle("something with rockets"); XCTFail() } catch ClaudeError.noKey {} catch { XCTFail("\(error)") }
    }

    func testDescribedFilmGoesThroughAPausedSearchToARealLink() async throws {
        let r = try await brain.handle("The one where he's stranded on Mars")
        XCTAssertEqual(r.sources.first?.url.absoluteString, "https://example.org/the-martian")
        let s = try await tv { $0.url.contains("martian") }
        XCTAssertEqual(s.url, "https://example.org/the-martian")
    }

    func testFollowUp() async throws {
        let ideas = try await brain.handle("Films like Contact")
        XCTAssertTrue(ideas.wantsAnswer)
        let r = try await brain.handle("The second one")
        XCTAssertEqual(r.text, "Interstellar is up.")
        let s = try await tv { $0.url.contains("Interstellar") }
        XCTAssertEqual(s.url, "https://example.com/search?q=Interstellar")
    }

    func testTurnsTheTVOnFirst() async throws {
        let off = try await brain.handle("Turn off the TV")
        XCTAssertEqual(off.text, "Turning off.")
        let dark = try await tv { !$0.on }
        XCTAssertFalse(dark.on, "needs the TV's key helper")
        _ = try await brain.handle("Find a rival")
        try await Task.sleep(for: .seconds(6)) // the home guard's last look is 4 s after waking; it must not cover the page
        let s = try await tv { $0.on && $0.url.contains("Arrival") }
        XCTAssertTrue(s.on)
        XCTAssertEqual(s.url, "https://example.com/search?q=Arrival")
    }

    func testTwoThingsAtOnce() async throws {
        let r = try await brain.handle("Open YouTube, search for lo-fi beats, and turn off in 45 minutes")
        XCTAssertTrue(r.text.contains("45"))
        let s = try await tv { $0.sleepMinutes != nil }
        XCTAssertEqual(s.sleepMinutes, 45)
        let c = try await TV.connect()
        let cleared = try await c.send(["t": "sleep", "min": 0])
        XCTAssertEqual(cleared, "ok")
        await c.close()
    }

    func testMadeUpLinkNeverReachesTheTV() async throws {
        let r = try await brain.handle("Open the made up page")
        XCTAssertEqual(r.text, "I couldn’t find a real page for that.")
        let s = try await tv { _ in true }
        XCTAssertFalse(s.url.contains("not-a-real-page"))
    }

    func testFailuresSayWhatWentWrongAndLeaveTheConversationUsable() async throws {
        do { _ = try await brain.handle("refuse this"); XCTFail() } catch { XCTAssertTrue(error is ClaudeError) }
        let r = try await brain.handle("hello there")
        XCTAssertEqual(r.text, "Okay.")
        Settings.claudeKey = "wrong"
        do { _ = try await brain.handle("hello there"); XCTFail() } catch ClaudeError.badKey {} catch { XCTFail("\(error)") }
        Settings.tvAddress = "127.0.0.1:1"
        do { _ = try await brain.handle("pause"); XCTFail() } catch { XCTAssertTrue(error is TVError, "\(error)") }
    }
}
