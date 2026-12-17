#!/usr/bin/env bash
# Создание промокода для «Слайд-шоу на Всё».
#
# Меняйте только блок НАСТРОЙКИ ниже, затем запускайте:
#   ./tools/promo.sh
#
# --days     — сколько дней промокод можно активировать (срок жизни кода)
# --pro-days — сколько дней Pro получает пользователь при активации
set -euo pipefail

# ================= НАСТРОЙКИ =================
DAYS=90              # срок жизни промокода, дней
PRO_DAYS=365         # срок Pro при активации, дней
CODE=""              # пусто — сгенерировать код автоматически
MAX_ACTIVATIONS=20   # сколько раз можно активировать
# =============================================

PROJ="$(cd "$(dirname "$0")/.." && pwd)"
SERVER="$PROJ/server"
KEY="$HOME/.config/slideshow/yc-sa-key.json"

if [ ! -f "$KEY" ]; then
  echo "ОШИБКА: нет ключа сервисного аккаунта: $KEY"
  exit 1
fi

if ! command -v node >/dev/null 2>&1; then
  echo "ОШИБКА: node не найден в PATH"
  exit 1
fi

export YDB_ENDPOINT='grpcs://ydb.serverless.yandexcloud.net:2135'
export YDB_DATABASE='/ru-central1/b1gjpacq259gd47phvfp/etnt0qbak4egdrs1tfsg'
export YDB_SERVICE_ACCOUNT_KEY_FILE_CREDENTIALS="$KEY"

ARGS=(--max "$MAX_ACTIVATIONS" --days "$DAYS" --pro-days "$PRO_DAYS")
if [ -n "$CODE" ]; then
  ARGS+=(--code "$CODE")
fi

cd "$SERVER"
node scripts/create-promo.js "${ARGS[@]}"