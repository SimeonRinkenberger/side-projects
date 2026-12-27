#!/bin/bash
# Strips the Philips Android/Google TV down to a plain app grid.
# Everything is DISABLED, not deleted. Run "Undo TV Cleanup.command" to reverse.
cd "$(dirname "$0")"
HERE="$(pwd)"
TOOLS="$HOME/platform-tools"

echo "== Philips TV cleanup =="

# 1. Get adb
if command -v adb >/dev/null 2>&1; then ADB="$(command -v adb)"
elif [ -x "$TOOLS/adb" ]; then ADB="$TOOLS/adb"
else
  echo "Downloading Google's adb tool..."
  curl -L -o /tmp/pt.zip https://dl.google.com/android/repository/platform-tools-latest-darwin.zip || { echo "Download failed"; read; exit 1; }
  unzip -q -o /tmp/pt.zip -d "$HOME" && rm /tmp/pt.zip
  xattr -dr com.apple.quarantine "$TOOLS" 2>/dev/null
  ADB="$TOOLS/adb"
fi

# 2. Connect
read -p "TV IP address (from Settings > Network on the TV): " IP
"$ADB" disconnect >/dev/null 2>&1
"$ADB" connect "$IP:5555"
echo ">> Look at the TV now. Check 'Always allow' and press OK. Waiting..."
for i in $(seq 1 30); do
  "$ADB" -s "$IP:5555" get-state 2>/dev/null | grep -q device && break
  sleep 2; "$ADB" connect "$IP:5555" >/dev/null 2>&1
done
"$ADB" -s "$IP:5555" get-state 2>/dev/null | grep -q device || { echo "Could not connect. Is Network/USB debugging on?"; read; exit 1; }
A() { "$ADB" -s "$IP:5555" "$@"; }
echo "Connected: $(A shell getprop ro.product.model)  Android $(A shell getprop ro.build.version.release)"
A shell pm list packages > "$HERE/packages-before.txt"

# 3. Install Projectivy Launcher (clean app grid, no ads)
LAUNCHER=com.spocky.projengmenu
if ! A shell pm list packages | grep -q "$LAUNCHER"; then
  echo ">> Opening Projectivy Launcher in the Play Store on the TV. Press INSTALL with the remote."
  A shell am start -a android.intent.action.VIEW -d "market://details?id=$LAUNCHER" >/dev/null
  until A shell pm list packages | grep -q "$LAUNCHER"; do sleep 3; done
  echo "Installed."
fi

# 4. Disable stock home screens and ad/recommendation feeds (only if present)
BLOAT="
com.google.android.tvlauncher
com.google.android.apps.tv.launcherx
com.google.android.leanbacklauncher
com.google.android.tvrecommendations
com.google.android.leanbacklauncher.recommendations
com.google.android.apps.tv.dreamx
com.google.android.backdrop
com.google.android.feedback
com.google.android.tungsten.setupwraith
com.netflix.ninja.ads
com.tpvision.philipstvapp
com.tpvision.recommendations
com.tpvision.tvrecommendations
com.tpvision.smarttv.recommender
com.tpvision.ambilight.promo
com.android.dreams.basic
com.amazon.amazonvideo.livingroom.ads
"
: > "$HERE/disabled.txt"
for p in $BLOAT; do
  if A shell pm list packages | grep -qx "package:$p"; then
    if A shell pm disable-user --user 0 "$p" 2>&1 | grep -qi "disabled"; then
      echo "Disabled $p"; echo "$p" >> "$HERE/disabled.txt"
    else echo "Skipped $p (protected)"; fi
  fi
done

# 5. Set Projectivy as home and launch it
A shell cmd package set-home-activity "$LAUNCHER/.ui.home.MainActivity" >/dev/null 2>&1
A shell monkey -p "$LAUNCHER" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
A shell input keyevent KEYCODE_HOME

echo ""
echo "Done. Press HOME on the remote. If the TV asks which home app to use, pick Projectivy and 'Always'."
echo "In Projectivy settings, turn ON 'Override current launcher' so it sticks after reboots."
echo "List of what was disabled: disabled.txt (same folder)."
read -p "Press Return to close."
