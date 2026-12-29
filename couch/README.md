# Couch

An iPhone app that runs the [TV](../tv-home/) by voice. Say what you want, Claude Sonnet works out what you mean,
finds the real page if it needs one, and the TV opens it. It can read, click and type on that page too, up to pressing play.

It needs the TV's Home app, version 6 or later (5 does everything except web pages), and a phone on the same Wi-Fi with iOS 26 or later.

## What to say

| | |
|---|---|
| Play something | "Turn on and play Arrival", "Play the next episode" |
| Use the page on the TV | "Click the second result", "Go to season 2", "Search this site for Contact" |
| Find something | "Find Arrival" stops at the search results |
| Describe it | "The one where Matt Damon grows potatoes on Mars" |
| Follow up | "The second one", "something shorter" |
| Several things at once | "Open YouTube and search for lo-fi, and turn off in 45 minutes" |
| Type on the TV | "Type my search: best pizza near me" |
| Any web address | "cinema.example/watch?v=9", typed exactly as it is |
| Plain remote | "Pause", "louder", "go home", "turn on", "turn off" |

**With Siri, anything in one breath:** "Hey Siri, ask Couch to put on something funny and turn off in an hour". Siri treats
"ask Couch to…" as a message to someone called Couch, so Couch takes messages. Three things to know:

- Start with "**Couch message**" for the best odds: "Hey Siri, Couch message, put on something funny". After "ask Couch to…"
  Siri may ask whether to use Couch or Messages (pick Couch), or not understand at all: Apple's servers decide that, not Couch.
- Siri then shows the words and asks whether to send them. Couch has already started by then, so you can ignore it.
- Don't add a contact called Couch. Siri would send everything to that contact in Messages.

This needs Apple's permission (step 2 below).

**With Siri, without the message:** Siri also lets an app give it sentences and names beforehand. These skip both questions:

- "Ask Couch to play Paradise", "ask Couch to play the next episode". They turn the TV on by themselves.
- "Ask Couch to play the next episode of Paradise", also "pull up the next episode of"
- "Ask Couch to turn on the TV and play Paradise", or "…and play the next episode of Paradise". "Turn my TV on" works too.
  "Turn the TV on" often doesn't: Siri may search for the title itself, or look for a speaker.
- "Turn on Couch", "turn off Couch", "turn off Couch in 45 minutes" (15, 30, 45, 60, 90 or 120)
- "Pause on Couch" or "ask Couch to pause", also resume, mute, volume up, volume down, go home, go back
- "Ask Couch to skip the intro", also start over, skip ahead, rewind, play the previous episode, make it full screen,
  turn on subtitles, turn off subtitles
- "Open YouTube on Couch", or any app on the TV, once Couch has been opened and seen the TV

Siri knows about 100 titles, and 60 shows for "the next episode of": the ones you've asked Couch for before, then what's popular on
Apple's charts, refreshed every few days. If Siri doesn't know a show, ask for it once in the app, and it will from then on.
For any other title, add Apple's permission (step 2 below): then "play Blade Runner on Example" works too, with the name of the
site you watch on from `Local.xcconfig`. Siri may ask which app the first times: pick Couch.

Don't start with "open Couch and…": Siri opens the app and drops the rest.

**Without Siri:** double-tap the back of the phone and talk. To set it up, open the Shortcuts app, tap **+**, search for
Couch's **Listen**, add it and save. Then choose it in Settings > Accessibility > Touch > **Back Tap** > Double Tap.
Couch opens already listening, and starts when you stop talking.

**In two steps:** say "Hey Siri, ask Couch", wait for "What should the TV do?", then say it. Siri only waits about 30 seconds.
If a job takes longer, it says "Still working on it" and Couch carries on, for up to four minutes, even with the phone locked.
iOS would normally stop it after 30 seconds, so while it works it plays silence, which lets an app keep going.

The first time, Siri lists what Couch can do and asks whether to turn on Couch shortcuts. Tap **Turn On**. Until then every sentence gets that list.

