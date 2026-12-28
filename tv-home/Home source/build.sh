#!/bin/bash
# Builds ../Home.apk from this folder with the Android SDK command-line tools (no Gradle).
# Signs with home.keystore here, created on first run. Keep it: the TV only accepts updates signed with the same key.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$SDK/platforms/$(ls "$SDK/platforms" | sort -V | tail -1)/android.jar"
OUT="build"
rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/dex"

if [ ! -f home.keystore ]; then
  keytool -genkeypair -keystore home.keystore -storepass simeonhome -keypass simeonhome \
    -alias home -keyalg RSA -keysize 2048 -validity 36500 -dname "CN=Home" >/dev/null
fi

"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -o "$OUT/unsigned.apk" "$OUT/res.zip"
javac -nowarn -source 8 -target 8 -bootclasspath "$JAR" -d "$OUT/classes" $(find src -name '*.java') > "$OUT/javac.txt" 2>&1 || { cat "$OUT/javac.txt"; echo "Compile failed"; exit 1; }
grep -v "^warning: \[options\]" "$OUT/javac.txt" || true
"$BT/d8" --min-api 21 --lib "$JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
(cd "$OUT/dex" && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks home.keystore --ks-pass pass:simeonhome --key-pass pass:simeonhome --out ../Home.apk "$OUT/aligned.apk"
rm -f ../Home.apk.idsig
echo "Built $(cd .. && pwd)/Home.apk"
