#!/bin/bash
# Installs the custom ad-free home screen (Home.apk) and makes it the TV's only home.
cd "$(dirname "$0")"; HERE="$(pwd)"
ADB="$(command -v adb || echo "$HOME/platform-tools/adb")"
read -p "TV IP address: " IP
"$ADB" kill-server >/dev/null 2>&1; "$ADB" start-server >/dev/null 2>&1
"$ADB" connect "$IP:5555"
for i in $(seq 1 15); do [ "$("$ADB" -s "$IP:5555" get-state 2>/dev/null)" = "device" ] && break; sleep 2; done
A() { "$ADB" -s "$IP:5555" "$@"; }
[ "$(A get-state 2>/dev/null)" = "device" ] || { echo "Not connected/authorized. Check the TV for the Allow box."; read; exit 1; }

echo "Installing home screen..."
A install -r "$HERE/Home.apk" || { echo "Install failed. If the TV showed a Play Protect box, choose Install anyway and run again."; read; exit 1; }
A shell cmd package set-home-activity com.simeon.home/.HomeActivity >/dev/null 2>&1

echo "Turning off the old ad home screen..."
A shell pm disable-user --user 0 com.google.android.tvlauncher
grep -qx com.google.android.tvlauncher "$HERE/disabled.txt" 2>/dev/null || echo com.google.android.tvlauncher >> "$HERE/disabled.txt"

A shell input keyevent KEYCODE_HOME; sleep 3
HOMEAPP=$(A shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1)
case "$HOMEAPP" in
  *com.simeon.home*) echo "DONE. New home screen is live. Restarting the TV..."; A reboot;;
  *) echo "Home didn't switch ($HOMEAPP). Restoring the old one."; A shell pm enable com.google.android.tvlauncher;;
esac
read -p "Press Return to close."
