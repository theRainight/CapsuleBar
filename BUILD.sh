#!/usr/bin/env bash
# CapsuleBar v47 一键构建脚本（自动适配 Termux ARM64 与本机 Android SDK 环境）
set -e
cd "$(dirname "$0")"

PLATFORM_JAR="${PLATFORM_JAR:-$HOME/android-sdk/platforms/android-35/android.jar}"
D8_JAR="${D8_JAR:-$HOME/android-sdk/cmdline-tools/latest/lib/r8.jar}"
AAPT2="${AAPT2:-$(command -v aapt2 || ls -d "$HOME"/android-sdk/build-tools/*/aapt2 2>/dev/null | tail -n 1)}"
ZIPALIGN="${ZIPALIGN:-$(command -v zipalign || ls -d "$HOME"/android-sdk/build-tools/*/zipalign 2>/dev/null | tail -n 1)}"
APKSIGNER="${APKSIGNER:-$(command -v apksigner || ls -d "$HOME"/android-sdk/build-tools/*/apksigner 2>/dev/null | tail -n 1)}"
KS="${KS:-$HOME/signing/debug_statusbar.keystore}"
KS_ALIAS="${KS_ALIAS:-androiddebugkey}"
KS_PASS="${KS_PASS:-android}"
VER="${VER:-v47}"
OUT_APK="CapsuleBar-$VER.apk"

echo "▶ [1/6] aapt2 编译资源并链接清单"
rm -rf build
mkdir -p build/res_flat build/gen build/classes build/dex build/stub_classes build/apkwork
"$AAPT2" compile --dir src/main/res -o build/res_flat/res.zip
"$AAPT2" link \
    -o build/base_linked.apk \
    -I "$PLATFORM_JAR" \
    --manifest src/main/AndroidManifest.xml \
    -A src/main/assets \
    --java build/gen \
    --min-sdk-version 31 \
    --target-sdk-version 35 \
    build/res_flat/res.zip

echo "▶ [2/6] 编译 Java（存根 → 主源码）"
find src/stub -name '*.java' > build/_stub_srcs.txt
javac -source 17 -target 17 -d build/stub_classes @build/_stub_srcs.txt
find src/main/java build/gen -name '*.java' > build/_main_srcs.txt
javac -source 17 -target 17 -cp "$PLATFORM_JAR:build/stub_classes" \
    -d build/classes @build/_main_srcs.txt 2>&1 | grep -v 'warning\|system modules' || true

echo "▶ [3/6] D8 → classes.dex"
java -cp "$D8_JAR" com.android.tools.r8.D8 \
    --min-api 31 \
    --lib "$PLATFORM_JAR" \
    --output build/dex $(find build/classes -name '*.class') 2>/dev/null

echo "▶ [4/6] 组包（resources.arsc 零压缩 / assets 递归）"
cd build/apkwork
unzip -q ../base_linked.apk
cp ../dex/classes.dex classes.dex
zip -q -X ../unsigned.apk AndroidManifest.xml
zip -q -0 -X ../unsigned.apk resources.arsc
zip -q -r -X ../unsigned.apk classes.dex assets/
[ -d res ] && zip -q -r -X ../unsigned.apk res/
cd ..

echo "▶ [5/6] zipalign + 签名"
if [ ! -f "$KS" ]; then
    echo "  未找到 keystore，自动生成: $KS"
    mkdir -p "$(dirname "$KS")"
    keytool -genkeypair -v -keystore "$KS" -storepass "$KS_PASS" -alias "$KS_ALIAS" \
        -keypass "$KS_PASS" -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=CircularEvoX, OU=Android, O=EvoX, L=Local, ST=Local, C=CN"
fi
"$ZIPALIGN" -f -p 4 unsigned.apk aligned.apk
"$ZIPALIGN" -c -p 4 aligned.apk
"$APKSIGNER" sign \
    --ks "$KS" \
    --ks-key-alias "$KS_ALIAS" \
    --ks-pass pass:"$KS_PASS" --key-pass pass:"$KS_PASS" \
    --out "$OUT_APK" aligned.apk

echo "▶ [6/6] 验签"
"$APKSIGNER" verify "$OUT_APK"
echo "完成: build/$OUT_APK"
if [ -d /storage/emulated/0/Download ]; then
    cp "$OUT_APK" "/storage/emulated/0/Download/$OUT_APK"
    echo "已同步复制到: /storage/emulated/0/Download/$OUT_APK"
fi
