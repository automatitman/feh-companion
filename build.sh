#!/usr/bin/env bash
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-$HOME/.local/share/android-sdk}"
PLATFORM_JAR="$SDK/platforms/android-34/android.jar"
BT="$SDK/build-tools/34.0.0"
BUILD="$DIR/build"
DIST="$DIR/dist"
KEYSTORE="$HOME/.local/share/android-sdk/feh-companion.keystore"

rm -rf "$BUILD"
mkdir -p "$BUILD/res-compiled" "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" "$DIST"

echo "[1/5] Compiling resources & linking manifest + bundled assets via aapt2 (muvm + FEX)..."
muvm -- FEXBash -c "
  set -e
  '$BT/aapt2' compile --dir '$DIR/res' -o '$BUILD/res-compiled/res.zip'
  '$BT/aapt2' link \
    -o '$BUILD/unsigned.apk' \
    -I '$PLATFORM_JAR' \
    --manifest '$DIR/AndroidManifest.xml' \
    -A '$DIR/assets' \
    --java '$BUILD/gen' \
    '$BUILD/res-compiled/res.zip'
"

echo "[2/5] Compiling Java sources natively on aarch64 OpenJDK..."
mapfile -t JAVA_FILES < <(find "$DIR/src" "$BUILD/gen" -name '*.java')
javac --release 11 -classpath "$PLATFORM_JAR" -d "$BUILD/classes" "${JAVA_FILES[@]}"

echo "[3/5] Converting bytecode to Android DEX via d8..."
mapfile -t CLASS_FILES < <(find "$BUILD/classes" -name '*.class')
"$SDK/cmdline-tools/latest/bin/d8" \
  --min-api 26 \
  --lib "$PLATFORM_JAR" \
  --output "$BUILD/dex" \
  "${CLASS_FILES[@]}"

echo "[4/5] Packaging classes.dex & aligning APK..."
(cd "$BUILD/dex" && zip -q -u "$BUILD/unsigned.apk" classes.dex)
muvm -- FEXBash -c "'$BT/zipalign' -f -p 4 '$BUILD/unsigned.apk' '$BUILD/aligned.apk'"

echo "[5/5] Signing APK with apksigner..."
if [[ ! -f "$KEYSTORE" ]]; then
  keytool -genkeypair -v -keystore "$KEYSTORE" -alias fehcomp \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass fehcomp2012 -keypass fehcomp2012 \
    -dname "CN=FEH Companion, O=Kaupa, C=US" >/dev/null 2>&1
fi

OUT_APK="$DIST/FEH-Companion.apk"
java -jar "$BT/lib/apksigner.jar" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias fehcomp \
  --ks-pass pass:fehcomp2012 \
  --key-pass pass:fehcomp2012 \
  --out "$OUT_APK" \
  "$BUILD/aligned.apk"

java -jar "$BT/lib/apksigner.jar" verify --print-certs "$OUT_APK"
unzip -l "$OUT_APK" | grep -E 'assets/|classes\.dex'
ls -lh "$OUT_APK"
cp -f "$OUT_APK" "$HOME/Downloads/FEH-Companion.apk"
echo ""
echo "Built & signed: $OUT_APK"
echo "Also copied to: $HOME/Downloads/FEH-Companion.apk"
