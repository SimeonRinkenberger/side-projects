# TV Cleanup — Philips 4K Android TV

Custom "Midnight Ember" home screen, a remote-friendly web browser with ad blocking, a phone remote, and the stock ad launcher turned off.
TV: Philips 4K (Funai), Android 9, on the network at **192.168.40.5**.

> **Not in git:** `Home source/home.keystore` (the signing key) and the built `.apk` files. On a fresh clone, copy the
> key into `Home source/` first, then run `Home source/build.sh`. Without it the build makes a new key, and the TV will
> only take that build after the old app is uninstalled.

## Where things stand (Oct 25, 2026)

| | Status |
|---|---|
| Home screen comes up when the TV turns on | **Done, tested on the TV** (wake from standby → Home in ~0.1 s; full restart → Home) |
| Stock Google launcher can't take over again | **Done, tested on the TV** (still off after a restart) |
| App Store tile (Play Store) + hold-OK to uninstall | **Done, on the TV** |
| Browser (remote pointer, toolbar, start page) | **Done, tested on the TV** |
| Ad, tracker & pop-up blocking in the browser | **Done, tested on the TV** |
| FMHY quick link | **Done, tested on the TV** |
| Phone remote (all apps) + touchpad & keyboard for the browser | **Done, tested on the TV** (Oct 28, v4) |

Everything is installed. To reinstall later (after a factory reset, say), double-click **Install Home Screen.command**
and press Return to accept the IP. It updates in place, so nothing is lost. The TV must be on, not in standby.

## Why the home screen wasn't coming up

1. Pressing power on the remote doesn't restart the TV; it wakes it from standby and shows whatever was on screen last.
   The old home screen only reacted to a full restart.
2. Google's stock launcher had come back (removing it "for user 0" doesn't stick through updates), and Android
   forgets your chosen home app whenever a home app is installed or updated. The stock one outranks any non-system app,
   so it won every time.

**Fix:** the home app now includes a small **Home screen guard** (an accessibility service, so Android keeps it running).
It watches the display; the moment the TV wakes it shows Home, and if the stock launcher ever appears it swaps it
out. If you press a button in the first few seconds after power-on (say, the Netflix key), it gets out of your way.
The stock launcher is also turned off again (`disable-user`, reversible).

## Using the browser

- **Arrows** move the pointer. Hold to speed up. The pointer **fills in orange when it's over something clickable**.
- **OK** clicks whatever's under the pointer — links, buttons, the toolbar, text boxes (the on-screen keyboard opens).
- **Push the pointer against any screen edge** to scroll that way.
- **Channel ↑ / ↓** jumps a page up/down.
- **Back** goes back a page; at the first page it returns to Home. Exits full-screen video too.
- The pointer fades after 5 s so videos are clean; any key brings it back.
- Toolbar: back, forward, reload, start page, address bar, zoom out / in, and a "N blocked" counter.
- Start page: search box, quick links (**FMHY**, Google, Wikipedia, Weather, News, Reddit, Amazon, IMDb, Maps), recently visited.
- Links from other apps open here too (the TV had no browser before).

### About ad blocking (and uBlock Origin)

uBlock Origin **can't** be installed: Android's built-in web engine (and Chrome on Android) has no extension support.
Instead the browser has blocking built in:

