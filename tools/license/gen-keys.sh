#!/usr/bin/env bash
# Генерация ключевой пары ECDSA P-256 для подписи лицензий.
#
# Приватный ключ НИКОГДА не попадает в репозиторий: он создаётся в
# ~/.config/slideshow/license (или в каталоге из $1). Публичный ключ
# копируется в APK: app/src/main/res/raw/license_pub.pem.
#
# Использование: tools/license/gen-keys.sh [каталог_для_ключей]
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
KEY_DIR="${1:-$HOME/.config/slideshow/license}"
PRIV="$KEY_DIR/license_priv.pem"
PUB="$KEY_DIR/license_pub.pem"
ANDROID_PUB="$REPO_ROOT/app/src/main/res/raw/license_pub.pem"

if [ -f "$PRIV" ]; then
    echo "ОШИБКА: приватный ключ уже существует: $PRIV" >&2
    echo "Не перезаписываем: потеря ключа = невозможность выдать/восстановить лицензии." >&2
    exit 1
fi

mkdir -p "$KEY_DIR"
chmod 700 "$KEY_DIR"

openssl ecparam -name prime256v1 -genkey -noout -out "$PRIV"
chmod 600 "$PRIV"
openssl ec -in "$PRIV" -pubout -out "$PUB" 2>/dev/null
chmod 644 "$PUB"

mkdir -p "$(dirname "$ANDROID_PUB")"
cp "$PUB" "$ANDROID_PUB"

echo "Приватный ключ (секрет, бэкапить!): $PRIV"
echo "Публичный ключ:                    $PUB"
echo "Публичный ключ для APK:            $ANDROID_PUB"
if [ -n "$(git -C "$REPO_ROOT" status --porcelain -- "$ANDROID_PUB" 2>/dev/null)" ]; then
    echo "Файл публичного ключа изменён — закоммить его в репозиторий."
fi
