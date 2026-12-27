#!/bin/bash
# Puts the TV back the way it came: stock launcher and apps on, custom home screen removed.
cd "$(dirname "$0")"
ADB="$(command -v adb || { [ -x "$HOME/Library/Android/sdk/platform-tools/adb" ] && echo "$HOME/Library/Android/sdk/platform-tools/adb"; } || echo "$HOME/platform-tools/adb")"
read -p "TV IP address [192.168.40.5]: " IP; IP=${IP:-192.168.40.5}
"$ADB" connect "$IP:5555"
A() { "$ADB" -s "$IP:5555" "$@"; }
[ -f removed.txt ] && while read p; do [ -n "$p" ] && A shell cmd package install-existing "$p" >/dev/null && echo "Restored: $p"; done < removed.txt
[ -f disabled.txt ] && while read p; do [ -n "$p" ] && A shell pm enable "$p" >/dev/null && echo "Back on: $p"; done < disabled.txt
for k in window_animation_scale transition_animation_scale animator_duration_scale; do A shell settings put global $k 1; done
A shell settings delete secure enabled_accessibility_services >/dev/null
A shell settings put secure accessibility_enabled 0
A shell settings put global auto_time 1
A uninstall com.simeon.home >/dev/null 2>&1
A reboot
read -p "Done, TV restarting. Press Return to close."
