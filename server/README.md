# slideshow-api — сервер монетизации «Слайд-шоу на Всё»

Yandex Cloud Functions (Node.js 22) + YDB Serverless. Эндпоинты: `/ping`, `/time`,
`/trial/start`, `/order`, `/status`, `/license/reissue`, `/promo`, `/health`.
Оплата — ЮKassa (или `PAYMENT_PROVIDER=mock` до готовности тестового магазина).

## Переменные окружения функции

Секреты задаются только в окружении функции (не в репозитории и не в логах):

| Переменная | Назначение |
|---|---|
| `YDB_ENDPOINT` | `grpcs://ydb.serverless.yandexcloud.net:2135` |
| `YDB_DATABASE` | `/ru-central1/<cloud>/<db-id>` |
| `YDB_METADATA_CREDENTIALS` | `1` (авторизация сервисного аккаунта функции в YDB) |
| `LICENSE_PRIVATE_KEY_BASE64` | приватный ECDSA P-256 ключ подписи лицензий (PEM в base64) |
| `LICENSE_KID` | идентификатор ключа, по умолчанию `k1` |
| `YOOKASSA_SHOP_ID`, `YOOKASSA_SECRET_KEY` | доступы магазина ЮKassa |
| `PAYMENT_PROVIDER` | `yookassa` или `mock` (по умолчанию: yookassa при наличии ключей, иначе mock) |
| `PUBLIC_API_URL` | внешний URL API Gateway (для `return_url` и mock-оплаты) |
| `PAYMENT_RETURN_URL` | URL возврата после оплаты (по умолчанию `PUBLIC_API_URL/pay/return`) |
| `PRICE_KOP` | цена в копейках, по умолчанию `49900` (499 ₽) |
| `RATE_LIMIT_DISABLED` | `1` только для локальных тестов |

## Локальные скрипты

```bash
export YDB_ENDPOINT='grpcs://ydb.serverless.yandexcloud.net:2135'
export YDB_DATABASE='/ru-central1/b1gjpacq259gd47phvfp/etnt0qbak4egdrs1tfsg'
export YDB_SERVICE_ACCOUNT_KEY_FILE_CREDENTIALS="$HOME/.config/slideshow/yc-sa-key.json"

node scripts/init-db.js          # создать таблицы (идемпотентно)
node scripts/export-orders.js --out ~/orders.csv   # выгрузка для чеков НПД
```

## Безопасность и эксплуатация (57.7)

- Rate limit: фиксированное окно (по умолчанию 1 ч) в таблице `rate_limits`; ключи
  `ip:<endpoint>:<sha256(ip)>` и `dev:<endpoint>:<dev>` — сырые IP в БД не пишутся.
  `/license/reissue`, `/promo`, `/order`, `/trial/start` ограничены по `dev` и IP;
  `/status` — по IP (1200/ч, достаточно для опроса каждые 2 с).
- При превышении возвращается `429 {"ok":false,"error":"rate_limited"}`.
- `GET /health` проверяет YDB, ключ подписи и настройки платежей; `503` при сбое.
  Используется для мониторинга/алерта в Yandex Cloud Monitoring.
- В логах только `kind`/`code`/`provider`/`http` — без тел запросов, `dev`, `oid`,
  email и секретов.
- `OPTIONS`/неизвестные пути — `404/405`; тело запроса ограничено 16 КБ.
