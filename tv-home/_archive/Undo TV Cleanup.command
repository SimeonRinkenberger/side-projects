#!/bin/bash
cd "$(dirname "$0")"
ADB="$(command -v adb || echo "$HOME/platform-tools/adb")"
read -p "TV IP address: " IP
"$ADB" connect "$IP:5555"
while read p; do [ -n "$p" ] && "$ADB" -s "$IP:5555" shell pm enable "$p" && echo "Re-enabled $p"; done < disabled.txt
echo "Stock home screen restored. Press HOME on the remote."
read -p "Press Return to close."
