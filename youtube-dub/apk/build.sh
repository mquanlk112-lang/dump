#!/usr/bin/env bash
# Build APK bong bóng lồng tiếng YouTube (overlay + MediaSession + audio đồng bộ).
# Cần: javac, keytool, zip, curl (hoặc có sẵn build/android.jar) và các gói Termux:
#   pkg install aapt d8 apksigner zipalign openjdk-17
set -euo pipefail
cd "$(dirname "$0")"
B=build
mkdir -p "$B"

if [ ! -s "$B/android.jar" ]; then
  echo "[apk] tải android.jar (Android 14)..."
  curl -fL -o "$B/android.jar" "https://github.com/Sable/android-platforms/raw/master/android-34/android.jar"
fi

if [ ! -f "$B/debug.keystore" ]; then
  echo "[apk] tạo keystore debug..."
  keytool -genkeypair -keystore "$B/debug.keystore" -storepass android -alias androiddebugkey \
    -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

rm -rf "$B/gen" "$B/obj" "$B/dex" "$B/app-unaligned.apk" "$B/app-aligned.apk"
mkdir -p "$B/gen" "$B/obj" "$B/dex"

echo "[apk] sinh R.java..."
aapt package -f -m -J "$B/gen" -M AndroidManifest.xml -S res -I "$B/android.jar" >/dev/null

echo "[apk] biên dịch Java..."
if ! javac -encoding UTF-8 -source 8 -target 8 -classpath "$B/android.jar" -d "$B/obj" \
  "$B/gen/com/loctieng/youtube/R.java" $(find src/com/loctieng/youtube -name '*.java' | sort) 2>"$B/javac.log"; then
  cat "$B/javac.log"
  exit 1
fi
grep -vE 'warning:|Note:' "$B/javac.log" || true

echo "[apk] dex + đóng gói..."
d8 --min-api 24 --lib "$B/android.jar" --output "$B/dex" $(find "$B/obj" -name '*.class')
aapt package -f -M AndroidManifest.xml -S res -I "$B/android.jar" -F "$B/app-unaligned.apk" >/dev/null
(cd "$B/dex" && zip -q -u ../app-unaligned.apk classes.dex)
zipalign -f -p 4 "$B/app-unaligned.apk" "$B/app-aligned.apk"

echo "[apk] ký APK..."
apksigner sign --ks "$B/debug.keystore" --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out youtube-dub.apk "$B/app-aligned.apk"
apksigner verify --verbose youtube-dub.apk | head -5
ls -lh youtube-dub.apk
sha256sum youtube-dub.apk
