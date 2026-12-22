#!/bin/bash
# Пересборка libheif_jni.so и libc++_shared.so под 16 KB page size (блок 62.6).
#
# Требуется клон https://github.com/aliyun/heif-decoder-lib (по умолчанию
# ожидается в /tmp/heif-decoder-lib; переопределяется HEIF_REPO).
# Результат кладётся в app/src/main/jniLibs/<abi>/ и подхватывается сборкой
# через packaging { jniLibs { pickFirsts } }.
# ВАЖНО: Java-обвязка com.aliyun.libheif копируется из ТОЙ ЖЕ ревизии репо:
# новый .so (с IccType/getRawIcc) несовместим с классами из AAR 1.0.1 —
# getInfo() падает с ClassNotFoundException и HEIC уходит на системный декодер.
set -e

PROJ="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
NDK="${ANDROID_NDK_HOME:-$(ls -d "$SDK"/ndk/* | tail -1)}"
CMAKE="$(ls "$SDK"/cmake/*/bin/cmake | tail -1)"
REPO="${HEIF_REPO:-/tmp/heif-decoder-lib}"
SRC="$REPO/android_jni/app/src/main/cpp"

[ -d "$SRC" ] || { echo "Нет исходников: $SRC (клонируйте aliyun/heif-decoder-lib)"; exit 1; }
echo "NDK:   $NDK"
echo "CMake: $CMAKE"

declare -A TRIPLE=( [arm64-v8a]=aarch64-linux-android [armeabi-v7a]=arm-linux-androideabi [x86]=i686-linux-android [x86_64]=x86_64-linux-android )

for ABI in arm64-v8a armeabi-v7a x86 x86_64; do
    echo "==> $ABI"
    "$CMAKE" -S "$SRC" -B "/tmp/heifjni/$ABI" \
        -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-24 \
        -DANDROID_STL=c++_shared \
        -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
        -DCMAKE_BUILD_TYPE=Release >/dev/null
    "$CMAKE" --build "/tmp/heifjni/$ABI" -j >/dev/null

    D="$PROJ/app/src/main/jniLibs/$ABI"; mkdir -p "$D"
    cp "/tmp/heifjni/$ABI/libheif_jni.so" "$D/libheif_jni.so"
    cp "$NDK/toolchains/llvm/prebuilt/darwin-x86_64/sysroot/usr/lib/${TRIPLE[$ABI]}/libc++_shared.so" "$D/libc++_shared.so"
done

JAVA_SRC="$REPO/android_jni/app/src/main/java/com/aliyun/libheif"
JAVA_DST="$PROJ/app/src/main/java/com/aliyun/libheif"
mkdir -p "$JAVA_DST"
cp "$JAVA_SRC/HeifInfo.kt" "$JAVA_SRC/HeifSize.kt" "$JAVA_SRC/HeifNative.kt" "$JAVA_DST/"

echo "Готово. Проверка: tools/install-and-check.sh (readelf LOAD 0x4000 для 64-битных)."
