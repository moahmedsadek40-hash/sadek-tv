#!/bin/bash
# Builds Sadek Tv without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Requires: JDK 17 (javac/keytool/java), Android build-tools 34 (aapt2/d8/zipalign/apksigner),
#           platform android-35 android.jar. See README.md for the exact download URLs.
# Signing needs a keystore you supply:  KEYSTORE=/path/x.jks KS_PASS=... ./build.sh
set -e
HERE=$(cd "$(dirname "$0")" && pwd)

SDK=${SDK:-$HOME/sdk}
BUILD_TOOLS=${BUILD_TOOLS:-$SDK/bt/android-14}
ANDROID_JAR=${ANDROID_JAR:-$SDK/plat/android-35/android.jar}
JAVA_BIN=${JAVA_BIN:-$(dirname "$(command -v javac)")}
export PATH="$JAVA_BIN:$PATH"

SRC=${SRC:-$HERE/source}
OUT=${OUT:-$HERE/out}
VERSION_CODE=${VERSION_CODE:-1}
VERSION_NAME=${VERSION_NAME:-1.0}
KS_ALIAS=${KS_ALIAS:-tvremote}

: "${KEYSTORE:?set KEYSTORE to a .jks that holds the release key}"
: "${KS_PASS:?set KS_PASS to the keystore password (environment only, never a file)}"
[ -f "$ANDROID_JAR" ] || { echo "missing android.jar at $ANDROID_JAR"; exit 1; }
[ -x "$BUILD_TOOLS/aapt2" ] || { echo "missing build-tools at $BUILD_TOOLS"; exit 1; }

B=$HERE/build
mkdir -p "$OUT"
rm -rf "$B"
mkdir -p "$B/gen" "$B/classes" "$B/dex"

echo "== aapt2 compile =="
"$BUILD_TOOLS/aapt2" compile --dir "$SRC/res" -o "$B/res.zip"

echo "== aapt2 link =="
"$BUILD_TOOLS/aapt2" link -o "$B/base.apk" -I "$ANDROID_JAR" \
  --manifest "$SRC/AndroidManifest.xml" -R "$B/res.zip" --java "$B/gen" \
  --min-sdk-version 21 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" --auto-add-overlay

echo "== javac =="
"$JAVA_BIN/javac" -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR" \
  -d "$B/classes" $(find "$SRC/src" "$B/gen" -name '*.java')

echo "== d8 =="
"$BUILD_TOOLS/d8" --min-api 21 --lib "$ANDROID_JAR" --output "$B/dex" \
  $(find "$B/classes" -name '*.class')

echo "== package =="
cp "$B/base.apk" "$B/app.apk"
(cd "$B/dex" && zip -q "$B/app.apk" classes.dex)
"$BUILD_TOOLS/zipalign" -f -p 4 "$B/app.apk" "$B/app-aligned.apk"

echo "== sign =="
"$BUILD_TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KS_ALIAS" \
  --ks-pass env:KS_PASS --key-pass env:KS_PASS \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$OUT/SadekTv-$VERSION_NAME.apk" "$B/app-aligned.apk"

echo "== verify =="
"$BUILD_TOOLS/apksigner" verify --print-certs "$OUT/SadekTv-$VERSION_NAME.apk"
"$BUILD_TOOLS/aapt" dump badging "$OUT/SadekTv-$VERSION_NAME.apk" | head -8
ls -l "$OUT"
