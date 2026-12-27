#!/bin/bash
# Installs (or updates) the Midnight Ember home screen + browser, turns off the stock ad launcher,
# and switches on the "Home screen guard" that brings Home back whenever the TV turns on.
# Everything here is reversed by "Undo Fix TV.command".
cd "$(dirname "$0")"; HERE="$(pwd)"
ADB="$(command -v adb || { [ -x "$HOME/Library/Android/sdk/platform-tools/adb" ] && echo "$HOME/Library/Android/sdk/platform-tools/adb"; } || echo "$HOME/platform-tools/adb")"
read -p "TV IP address [192.168.40.5]: " IP; IP=${IP:-192.168.40.5}
T="$IP:5555"
link() {
  for i in $(seq 1 20); do
    "$ADB" connect "$T" >/dev/null 2>&1
    [ "$("$ADB" -s "$T" get-state 2>/dev/null)" = "device" ] && return 0
    sleep 3
  done; return 1
}
link || { echo "Can't connect. Make sure the TV is ON (not standby) and accept any Allow box on screen."; read; exit 1; }
A() { "$ADB" -s "$T" "$@"; }

echo "Installing home screen..."
if ! A install -r "$HERE/Home.apk" 2>&1 | tee /tmp/home-install.log | grep -q Success; then
  if grep -q INCOMPATIBLE /tmp/home-install.log; then
    # Older copy signed with a different key: replace it.
    A uninstall com.simeon.home >/dev/null 2>&1
    A install "$HERE/Home.apk" | grep -q Success || { echo "Install failed. If a Play Protect box showed, choose Install anyway and run again."; read; exit 1; }
  else
    cat /tmp/home-install.log; echo "Install failed. If a Play Protect box showed, choose Install anyway and run again."; read; exit 1
  fi
fi

echo "Turning off the stock ad launcher (Undo turns it back on)..."
A shell pm disable-user --user 0 com.google.android.tvlauncher >/dev/null
grep -qx com.google.android.tvlauncher "$HERE/disabled.txt" 2>/dev/null || echo com.google.android.tvlauncher >> "$HERE/disabled.txt"

echo "Switching on the home screen guard..."
A shell settings put secure enabled_accessibility_services com.simeon.home/com.simeon.home.HomeGuard
A shell settings put secure accessibility_enabled 1
A shell cmd package set-home-activity com.simeon.home/.HomeActivity >/dev/null 2>&1

echo "Fixing the clock..."
# This TV's "automatic time" ignores time spent in standby and sets the clock back by that much on every
# wake-up. The hardware clock keeps correct time on its own, so turn automatic time off (time zone stays
# automatic, so daylight saving still changes) and set the clock once from this Mac.
A shell settings put global auto_time 0
A shell service call alarm 2 i64 "$(python3 -I -c 'import time;print(int(time.time()*1000))')" >/dev/null
echo "TV clock: $(A shell 'date "+%a %b %d %I:%M %p"')"

A shell input keyevent KEYCODE_HOME; sleep 3
TOP=$(A shell dumpsys activity activities | grep -m1 mResumedActivity | sed 's/.*u0 //;s/ .*//')
HOMEAPP=$(A shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1)
GUARD=$(A shell dumpsys accessibility | grep -c "Home screen guard")
echo ""
echo "On screen:   $TOP"
echo "Home button: $HOMEAPP"
echo "Guard:       $([ "$GUARD" -gt 0 ] && echo running || echo NOT running)"
case "$TOP$HOMEAPP" in
  *com.simeon.home*com.simeon.home*) [ "$GUARD" -gt 0 ] && echo "DONE." || echo "Home is set, but the guard isn't running. Tell Claude.";;
  *) echo "Something's off. Send Claude a screenshot of this window.";;
esac
read -p "Press Return to close."
