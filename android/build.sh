#!/usr/bin/env bash
# 无第三方依赖构建 new tvbox APK（仅需 Android SDK platform 与 build-tools）
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-/root/.codebuddy/artifact/2f8a7d30-9c21-4f0b-1da6-e4bc07b8d000/android-sdk}"
BT="$SDK/build-tools/35.0.0"
JAR="$SDK/platforms/android-35/android.jar"
OUT="${1:-/workspace/newtvbox-tv.apk}"
WORK="${BUILD_WORK:-/root/.codebuddy/artifact/2f8a7d30-9c21-4f0b-1da6-e4bc07b8d000/apk-build}"
KS="${KEYSTORE:-$WORK/release.keystore}"

rm -rf "$WORK/res.zip" "$WORK/gen" "$WORK/classes" "$WORK/dex"
mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex"

# 1) 编译资源
"$BT/aapt2" compile --dir "$ROOT/res" -o "$WORK/res.zip"

# 2) 链接资源与 Manifest，生成 R.java（空壳应用可无 assets 目录）
LINK_ARGS=(-o "$WORK/base.apk" -I "$JAR"
  --manifest "$ROOT/AndroidManifest.xml"
  -R "$WORK/res.zip"
  --java "$WORK/gen" --auto-add-overlay)
if [ -d "$ROOT/assets" ]; then LINK_ARGS+=(-A "$ROOT/assets"); fi
"$BT/aapt2" link "${LINK_ARGS[@]}"

# 3) 编译 Java
find "$ROOT/src" "$WORK/gen" -name '*.java' | sort > "$WORK/sources.txt"
javac -source 8 -target 8 -encoding UTF-8 -bootclasspath "$JAR" -classpath "$JAR" \
  -d "$WORK/classes" @"$WORK/sources.txt"

# 4) 转 dex 并写入 APK
mapfile -t CLASSES < <(find "$WORK/classes" -name '*.class' | sort)
"$BT/d8" --min-api 21 --lib "$JAR" --output "$WORK/dex" "${CLASSES[@]}"
python3 - "$WORK/base.apk" "$WORK/dex/classes.dex" <<'PY'
import sys, zipfile
apk, dex = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(dex, 'classes.dex')
PY

# 5) 对齐与签名
"$BT/zipalign" -f -p 4 "$WORK/base.apk" "$WORK/aligned.apk"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias release -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=newtvbox, OU=TVBox, O=wo4692, L=CN, ST=CN, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT" "$WORK/aligned.apk"
"$BT/apksigner" verify --print-certs "$OUT"
echo "APK READY: $OUT ($(du -h "$OUT" | cut -f1))"
