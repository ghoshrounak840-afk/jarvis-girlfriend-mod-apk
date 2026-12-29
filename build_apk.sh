#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="/home/antigravity/jarvis-girlfriend-apk"
SDK="${ANDROID_HOME:-/opt/android-sdk}"
BUILD_TOOLS="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"

SRC_DIR="$PROJECT_DIR/app/src/main"
BUILD_DIR="$PROJECT_DIR/build"
GEN_DIR="$BUILD_DIR/gen"
OBJ_DIR="$BUILD_DIR/obj"
DEX_DIR="$BUILD_DIR/dex"
APK_OUT="$PROJECT_DIR/JARVIS-Girlfriend-Mod.apk"
KEYSTORE="$PROJECT_DIR/debug.keystore"

rm -rf "$BUILD_DIR"
mkdir -p "$GEN_DIR" "$OBJ_DIR" "$DEX_DIR"

echo "==> 1. Compiling Android resources with aapt2..."
"$BUILD_TOOLS/aapt2" compile --dir "$SRC_DIR/res" -o "$BUILD_DIR/res.zip"

echo "==> 2. Linking resources and assets into base APK..."
"$BUILD_TOOLS/aapt2" link \
  -o "$BUILD_DIR/unaligned.apk" \
  -I "$PLATFORM" \
  --manifest "$SRC_DIR/AndroidManifest.xml" \
  --java "$GEN_DIR" \
  -A "$SRC_DIR/assets" \
  "$BUILD_DIR/res.zip" \
  --auto-add-overlay

echo "==> 3. Compiling Java sources..."
find "$GEN_DIR" "$SRC_DIR/java" -name "*.java" > "$BUILD_DIR/sources.txt"
javac -source 11 -target 11 \
  -encoding UTF-8 \
  -cp "$PLATFORM" \
  -d "$OBJ_DIR" \
  @"$BUILD_DIR/sources.txt"

echo "==> 4. Converting bytecode to DEX with d8..."
find "$OBJ_DIR" -name "*.class" > "$BUILD_DIR/classes.txt"
"$BUILD_TOOLS/d8" \
  --lib "$PLATFORM" \
  --min-api 24 \
  --output "$DEX_DIR" \
  $(cat "$BUILD_DIR/classes.txt")

echo "==> 5. Adding classes.dex to APK..."
(cd "$DEX_DIR" && zip -q "$BUILD_DIR/unaligned.apk" classes.dex)

echo "==> 6. Aligning APK with zipalign..."
"$BUILD_TOOLS/zipalign" -f -p 4 "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/aligned.apk"

echo "==> 7. Creating signing keystore (if missing)..."
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass jarvis123 \
    -alias jarvisgf \
    -keypass jarvis123 \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=JARVIS Girlfriend Mod,O=Jarvis,C=IN" >/dev/null 2>&1
fi

echo "==> 8. Signing APK with apksigner (v1+v2+v3)..."
"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:jarvis123 \
  --key-pass pass:jarvis123 \
  --ks-key-alias jarvisgf \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "$APK_OUT" \
  "$BUILD_DIR/aligned.apk"

echo "==> DONE! Built: $APK_OUT"
ls -lh "$APK_OUT"
