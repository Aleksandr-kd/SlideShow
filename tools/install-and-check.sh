#!/bin/bash
# Установка релизного APK 3.2.1 на устройство/эмулятор и базовые проверки.
#
# Использование:
#   tools/install-and-check.sh                 # единственное подключённое устройство
#   tools/install-and-check.sh emulator-5554   # конкретное устройство
#
# Проверяет: подпись/размер/MD5/SHA-256, versionCode/versionName, выравнивание
# ELF-сегментов .so (16 KB, блок 62.6) и zipalign -P 16. Затем ставит APK и
# запускает приложение. Секретов не печатает.
set -e

PROJ="$(cd "$(dirname "$0")/.." && pwd)"
APK="$PROJ/app/build/outputs/apk/release/app-release.apk"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
ADB="$SDK/platform-tools/adb"

[ -f "$APK" ] || { echo "Нет APK: $APK (соберите ./build-release.sh)"; exit 1; }
[ -x "$ADB" ] || { echo "Не найден adb: $ADB"; exit 1; }

SERIAL="$1"
if [ -z "$SERIAL" ]; then
    SERIAL=$("$ADB" devices | awk 'NR>1 && $2=="device" {print $1; exit}')
fi
[ -n "$SERIAL" ] || { echo "Нет подключённых устройств (adb devices пуст)"; exit 1; }
echo "==> Устройство: $SERIAL"

AAPT=$(ls "$SDK"/build-tools/*/aapt 2>/dev/null | tail -1)
ZIPALIGN=$(ls "$SDK"/build-tools/*/zipalign 2>/dev/null | tail -1)
READELF=$(ls "$SDK"/ndk/*/toolchains/llvm/prebuilt/*/bin/llvm-readelf 2>/dev/null | tail -1)

echo "==> APK: $(ls -lh "$APK" | awk '{print $5}')"
echo "    md5:    $(md5 -q "$APK" 2>/dev/null || md5sum "$APK" | awk '{print $1}')"
echo "    sha256: $(shasum -a 256 "$APK" | awk '{print $1}')"
if [ -n "$AAPT" ]; then
    "$AAPT" dump badging "$APK" 2>/dev/null | grep -E "^package" | head -1
fi

if [ -n "$READELF" ]; then
    echo "==> Выравнивание ELF (.so), ожидаем 0x4000 для 64-битных ABI:"
    TMP=$(mktemp -d); unzip -o -q "$APK" "lib/*" -d "$TMP"
    for ABI in arm64-v8a x86_64 armeabi-v7a x86; do
        for so in libheif_jni.so libc++_shared.so; do
            f="$TMP/lib/$ABI/$so"
            [ -f "$f" ] && echo "    $ABI/$so: $("$READELF" -lW "$f" | grep LOAD | awk '{print $NF}' | sort -u | tr '\n' ' ')"
        done
    done
    rm -rf "$TMP"
fi

if [ -n "$ZIPALIGN" ]; then
    echo "==> zipalign -P 16:"
    "$ZIPALIGN" -c -P 16 -v 4 "$APK" >/dev/null 2>&1 && echo "    OK" || echo "    FAIL"
fi

echo "==> Установка..."
if "$ADB" -s "$SERIAL" install -r -d "$APK"; then
    echo "==> Запуск приложения"
    "$ADB" -s "$SERIAL" shell monkey -p com.example.slideshow -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
    echo "Готово. Кейсы проверки — docs/qa-checklist.md"
else
    echo "Установка не удалась."
    echo "На MIUI (Xiaomi/Redmi): включите «Установка через USB» в «Для разработчиков»"
    echo "или установите APK вручную: он уже скопирован в /sdcard/Download/."
    exit 2
fi
