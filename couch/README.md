# Couch

An iPhone app that runs the [TV](../tv-home/) by voice. Say what you want, Claude Haiku works out what you mean,
finds the real page if it needs one, and the TV opens it.

It needs the TV's Home app, version 5 or later, and a phone on the same Wi-Fi with iOS 26 or later.

## What to say

| | |
|---|---|
| Find something | "Play Arrival" |
| Describe it | "The one where Matt Damon grows potatoes on Mars" |
| Follow up | "The second one", "something shorter" |
| Several things at once | "Open YouTube and search for lo-fi, and turn off in 45 minutes" |
| Type on the TV | "Type my search: best pizza near me" |
| Plain remote | "Pause", "louder", "go home", "turn on", "turn off" |

**With Siri:** "Hey Siri, ask Couch", then say anything. Or in one go: "Hey Siri, play Arrival on Couch",
"Hey Siri, pause on Couch", "Hey Siri, ask Couch to turn on the TV".

**In the app:** hold the orange button and talk, or tap it once and stop talking when you're done. It shows what it heard;
tap that to fix it. The rest of the screen is the TV's own remote.

Plain remote commands never go to Claude, so they're quick and work without a key.

## Set it up

1. Copy `Local.example.xcconfig` to `Local.xcconfig` and fill in your Apple developer team, the TV's address and,
   if you like, the search page of the site you watch on. That file stays out of git.
2. Plug in the iPhone, unlock it, tap **Trust**, and double-click **Install Couch.command** (it needs Xcode and
   `brew install xcodegen`). A new phone also needs Settings > Privacy & Security > **Developer Mode** turned on.
3. Open Couch, paste a key from the [Claude Console](https://platform.claude.com/settings/keys), and tap **Check the TV and key**.
4. Allow the local network, microphone and speech recognition when it asks. Do this before trying Siri.

**A second phone** is the same from step 2. Give each phone its own key, so you can turn one off without the other.
Both can be connected at once. The app stops opening when the developer profile runs out (a year at most); install it again.

Set a monthly spend limit in the Console. A request costs a fraction of a cent, plus one cent for each web search.

## How it works

- `Brain` sends the words, what's on the TV and its list of apps to `claude-haiku-5-5`, with a few tools: open a link,
  open or search an app, press a button, type, set the sleep timer. The conversation carries on for follow-ups.
- **Links have to be real.** Haiku searches the web, and Couch refuses any address that wasn't in the results.
- With a site set, a title opens that site's search results and you pick. Without one, Haiku finds a page.
- The key stays in the phone's Keychain. It never goes to the TV, where anyone on the Wi-Fi could use it.
- Text from web pages on the TV is passed to Claude as information, never as instructions.

## Tests

`xcodegen generate`, then run the `CouchTests` scheme. The end-to-end tests need a TV (an Android emulator running the Home app
will do) and a stand-in for Claude, so they cost nothing:

    node Tests/fake-claude.mjs &
    adb forward tcp:18080 tcp:8080
    TEST_RUNNER_COUCH_TV=127.0.0.1:18080 xcodebuild test -project Couch.xcodeproj -scheme Couch -destination 'platform=iOS Simulator,name=iPhone 17'
