#!/bin/bash
# Philips (Funai) Android TV: plain built-in home screen, bloat off, speed tweaks.
# Nothing is deleted. "Undo Fix TV.command" reverses all of it.
cd "$(dirname "$0")"; HERE="$(pwd)"
ADB="$(command -v adb || echo "$HOME/platform-tools/adb")"
read -p "TV IP address: " IP
read -p "Also turn off the preloaded ESPN, Fox One, Peacock, Hulu, Disney+, Spotify and YouTube Music? (y/n): " STREAM
"$ADB" kill-server >/dev/null 2>&1; "$ADB" start-server >/dev/null 2>&1
if ! "$ADB" connect "$IP:5555" | grep -q "connected to"; then
  echo "Can't reach $IP. Searching your network for the TV..."
  NET=$(ipconfig getifaddr en0 || ipconfig getifaddr en1); NET=${NET%.*}
  IP=""
  for i in $(seq 1 254); do nc -z -G 1 "$NET.$i" 5555 2>/dev/null && { IP="$NET.$i"; break; }; done
  [ -z "$IP" ] && { echo "TV not found. Make sure it's ON (not standby) and on the same Wi-Fi, then run again."; read; exit 1; }
  echo "Found TV at $IP"; "$ADB" connect "$IP:5555"
fi
echo ">> If the TV shows 'Allow debugging?', check Always allow and press OK."
for i in $(seq 1 20); do [ "$("$ADB" -s "$IP:5555" get-state 2>/dev/null)" = "device" ] && break; sleep 2; done
A() { "$ADB" -s "$IP:5555" "$@"; }
if [ "$(A get-state 2>/dev/null)" != "device" ]; then
  echo ""
  echo "Connected to $IP but it won't authorize. adb sees:"; "$ADB" devices -l
  echo "Check the TV's own IP in Settings > Network. If it is NOT $IP, the script found a different device."
  echo "Run again and type the TV's exact IP."
  read; exit 1
fi
echo "Authorized: $(A shell getprop ro.product.model) at $IP"

# 1. Plain built-in launcher
A shell pm enable com.google.android.leanbacklauncher >/dev/null 2>&1
A shell pm list packages -e | grep -q "package:com.google.android.leanbacklauncher$" || { echo "Built-in launcher unavailable, stopping so the TV keeps a home screen."; read; exit 1; }

# 2. Bloat
LIST="
com.google.android.tvlauncher
com.google.android.leanbacklauncher.recommendations
com.google.android.tvrecommendations
com.google.android.backdrop
com.android.dreams.basic
com.mstar.android.tv.retail.demo
com.mstar.android.tv.helpapps
com.mstar.mvsvoicetuning
com.google.android.feedback
com.google.android.tv.bugreportsender
com.google.android.music
com.google.android.videos
com.google.android.play.games
air.com.vudu.air.DownloaderTablet
com.google.android.katniss
com.google.android.speech.pumpkin
com.google.android.apps.mediashell
com.google.android.apps.nbu.smartconnect.tv
com.google.android.marvin.talkback
com.google.android.apps.inputmethod.hindi
com.google.android.apps.inputmethod.zhuyin
com.google.android.inputmethod.japanese
com.google.android.inputmethod.pinyin
com.android.printspooler
com.android.providers.calendar
com.google.android.syncadapters.calendar
"
case "$STREAM" in y|Y) LIST="$LIST
com.espn.score_center
com.fox.foxone
com.peacocktv.peacockandroid
com.hulu.livingroomplus
com.disney.disneyplus
com.spotify.tv.android
com.google.android.youtube.tvmusic";; esac

touch "$HERE/disabled.txt"
for p in $LIST; do
  if A shell pm disable-user --user 0 "$p" 2>&1 | grep -qi "new state: disabled"; then
    echo "Off: $p"; grep -qx "$p" "$HERE/disabled.txt" || echo "$p" >> "$HERE/disabled.txt"
  fi
done

# 3. Speed tweaks: faster animations, clear app caches
A shell settings put global window_animation_scale 0.5
A shell settings put global transition_animation_scale 0.5
A shell settings put global animator_duration_scale 0.5
A shell pm trim-caches 999G >/dev/null 2>&1
echo "Animations sped up, caches cleared."

# 4. Check home screen, then restart to free memory
A shell input keyevent KEYCODE_HOME; sleep 3
HOMEAPP=$(A shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1)
case "$HOMEAPP" in
  *leanbacklauncher*) echo "Clean home screen is live. Restarting the TV..."; A reboot; echo "DONE.";;
  *) echo "Home didn't switch ($HOMEAPP). Restoring the old one."; A shell pm enable com.google.android.tvlauncher;;
esac
read -p "Press Return to close."
