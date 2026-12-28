#!/bin/zsh
# Builds Couch and puts it on an iPhone: yours, or someone else's the first time you plug it in.
# A phone that's new to your Apple developer team is added to it here (Apple allows 100 iPhones a year).
cd "$(dirname "$0")" || exit 1
stop() { echo; echo "$1"; [ -t 0 ] && { echo "Press Return to close."; read -r; }; exit 1; }

command -v xcodegen >/dev/null || stop "This needs xcodegen: brew install xcodegen"
[ -f Local.xcconfig ] || { cp Local.example.xcconfig Local.xcconfig; stop "Fill in couch/Local.xcconfig, then run this again."; }

OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
xcrun devicectl list devices --json-output "$OUT/devices.json" >/dev/null 2>&1
PHONES=("${(@f)$(/usr/bin/python3 -I - "$OUT/devices.json" <<'P'
import json, sys
for d in json.load(open(sys.argv[1]))["result"]["devices"]:
    h, c = d["hardwareProperties"], d["connectionProperties"]
    if h.get("reality") == "physical" and h.get("platform") == "iOS" and c.get("pairingState") == "paired":
        print(h["udid"] + "\t" + d["deviceProperties"].get("name", "iPhone"))
P
)}")
PHONES=(${PHONES:#})
(( $#PHONES )) || stop "No iPhone found. Plug it in, unlock it, tap Trust, and run this again."

PICK=1
if (( $#PHONES > 1 )); then
  echo "Which iPhone?"
  for i in {1..$#PHONES}; do echo "  $i  ${PHONES[$i]#*$'\t'}"; done
  read -r "PICK?Number: "
  [[ "$PICK" == <-> ]] && (( PICK >= 1 && PICK <= $#PHONES )) || stop "That isn't one of them."
fi
UDID=${PHONES[$PICK]%%$'\t'*} NAME=${PHONES[$PICK]#*$'\t'}

echo "Building Couch for $NAME..."
xcodegen generate -q || stop "xcodegen failed."
mkdir -p build; rm -f build/WithoutSiri.xcconfig
build() {
  xcodebuild build -project Couch.xcodeproj -scheme Couch -configuration Release -destination "id=$UDID" \
    -derivedDataPath build -allowProvisioningUpdates -allowProvisioningDeviceRegistration > "$OUT/build.log" 2>&1
}
build || {
  # Siri's permission needs Xcode signed in. Everything else works without it.
  if grep -qiE "error:.*(siri|app groups?|application-groups)" "$OUT/build.log"; then
    NOTE="Siri will know about 170 titles and a few commands. To ask for anything, sign in at Xcode > Settings > Apple Accounts, then run this again."
    # In a file, because Xcode checks permissions without looking at settings from the command line.
    print "SIRI_ENTITLEMENTS =\nTALK_ENTITLEMENTS =" > build/WithoutSiri.xcconfig
    # Otherwise Siri offers it every "play" and then says Couch isn't set up for that.
    /usr/libexec/PlistBuddy -c "Delete :INIntentsSupported" -c "Delete :INSupportedMediaCategories" Info.plist
    /usr/libexec/PlistBuddy -c "Delete :NSExtension:NSExtensionAttributes:IntentsSupported:0" Talk/Info.plist
    build
  else false; fi
} || {
  grep -E "error:" "$OUT/build.log" | sort -u | head -5
  stop "It didn't build. If it says No Accounts or no profile, sign in at Xcode > Settings > Apple Accounts. If it's about Developer Mode, turn it on: Settings > Privacy & Security > Developer Mode on the phone."
}

echo "Installing..."
for try in 1 2 3; do # the wireless link to a phone sometimes drops once
  xcrun devicectl device install app --device "$UDID" --timeout 90 build/Build/Products/Release-iphoneos/Couch.app > "$OUT/install.log" 2>&1 && {
    echo "Done. Open Couch on $NAME."; [ -n "$NOTE" ] && echo "$NOTE"; exit 0
  }
  sleep 2
done
tail -3 "$OUT/install.log"
stop "Couldn't install. Unlock the phone, keep it close (or plugged in), and run this again."
