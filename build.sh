#!/usr/bin/env bash
set -euo pipefail

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
BT="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"

rm -rf build/gen build/obj build/dex build/res.zip build/unaligned.apk build/aligned.apk build/couchweb.apk
mkdir -p build/gen build/obj build/dex

echo "[1/6] Compiling resources with aapt2..."
"$BT/aapt2" compile --dir res -o build/res.zip

echo "[2/6] Linking resources & generating R.java..."
"$BT/aapt2" link \
  -I "$PLATFORM" \
  --manifest AndroidManifest.xml \
  -A assets \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --java build/gen \
  -o build/unaligned.apk \
  build/res.zip

echo "[3/6] Compiling Java sources..."
javac --release 11 \
  -classpath "$PLATFORM" \
  -d build/obj \
  $(find src build/gen -name '*.java')

echo "[4/6] Dexing with d8..."
"$BT/d8" \
  --min-api 26 \
  --lib "$PLATFORM" \
  --output build/dex \
  $(find build/obj -name '*.class')

echo "[5/6] Adding classes.dex and aligning..."
python3 - <<'PY'
import zipfile
with zipfile.ZipFile("build/unaligned.apk", "a", zipfile.ZIP_DEFLATED) as zf:
    zf.write("build/dex/classes.dex", "classes.dex")
PY

"$BT/zipalign" -f -p 4 build/unaligned.apk build/aligned.apk

KEYSTORE="build/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass android \
    -alias couchweb \
    -keypass android \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=CouchWeb,O=Local,C=US" >/dev/null 2>&1
fi

echo "[6/6] Signing APK..."
"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:android \
  --ks-key-alias couchweb \
  --key-pass pass:android \
  --out build/couchweb.apk \
  build/aligned.apk

ls -lh build/couchweb.apk
echo "Build complete: build/couchweb.apk"