- **Network blocking** against ~71,500 ad/tracker servers from the same public lists uBlock Origin uses
  (Peter Lowe's list) plus the StevenBlack unified hosts list. Downloaded on first use, cached, refreshed weekly.
- **Pop-up blocking:** windows a page opens without you clicking are dropped. Links you click that open
  "in a new tab" open in the same view instead (the TV has no tabs), unless they go to an ad server.
- **Ad-slot cleanup:** hides the empty boxes left behind by common ad formats (Google AdSense / GPT, Amazon).

Not as thorough as uBlock Origin: there's no element-hiding rule engine or per-site filters, so some
first-party or self-hosted ads still show.

Tested on the TV: ad servers blocked, normal images loaded, an automatic pop-up blocked, the ad slot hidden,
and fmhy.net opened from its quick link with 2 trackers blocked. In the emulator, a "new tab" link also opened in place.

## Phone remote (added Oct 28, 2026)

On your phone (same Wi-Fi), open **http://192.168.40.5:8080**, then Share → **Add to Home Screen** so it opens like an app.
The address is also shown at the bottom of the TV's home screen. If the TV's IP ever changes, that line shows the new one.

- **Remote:** D-pad (hold to repeat) or **Swipe** mode (swipe to move, tap = OK, hold = long-press OK), Back / Home / Menu,
  volume, mute, channel, number pad, input, settings, info, power, media keys.
- **Touchpad** (for the TV's browser; switches to it by itself when the browser opens): drag to move the pointer
  (faster flicks go farther), tap to click, two fingers to scroll (with momentum), or use the strip on the right edge.
  Hold, then drag, to grab sliders such as a video's progress bar. Address bar, back/forward/reload/start page/zoom, pointer speed.
- **Keyboard:** types straight into whatever text box is selected on the TV, in any app. In the browser, tapping a text box
  shows a "Type" button on the phone and keeps the TV's on-screen keyboard out of the way.
- **Apps:** every app on the TV, tap to open; plus a box to open any website or search on the TV.

**One-time setup on the TV:** the first time, the TV asks "Allow USB debugging?" (key fingerprint starts 41:A7:DA).
Tick **Always allow from this computer**, then **OK**. Until then only Back, Home, volume and the browser work from the phone;
the phone page says so. If you missed it, press any button on the phone remote and it asks again. (Accepted Oct 28.)

Tested on the TV: D-pad, OK, Back, Home, volume, opening apps and Settings; typing into Play Store search; and in the
browser, touchpad pointer, click into a text box, typing, backspace, Enter, scrolling, opening a site. The helper also came
back by itself after an app update and after being killed 3 times in a row.
Quirk: in other apps, pressing OK on a text box opens the TV's own keyboard, which sometimes catches that press and types
a letter (e.g. "q"). Backspace on the phone removes it.

How it works: the home app (kept running by the home screen guard) serves the page on port 8080. Apps can't press keys in
other apps, so it starts a small helper as the TV's "shell" user through the TV's own network debugging (port 5555,
which is already on). The helper only listens inside the TV. It restarts by itself after a reboot or app update.

Limits: anyone on your Wi-Fi can open the remote page, like most TV remote apps.

## Version 5 (added Dec 27, 2026)

Made for the [Couch](../couch/) voice app; the phone page gets the new parts too.

- **Turn on from the phone.** Until now the TV dropped off Wi-Fi in standby, so nothing could reach it. The app now keeps the
  processor and Wi-Fi awake with the screen off, which uses some standby power. The page's power button turns green
  when the TV is off. Tested on the TV: it came back on after 8 minutes in standby. A whole night is still to be tried.
- **Sleep timer**, up to 12 hours, with a warning a minute before. Turning the TV off and on cancels it.
- **Search inside an app:** YouTube, Netflix and Prime Video open at the results. Others get Android's standard search, or just open.
- **Play, pause and skip work on web video**, from the phone, the TV's own remote and by voice. Players inside another site's frame
  get the usual shortcuts (space and arrows), so the odd one may ignore them.
- **Any address opens.** The address boxes take whatever you type: no "https://", odd symbols, stray spaces, a typo in the "https",
  a computer on your own network. If https doesn't work it tries http, and if there's no such site it searches instead.
- The phone page fits shorter screens.

Tested on the TV: turning off and on, the sleep timer (set and cancelled), search on YouTube, play, pause and skip.
The address handling is tested in an emulator.

## Version 6 (added Dec 27, 2026)

- **Voice can use web pages.** For the Couch app, the browser can hand over a page as text with everything clickable numbered,
  then click, fill in and scroll by number, waiting for slow pages to load first. It refuses buttons that buy, sign in, send or post when their wording says so, and never
  shares or fills password and card boxes.
- **It remembers the last 150 pages it stayed on**, so "play Paradise" goes back to the episode you left, and "the next episode"
  knows which one that is. That list stays on the TV; Couch can only ask for pages matching a title, or the last three episodes.
- **Other websites can't reach the remote.** A web page open on a phone or computer at home can no longer connect to it.

Tested in an emulator. On the TV: opening an episode, waiting 20 seconds for it to load, reading it, and pressing Resume until it played.
Limits: anyone on your Wi-Fi can use the remote, and that now includes reading the page that's open.

### 6.1: the player's own bar goes away

Web players hide their pause bar a few seconds after the mouse last moved. Here pages never see the mouse (see "no mouse-hover
effects" below), so when a video started by itself, or Couch pressed play, the bar stayed up for the whole episode. The browser
now gives a big video one small made-up mouse move a second after it starts or goes full screen, and the player hides its bar.
It stays up while paused, and doesn't pop up after a loading hiccup. Videos inside a frame from another site aren't covered.

On the TV since Dec 27, 2026: after Resume on the real site the bar was gone within ten seconds. Full screen was tested on the same site
in Chrome on a Mac.

### 6.2: buttons on a hidden bar

A hidden bar isn't on the page at all, so Couch couldn't find the subtitles or full screen button. Now, before it reads the page or
presses something, the TV brings the bar back the same way and keeps it for about ten seconds. If it left again in the meantime,
the button is found by its name.

Tested on the real site in Chrome on a Mac: subtitles turned on, and full screen after a 13-second pause. **Not on the TV yet.**

## Files

- `Install Home Screen.command` — install/update the app, turn off the stock launcher, switch on the guard, check it.
- `Undo Fix TV.command` — put everything back to factory: stock launcher and apps on, guard off, custom app removed, restart.
- `Diagnose TV.command` — read-only; saves `diag.txt` for Claude to read if something misbehaves.
- `Home.apk` — the built app (v6.2). `_archive/Home v3.apk` is the version before the phone remote.
- `Home source/` — the app's source code. Rebuild with `Home source/build.sh`.
  **Keep `home.keystore`**: the TV only accepts updates signed with the same key.
- `disabled.txt` / `removed.txt` / `packages-before.txt` — what was turned off, for Undo.
- `_archive/` — earlier scripts and app versions (`Home v2.apk` is the previous home screen).

## Clock was wrong: fixed Oct 26, 2026

The TV's clock kept falling behind (once by days, then by 7½ hours). Cause: this TV's "time since boot"
counter stops while in standby. Android's automatic network time adds that counter to its last internet sync,
so on every wake-up (Wi-Fi reconnects and it re-checks) it set the clock *back* by however long the TV had
been off. Meanwhile the TV's hardware clock had kept correct time through standby.

Fix: **Automatic date & time is now Off** (Settings → Date & time), and the clock was set from this Mac
(which is synced to Apple's time server). The time zone is still automatic (Central), so daylight saving
changes on its own. Install Home Screen.command now applies this too; Undo turns automatic time back on.

If the clock ever drifts by more than a minute or two over the months, run Install Home Screen.command again
(it resets the clock), or set it by hand in Settings → Date & time → Set time.

## Known limitation: no mouse-hover effects on web pages

Web pages don't see the pointer "hovering". Highlights and menus that react to a mouse resting on them won't
react; you have to click instead. The cause is the Home screen guard: it's an accessibility service, and while
one is on, Android's web engine treats hover as an accessibility gesture rather than a mouse. (Confirmed on the TV:
with the guard briefly off, hover worked.) The orange-filled pointer stands in for the highlight. Clicking works
everywhere, and most site menus open on click. Fixing hover properly would mean rebuilding the guard without
accessibility. That's possible, but it would give up the "stand back if you press a button right after
power-on" behavior.
