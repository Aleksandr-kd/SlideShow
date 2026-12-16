#!/usr/bin/env bash
# Подпись payload лицензии приватным ключом ECDSA P-256.
#
# Использование:
#   tools/license/sign.sh payload.json [путь_к_приватному_ключу]
#
# payload.json — компактный JSON вида:
#   {"v":1,"kid":"k1","pkg":"com.example.slideshow","dev":"XXXXXXXXXX",
#    "plan":"pro","feat":["autostart","unlimited_photos","music"],
#    "oid":"A1B2C3D4E5","iat":1765900000000}
#
# Вывод: токен `base64url(payload) + "." + base64url(signature)` (в одну строку).
# Подписываются ровно те байты файла payload.json, которые лежат на диске.
set -euo pipefail

PAYLOAD="${1:-}"
PRIV="${2:-$HOME/.config/slideshow/license/license_priv.pem}"

if [ -z "$PAYLOAD" ] || [ ! -f "$PAYLOAD" ]; then
    echo "ОШИБКА: не найден файл payload: ${PAYLOAD:-<не указан>}" >&2
    exit 1
fi
if [ ! -f "$PRIV" ]; then
    echo "ОШИБКА: не найден приватный ключ: $PRIV" >&2
    echo "Сгенерируй пару: tools/license/gen-keys.sh" >&2
    exit 1
fi

b64url() {
    openssl base64 -A | tr '+/' '-_' | tr -d '='
}

PAYLOAD_B64="$(b64url < "$PAYLOAD")"
SIGN_B64="$(openssl dgst -sha256 -sign "$PRIV" "$PAYLOAD" | b64url)"

printf '%s.%s\n' "$PAYLOAD_B64" "$SIGN_B64"
