#!/bin/bash
# Build Drive Guard APK with the Android SDK command-line tools (no Gradle).
#   ./build.sh            -> DriveGuard.apk
#   ./build.sh install    -> build + install on a USB-connected phone (adb)
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
PLATFORM="$SDK/platforms/android-36/android.jar"
BT="$SDK/build-tools/37.0.0"
MIN_SDK=24
TARGET_SDK=35
VERSION_CODE=1
VERSION_NAME=1.0
OUT=build
APK=DriveGuard.apk
KEYSTORE=keystore/driveguard.jks
KEYPASS=driveguard   # local signing key for sideloading, not a secret

for f in "$PLATFORM" "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner"; do
  [ -e "$f" ] || { echo "Missing $f - install the Android SDK (see README)"; exit 1; }
done

echo "[1/6] resources"
rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex"
"$BT/aapt2" compile --dir app/res -o "$OUT/res/"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$PLATFORM" \
  --manifest app/AndroidManifest.xml --java "$OUT/gen" \
  --min-sdk-version $MIN_SDK --target-sdk-version $TARGET_SDK \
  --version-code $VERSION_CODE --version-name $VERSION_NAME \
  "$OUT"/res/*.flat

echo "[2/6] java"
# Java 8 library (has the lambda support classes) + android.jar; d8 converts lambdas
javac --release 8 -Xlint:-options -Xlint:deprecation -encoding UTF-8 \
  -classpath "$PLATFORM" -d "$OUT/classes" \
  $(find app/src "$OUT/gen" -name '*.java')

echo "[3/6] dex"
"$BT/d8" --release --min-api $MIN_SDK --lib "$PLATFORM" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

echo "[4/6] package"
(cd "$OUT/dex" && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[5/6] sign"
if [ ! -f "$KEYSTORE" ]; then
  mkdir -p keystore
  keytool -genkeypair -keystore "$KEYSTORE" -storepass $KEYPASS -keypass $KEYPASS \
    -alias driveguard -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Drive Guard" >/dev/null 2>&1
fi
"$BT/apksigner" sign --v4-signing-enabled false --ks "$KEYSTORE" --ks-pass pass:$KEYPASS --ks-key-alias driveguard \
  --out "$APK" "$OUT/aligned.apk"
"$BT/apksigner" verify "$APK"

echo "[6/6] done: $APK ($(du -h "$APK" | cut -f1))"

if [ "${1:-}" = "install" ]; then
  "$SDK/platform-tools/adb" install -r "$APK"
fi
