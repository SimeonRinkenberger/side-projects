#!/bin/bash
# Philips (Funai) Android TV: swap the ad-filled home screen for Google's built-in
# plain launcher (Leanback) and kill recommendations. No third-party apps.
# Nothing is deleted. "Undo Fix TV.command" reverses it.
cd "$(dirname "$0")"; HERE="$(pwd)"
ADB="$(command -v adb || echo "$HOME/platform-tools/adb")"
read -p "TV IP address: " IP
"$ADB" connect "$IP:5555"
A() { "$ADB" -s "$IP:5555" "$@"; }
A get-state 2>/dev/null | grep -q device || { echo "Not connected. Check the TV for an 'Allow debugging' box."; read; exit 1; }

# Built-in plain launcher: apps + games + settings rows only
A shell pm enable com.google.android.leanbacklauncher >/dev/null 2>&1
A shell pm list packages -e | grep -q "package:com.google.android.leanbacklauncher$" || { echo "Built-in launcher unavailable, stopping so the TV keeps a home screen."; read; exit 1; }

: > "$HERE/disabled.txt"
for p in \
  com.google.android.leanbacklauncher.recommendations \
  com.google.android.tvrecommendations \
  com.google.android.tvlauncher \
  com.google.android.backdrop \
  com.google.android.feedback \
  com.google.android.tv.bugreportsender \
  com.mstar.android.tv.retail.demo \
  com.android.dreams.basic \
  com.google.android.music \
  com.google.android.videos \
  com.google.android.play.games \
  air.com.vudu.air.DownloaderTablet ; do
  if A shell pm disable-user --user 0 "$p" 2>&1 | grep -qi "new state: disabled"; then
    echo "Off: $p"; echo "$p" >> "$HERE/disabled.txt"
  fi
done

A shell input keyevent KEYCODE_HOME
sleep 3
HOMEAPP=$(A shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1)
echo "Home screen is now: $HOMEAPP"
case "$HOMEAPP" in *leanbacklauncher*) echo "DONE. Clean home screen is live.";;
  *) echo "Home didn't switch. Restoring the old one."; A shell pm enable com.google.android.tvlauncher;;
esac
read -p "Press Return to close."
