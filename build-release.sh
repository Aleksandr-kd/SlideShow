#!/bin/bash
# Slideshow - сборка подписанного release APK (R8 + shrink)
set -e

# SEC-A12: путь к проекту вычисляем от самого скрипта, а не хардкодом
# домашнего каталога конкретного разработчика.
PROJ="$(cd "$(dirname "$0")" && pwd)"
APK="$PROJ/app/build/outputs/apk/release/app-release.apk"

# GraalVM JDK ломает jlink в AGP; используем обычный OpenJDK 17 (Homebrew).
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"

# SEC-01: секреты подписи не хранятся в репозитории. Они лежат во внешнем
# файле (~/.config/slideshow/signing.env, права 600) или приходят из CI secrets.
SIGNING_ENV="${SLIDESHOW_SIGNING_ENV:-$HOME/.config/slideshow/signing.env}"
if [ -f "$SIGNING_ENV" ]; then
    PERM=$(stat -f "%Lp" "$SIGNING_ENV" 2>/dev/null || stat -c "%a" "$SIGNING_ENV")
    if [ "$PERM" != "600" ]; then
        echo "ОШИБКА: $SIGNING_ENV имеет права $PERM, нужны 600 (содержит пароль keystore)."
        echo "Выполни: chmod 600 \"$SIGNING_ENV\""
        exit 1
    fi
    # shellcheck disable=SC1090
    set -a; . "$SIGNING_ENV"; set +a
fi

for VAR in SLIDESHOW_KEYSTORE_FILE SLIDESHOW_KEYSTORE_PASSWORD SLIDESHOW_KEY_ALIAS SLIDESHOW_KEY_PASSWORD; do
    if [ -z "${!VAR}" ]; then
        echo "ОШИБКА: не задана переменная $VAR."
        echo "Заполни $SIGNING_ENV или экспортируй переменные окружения."
        exit 1
    fi
done

cd "$PROJ"

echo "==> Очистка предыдущих сборок..."
./gradlew clean --no-daemon --console=plain

echo "==> Сборка release APK (R8 + shrink + подпись)..."
./gradlew :app:assembleRelease --no-daemon --console=plain

if [ ! -f "$APK" ]; then
    echo "ОШИБКА: APK не найден: $APK"
    echo "Проверь $SIGNING_ENV (SLIDESHOW_KEYSTORE_* переменные)."
    exit 1
fi

# SEC-A12: проверка подписи ОБЯЗАТЕЛЬНА. apksigner ищем в PATH, затем в
# Android SDK (build-tools). Отсутствие инструмента — ошибка, а не «пропуск»:
# иначе можно отгрузить неподписанный APK.
APKSIGNER="${APKSIGNER:-}"
if [ -z "$APKSIGNER" ] && command -v apksigner >/dev/null 2>&1; then
    APKSIGNER="$(command -v apksigner)"
fi
if [ -z "$APKSIGNER" ]; then
    SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    if [ -z "$SDK_DIR" ] && [ -f "$PROJ/local.properties" ]; then
        SDK_DIR="$(sed -n 's/^sdk\.dir=//p' "$PROJ/local.properties" | head -1)"
    fi
    if [ -n "$SDK_DIR" ]; then
        APKSIGNER="$(ls -1 "$SDK_DIR"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1)"
    fi
fi
if [ -z "$APKSIGNER" ] || [ ! -x "$APKSIGNER" ]; then
    echo "ОШИБКА: apksigner не найден (ни в PATH, ни в Android SDK build-tools)."
    echo "Установи Android SDK build-tools или задай APKSIGNER=/path/to/apksigner."
    exit 1
fi
"$APKSIGNER" verify --verbose "$APK" || { echo "ОШИБКА: APK не подписан."; exit 1; }

echo ""
echo "==> Release APK готов:"
ls -lh "$APK"

echo ""
echo "==> Установка на подключённое устройство..."
adb install -r "$APK"

echo "==> Запуск приложения..."
adb shell am start -n com.example.slideshow/.MainActivity

echo "==> Готово."
