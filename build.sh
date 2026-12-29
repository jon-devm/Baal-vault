#!/usr/bin/env bash
# Compila o APK sem Gradle: aapt2 + javac + d8 + zipalign + apksigner.
# Requer JDK 17 e Android SDK com platforms;android-34 e build-tools;34.0.0
# (ANDROID_HOME ou ~/workspace/.tools/android-sdk, JAVA_HOME ou .tools/jdk-17*).
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$(echo ~/workspace/.tools/jdk-17*)}"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_HOME:-$HOME/workspace/.tools/android-sdk}"
BT="$SDK/build-tools/34.0.0"
AJAR="$SDK/platforms/android-34/android.jar"
OUT=build; rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$AJAR" \
  --manifest app/src/main/AndroidManifest.xml \
  -A app/src/main/assets \
  --java "$OUT/gen" \
  --min-sdk-version 28 --target-sdk-version 34 \
  "$OUT/res.zip"

find app/src/main/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 -source 17 -target 17 -cp "$AJAR" -d "$OUT/classes" @"$OUT/sources.txt"
"$BT/d8" --lib "$AJAR" --min-api 28 --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

cd "$OUT"
cp base.apk unsigned.apk
zip -q unsigned.apk -j dex/classes.dex
"$BT/zipalign" -f 4 unsigned.apk aligned.apk
cd ..
# Assinatura de release via Secrets do GitHub Actions (nunca no repo):
# RELEASE_KEYSTORE_BASE64, RELEASE_KEYSTORE_PASSWORD, RELEASE_KEY_ALIAS, RELEASE_KEY_PASSWORD
if [ -n "${RELEASE_KEYSTORE_BASE64:-}" ]; then
  echo "Assinatura: release via Secrets"
  echo "$RELEASE_KEYSTORE_BASE64" | base64 -d > "$OUT/release.keystore"
  "$BT/apksigner" sign --ks "$OUT/release.keystore" \
    --ks-pass "pass:${RELEASE_KEYSTORE_PASSWORD:?}" \
    --ks-key-alias "${RELEASE_KEY_ALIAS:?}" \
    --key-pass "pass:${RELEASE_KEY_PASSWORD:?}" \
    --out baal-vault.apk "$OUT/aligned.apk"
  rm -f "$OUT/release.keystore"
else
  if [ "${GITHUB_ACTIONS:-}" = "true" ]; then echo "ERRO: Secrets de assinatura ausentes no CI" >&2; exit 1; fi
  echo "Assinatura: debug local"
  if [ ! -f debug.keystore ]; then
    keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
      -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
      -dname "CN=Android Debug,O=baal vault,C=BR" >/dev/null 2>&1
  fi
  "$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android \
    --out baal-vault.apk "$OUT/aligned.apk"
fi
"$BT/apksigner" verify --print-certs baal-vault.apk | head -3
ls -lh baal-vault.apk
