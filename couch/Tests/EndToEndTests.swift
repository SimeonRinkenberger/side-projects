import XCTest
@testable import Couch

/// Words in, TV out: the app's own code against a real TV app and Tests/fake-claude.mjs. Skipped unless COUCH_TV says where a TV is.
@MainActor
final class EndToEndTests: XCTestCase {
    private var brain: Brain!
    private var key: String?
    private var stored: [String: String?] = [:]

    override func setUp() async throws {
        guard let tv = ProcessInfo.processInfo.environment["COUCH_TV"] else { throw XCTSkip("no TV") }
        key = Settings.claudeKey
        for k in ["tvAddress", "siteSearch"] { stored[k] = UserDefaults.standard.string(forKey: k) }
        Settings.claudeKey = "test-key"
        Settings.tvAddress = tv
        Settings.siteSearch = "https://example.com/search?q={title}"
        brain = Brain(claudeBase: URL(string: "http://127.0.0.1:18090")!)
    }

    override func tearDown() async throws {
        guard !stored.isEmpty else { return }
        Settings.claudeKey = key
        // Put back exactly what was stored. Saving the built-in address here would point later test builds at the real TV.
        for (k, v) in stored { UserDefaults.standard.set(v, forKey: k) }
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

    /// From a title to a playing episode, through a privacy notice, search results and a list of episodes. Then again, from the TV's memory.
    func testPlaysAnEpisodeAndCarriesOnFromItLater() async throws {
        Settings.siteSearch = "http://127.0.0.1:18091/search?q={title}"
        let r = try await brain.handle("Play Paradise and start over")
        XCTAssertEqual(r.text, "Paradise episode 2 is playing.")
        let s = try await tv { $0.url.contains("/watch/") }
        XCTAssertEqual(s.url, "http://127.0.0.1:18091/watch/tv/7/1/2")
        try await Task.sleep(for: .seconds(5)) // it only counts as watched after a few seconds
        _ = try await brain.handle("example.com")
        _ = try await tv { $0.url.contains("example.com") }
        let again = try await brain.handle("Play Paradise")
        XCTAssertEqual(again.text, "Paradise episode 2 is playing.")
        // The next one, from the episode itself and then from somewhere else.
        let next = await AskCouch.answer(QuickButton.nextEpisode.rawValue, brain: brain)
        XCTAssertEqual(next.text, "Paradise episode 3 is playing.")
        try await Task.sleep(for: .seconds(5))
        _ = try await brain.handle("example.com")
        _ = try await tv { $0.url.contains("example.com") }
        let later = try await brain.handle("Play the next episode")
        XCTAssertEqual(later.text, "Paradise episode 4 is playing.")
    }

    /// A slow server, spinners, and a video that has to load and then be started: it waits for each and carries on.
    func testWaitsForSlowPagesAndPressesPlay() async throws {
        Settings.siteSearch = "http://127.0.0.1:18091/slow/search?q={title}"
        let r = try await brain.handle("Play Paradise and start over")
        XCTAssertEqual(r.text, "Paradise episode 2 is playing.")
        let c = try await TV.connect()
        let page = try await c.send(["t": "page", "a": "look"], within: 45)
        await c.close()
        XCTAssertTrue(page.contains("video playing"), page)
        XCTAssertTrue(page.contains("/slow/watch/tv/7/1/2"), page)
    }

    func testFillsInAPageButLeavesBuyingToThem() async throws {
        Settings.siteSearch = "http://127.0.0.1:18091/search?q={title}"
        let r = try await brain.handle("Open the shop at 127.0.0.1 and buy me a large one")
        XCTAssertEqual(r.text, "It’s ready. Press Buy now with the remote.")
        let c = try await TV.connect()
        let page = try await c.send(["t": "page", "a": "look"], within: 30)
        await c.close()
        XCTAssertTrue(page.contains("typed Ann, chose Large"), page)
        XCTAssertFalse(page.contains("BOUGHT"))
        XCTAssertFalse(page.contains("secret-word"))
    }

    /// Siri stops waiting after 30 seconds; the job must not stop with it.
    func testSiriGetsAnAnswerInTimeAndTheJobCarriesOn() async throws {
        Settings.siteSearch = "http://127.0.0.1:18091/search?q={title}"
        let r = await AskCouch.answer("Slowly start over", waiting: 1, brain: brain)
        XCTAssertEqual(r.text, "Still working on it. Watch the TV.")
        let s = try await tv { $0.url.contains("/watch/") }
        XCTAssertTrue(s.url.contains("/watch/"), s.url)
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