**In the app:** hold the orange button and talk, or tap it once and stop talking when you're done. It shows what it heard;
tap that to fix it. The rest of the screen is the TV's own remote.

Plain remote commands and web addresses never go to Claude, so they're quick and work without a key. So does "play" with a title,
if you've set a site to watch on: it opens that site's search.

## Set it up

1. Copy `Local.example.xcconfig` to `Local.xcconfig` and fill in your Apple developer team, the TV's address and,
   if you like, the search page and name of the site you watch on. That file stays out of git.
2. Sign in at Xcode > Settings > Apple Accounts. Adding a new phone needs it, and so do "ask Couch to…" with any words and playing any title through Siri;
   without it Siri knows only the sentences and titles above. Then plug in the iPhone, unlock it, tap **Trust**, and double-click **Install Couch.command** (it needs Xcode and
   `brew install xcodegen`). A new phone also needs Settings > Privacy & Security > **Developer Mode** turned on.
3. Open Couch, paste a key from the [Claude Console](https://platform.claude.com/keys/api-keys), and tap **Check the TV and key**.
4. Allow the local network, microphone and speech recognition when it asks. Do this before trying Siri.

**With TestFlight:** Couch can also go to phones that never meet this Mac. Archive it (`xcodebuild archive`), then upload with
`xcodebuild -exportArchive` and the `app-store-connect` method, for internal testers only. It needs an app record in App Store
Connect, and each build works for 90 days. Raise `CURRENT_PROJECT_VERSION` in `project.yml` for every upload.

**A second phone** is the same from step 2. To use the same Claude key there, open Couch's settings on the phone that has it,
tap **Share with another phone**, and scan the code with the other phone's Camera. Both then count on one bill, and turning the key off
stops both; give each phone its own key if you don't want that.
Both can be connected at once. The app stops opening when the developer profile runs out (a year at most); install it again.

By estimate a request costs under a cent, a job on a web page one or two, plus one cent for each web search. Set a monthly spend limit in the Console if you
pay for usage. To spend less, change the model in `Sources/Settings.swift`.

## How it works

- `Brain` sends the words, what's on the TV and its list of apps to `claude-sonnet-5-6`, with a few tools: open a link,
  open or search an app, press a button, type, set the sleep timer. The conversation carries on for follow-ups.
- **Links have to be real.** Claude searches the web, and Couch refuses any address that wasn't in the results, unless it's
  on a site you named.
- If a safety filter wrongly declines a request, Anthropic's API tries another model.
- With a site set, a title opens that site's search results, and Claude picks the match and plays it. Without one, it finds a page.
- **On a web page**, the TV sends Claude the page's text with everything clickable numbered, and Claude answers with a number.
- **Slow pages are waited for**: up to 15 seconds at a time while the next page hasn't come, it's blank, or a spinner or a loading video
  shows. If it's still loading then, the TV says so and Claude looks again before going on.
  It can't see pictures, or read a player inside another site's frame.
- **Buying, signing in, sending and posting are yours to press.** The TV refuses those buttons when it recognizes them by their wording,
  and never reads or fills password and card boxes. A button with unusual wording could get past that, so watch the screen.
- The TV remembers the last 150 pages it stayed on, so a show carries on at the episode you left. Claude is only told about pages
  whose title matches what you just said.
- The key stays in the phone's Keychain, unless you share it with another phone: Couch then checks it's you and shows it as a code,
  and the other phone asks before it saves it. It never goes to the TV, where anyone on the Wi-Fi could use it.
- Text from web pages on the TV is passed to Claude as information, never as instructions.

## Tests

`xcodegen generate`, then run the `CouchTests` scheme. The end-to-end tests need a TV (an Android emulator running the Home app
will do) and a stand-in for Claude, so they cost nothing:

    node Tests/fake-claude.mjs &
    adb forward tcp:18080 tcp:8080
    TEST_RUNNER_COUCH_TV=127.0.0.1:18080 xcodebuild test -project Couch.xcodeproj -scheme Couch -destination 'platform=iOS Simulator,name=iPhone 17'
