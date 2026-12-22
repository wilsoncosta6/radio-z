#!/usr/bin/env bash
# Build manual da Rádio Z 98.6 FM, sem Gradle.
# Requer JDK 17 e Android SDK (platform 34, build-tools 34) em
# ~/workspace/android-toolchain (ver README.md).
set -euo pipefail

PROJECT="$(cd "$(dirname "$0")" && pwd)"
TOOLCHAIN="$HOME/workspace/android-toolchain"
export JAVA_HOME="$TOOLCHAIN/jdk-17.0.21.1+2"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$TOOLCHAIN/sdk/build-tools/34.0.0"
ANDROID_JAR="$TOOLCHAIN/sdk/platforms/android-34/android.jar"
APP="$PROJECT/app/src/main"
BUILD="$PROJECT/build"
OUT_APK="$PROJECT/radio-z-98-6-fm.apk"

rm -rf "$BUILD"
mkdir -p "$BUILD/res" "$BUILD/classes" "$BUILD/dex" "$BUILD/gen"

echo "== recursos =="
"$BT/aapt2" compile --dir "$APP/res" -o "$BUILD/res.zip"
"$BT/aapt2" link \
  -o "$BUILD/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$APP/AndroidManifest.xml" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --version-code 5 \
  --version-name 1.04 \
  --java "$BUILD/gen" \
  -A "$APP/assets" \
  "$BUILD/res.zip"

echo "== java =="
"$JAVA_HOME/bin/javac" -encoding UTF-8 --release 8 \
  -classpath "$ANDROID_JAR" \
  -d "$BUILD/classes" \
  "$APP/java/com/radioz/app/MainActivity.java" \
  "$APP/java/com/radioz/app/RadioService.java" \
  "$APP/java/com/radioz/app/MediaListener.java" \
  $(find "$BUILD/gen" -name "R.java")

echo "== dex =="
"$BT/d8" --release --min-api 26 --lib "$ANDROID_JAR" \
  --output "$BUILD/dex" \
  $(find "$BUILD/classes" -name "*.class")

cp "$BUILD/base.apk" "$BUILD/unsigned.apk"
cd "$BUILD/dex" && zip -q "$BUILD/unsigned.apk" classes.dex

echo "== assinatura =="
KEYSTORE="${KEYSTORE:-$PROJECT/radioz.keystore}"
KEYSTORE_PASS="${KEYSTORE_PASS:?Defina KEYSTORE_PASS com a senha da sua keystore}"
KEY_PASS="${KEY_PASS:-$KEYSTORE_PASS}"
if [ ! -f "$KEYSTORE" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -v \
    -keystore "$KEYSTORE" -alias radioz \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KEYSTORE_PASS" -keypass "$KEY_PASS" \
    -dname "CN=Radio Z, OU=Uso pessoal, O=Wilson, L=Lavras, ST=MG, C=BR"
fi
"$BT/zipalign" -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"
"$BT/apksigner" sign \
  --ks "$KEYSTORE" --ks-key-alias radioz \
  --ks-pass "pass:$KEYSTORE_PASS" --key-pass "pass:$KEY_PASS" \
  --out "$OUT_APK" "$BUILD/aligned.apk"

echo "== verificação =="
"$BT/apksigner" verify --verbose "$OUT_APK"
"$BT/aapt2" dump badging "$OUT_APK"
ls -la "$OUT_APK"
echo "APK pronto: $OUT_APK"
