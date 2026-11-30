#!/usr/bin/env bash
# Reproduces build.ps1 on a Linux GitHub runner using the GitHub-hosted SDK.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
: "${ANDROID_HOME:=/usr/local/lib/android/sdk}"
export ANDROID_HOME
PLATFORM="$ANDROID_HOME/platforms/android-35"
BUILD_TOOLS="$ANDROID_HOME/build-tools/35.0.0"

AAPT2="$BUILD_TOOLS/aapt2"
D8="$BUILD_TOOLS/d8"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"
ANDROID_JAR="$PLATFORM/android.jar"

WORK="$RUNNER_TEMP/FxxkHaoce-build"
STAGE="$RUNNER_TEMP/FxxkHaoce-stage"
STUB_CLASSES="$WORK/stubs"
CLASSES="$WORK/classes"
CLASSES_JAR="$WORK/classes.jar"
DEX_DIR="$WORK/dex"
RES_ZIP="$WORK/compiled-res.zip"
UNSIGNED="$WORK/FxxkHaoce-unsigned.apk"
ALIGNED="$WORK/FxxkHaoce-aligned.apk"
SIGNED="$WORK/FxxkHaoce.apk"
KEYSTORE="$WORK/debug.keystore"

rm -rf "$WORK" "$STAGE" "$ROOT/build"
mkdir -p "$WORK" "$STAGE" "$ROOT/build" "$STUB_CLASSES" "$CLASSES" "$DEX_DIR"
cp -r "$ROOT/src" "$STAGE/src"
cp -r "$ROOT/stubs" "$STAGE/stubs"

for tool in "$AAPT2" "$D8" "$ZIPALIGN" "$APKSIGNER"; do
  test -x "$tool" || { echo "Missing build tool: $tool" >&2; exit 1; }
done
test -f "$ANDROID_JAR"

# 1. Java
javac -encoding UTF-8 -source 8 -target 8 -cp "$ANDROID_JAR" \
  -d "$STUB_CLASSES" $(find "$STAGE/stubs" -name '*.java')
javac -encoding UTF-8 -source 8 -target 8 \
  -cp "$ANDROID_JAR:$STUB_CLASSES" -d "$CLASSES" \
  $(find "$STAGE/src/main/java" -name '*.java')

# 2. Resources
"$AAPT2" compile --dir "$STAGE/src/main/res" -o "$RES_ZIP"
"$AAPT2" link \
  -I "$ANDROID_JAR" \
  --manifest "$STAGE/src/main/AndroidManifest.xml" \
  -A "$STAGE/src/main/assets" \
  -R "$RES_ZIP" \
  --auto-add-overlay \
  -o "$UNSIGNED"

# 3. DEX
jar cf "$CLASSES_JAR" -C "$CLASSES" .
"$D8" --min-api 23 --lib "$ANDROID_JAR" --output "$DEX_DIR" "$CLASSES_JAR"
(cd "$DEX_DIR" && jar uf "$UNSIGNED" classes.dex)

# 4. Align + sign + verify
"$ZIPALIGN" -f 4 "$UNSIGNED" "$ALIGNED"
keytool -genkeypair \
  -keystore "$KEYSTORE" -storepass android -keypass android \
  -alias debug -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=FxxkHaoce,O=YSJohnson,C=CN" >/dev/null 2>&1
"$APKSIGNER" sign \
  --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$SIGNED" "$ALIGNED"
"$APKSIGNER" verify --verbose "$SIGNED"

cp "$SIGNED" "$ROOT/build/FxxkHaoce.apk"
echo "APK built: $ROOT/build/FxxkHaoce.apk"
