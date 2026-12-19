#!/usr/bin/env bash
# Personal HRMS — APK build script
# Requires: JDK 8+, Android SDK with platforms;android-34 + build-tools;34.0.0
# Usage: ANDROID_HOME=/path/to/sdk ./build.sh [versionName]
set -euo pipefail

VERSION="${1:-1.9}"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
APP="$SCRIPT_DIR/android-src"
BUILD="$SCRIPT_DIR/build"
KEY="$SCRIPT_DIR/keys/hrms.keystore"
OUT="$SCRIPT_DIR/PersonalHRMS-v${VERSION}.apk"

BT="$ANDROID_HOME/build-tools/34.0.0"
AJ="$ANDROID_HOME/platforms/android-34/android.jar"

if [ ! -f "$AJ" ]; then
  echo "ERROR: android.jar not found at $AJ (set ANDROID_HOME)"; exit 1
fi
if [ ! -f "$KEY" ]; then
  echo "ERROR: keystore missing at $KEY"; exit 1
fi

# Keep packaged web app in sync
cp "$SCRIPT_DIR/index.html" "$APP/assets/index.html"

# Bump version in manifest
sed -i.bak \
  -e "s/android:versionCode=\"[0-9]*\"/android:versionCode=\"$(echo "$VERSION" | tr -d '.')\"/" \
  -e "s/android:versionName=\"[^\"]*\"/android:versionName=\"${VERSION}\"/" \
  "$APP/AndroidManifest.xml"
rm -f "$APP/AndroidManifest.xml.bak"

rm -rf "$BUILD"
mkdir -p "$BUILD/classes" "$BUILD/gen"

echo ">> aapt2 compile"
"$BT/aapt2" compile --dir "$APP/res" -o "$BUILD/res.zip"

echo ">> aapt2 link"
"$BT/aapt2" link -o "$BUILD/app-unsigned.apk" -I "$AJ" \
  --manifest "$APP/AndroidManifest.xml" \
  --auto-add-overlay --java "$BUILD/gen" \
  "$BUILD/res.zip"

echo ">> package assets"
(cd "$APP" && zip -qr "$BUILD/app-unsigned.apk" assets)

echo ">> javac"
set +e
javac --release 8 -encoding UTF-8 -classpath "$AJ" -d "$BUILD/classes" \
  $(find "$APP/src" -name '*.java') $(find "$BUILD/gen" -name '*.java') \
  2>"$BUILD/javac.err"
JC=$?
set -e
grep -v "Note:" "$BUILD/javac.err" || true
if [ $JC -ne 0 ]; then echo "JAVAC FAILED"; exit 1; fi

echo ">> d8"
"$BT/d8" --release --min-api 24 --output "$BUILD" $(find "$BUILD/classes" -name '*.class')
(cd "$BUILD" && zip -j app-unsigned.apk classes.dex)

echo ">> zipalign + sign"
"$BT/zipalign" -f 4 "$BUILD/app-unsigned.apk" "$BUILD/app-aligned.apk"
if [ -z "${KEYSTORE_PASSWORD:-}" ]; then
  echo "Set KEYSTORE_PASSWORD in your environment before signing." >&2
  exit 1
fi
"$BT/apksigner" sign --ks "$KEY" \
  --ks-pass "env:KEYSTORE_PASSWORD" --key-pass "env:KEYSTORE_PASSWORD" \
  --out "$OUT" "$BUILD/app-aligned.apk"
"$BT/apksigner" verify "$OUT"

echo "OK -> $OUT"
ls -lh "$OUT"
