# slideshow-api — сервер монетизации «Слайд-шоу на Всё»

Yandex Cloud Functions (Node.js 22) + YDB Serverless. Эндпоинты: `/ping`, `/time`,
`/trial/start`, `/order`, `/status`, `/license/reissue`, `/promo`, `/entitlement`, `/health`.
Оплата — ЮKassa (или `PAYMENT_PROVIDER=mock` до готовности тестового магазина).
Pro — на 12 месяцев с ручным продлением: повторная оплата добавляет период
к текущей дате окончания (две оплаты подряд = два года), автоплатежей нет.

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
| `PRO_PERIOD_DAYS` | срок Pro в днях, по умолчанию `365`; продление от даты окончания |
| `RATE_LIMIT_DISABLED` | `1` только для локальных тестов |

## Созданная инфраструктура (Yandex Cloud)

- Каталог: `b1g7pkkqm17bfav9l39v`, cloud `b1gjpacq259gd47phvfp`, зона `ru-central1-a`.
- Сервисный аккаунт функции: `ajekdj0jrst2md9cgjrg` (`slideshow-api-sa`), роли
  `ydb.editor` на БД и `serverless.functions.invoker` на функцию.
- YDB Serverless: `slideshow-orders` (`etnt0qbak4egdrs1tfsg`),
  endpoint `grpcs://ydb.serverless.yandexcloud.net:2135`,
  database `/ru-central1/b1gjpacq259gd47phvfp/etnt0qbak4egdrs1tfsg`.
- Cloud Function: `slideshow-api` (`d4etq1okgcqgg4oejcut`), runtime `nodejs22`,
  256 МБ, таймаут 10 с.
- API Gateway: `slideshow-api-gw` (`d5dd8drp73goaok22o6t`), спецификация —
  `server/api-gateway.yaml`.
  **Базовый URL API:** `https://d5dd8drp73goaok22o6t.k1mxzkh0.apigw.yandexcloud.net`
- Бакет для пакетов функции: `slideshow-api-pkg-b1g7pkkqm17bfav9l39v`
  (объект `server-v2.zip`).
- Локальный ключ сервисного аккаунта для скриптов (вне репозитория):
  `~/.config/slideshow/yc-sa-key.json` (права 600).

## Деплой новой версии функции

```bash
cd server
zip -qr /tmp/slideshow-api.zip . -x 'node_modules/.cache/*' '*.log'
~/yandex-cloud/bin/yc storage s3 cp /tmp/slideshow-api.zip \
  s3://slideshow-api-pkg-b1g7pkkqm17bfav9l39v/server-v3.zip

PRIV_B64="$(base64 < "$HOME/.config/slideshow/license/license_priv.pem" | tr -d '\n')"
~/yandex-cloud/bin/yc serverless function version create \
  --function-name slideshow-api --runtime nodejs22 --entrypoint index.handler \
  --memory 256MB --execution-timeout 10s \
  --package-bucket-name slideshow-api-pkg-b1g7pkkqm17bfav9l39v \
  --package-object-name server-v3.zip \
  --service-account-id ajekdj0jrst2md9cgjrg \
  --environment YDB_ENDPOINT=grpcs://ydb.serverless.yandexcloud.net:2135 \
  --environment YDB_DATABASE=/ru-central1/b1gjpacq259gd47phvfp/etnt0qbak4egdrs1tfsg \
  --environment YDB_METADATA_CREDENTIALS=1 \
  --environment LICENSE_PRIVATE_KEY_BASE64="$PRIV_B64" --environment LICENSE_KID=k1 \
  --environment PAYMENT_PROVIDER=mock \
  --environment PUBLIC_API_URL=https://d5dd8drp73goaok22o6t.k1mxzkh0.apigw.yandexcloud.net \
  --environment APP_PACKAGE=com.example.slideshow > /tmp/deploy.log
```

> `yc serverless function version create` печатает `environment` в stdout. Не выводите
> его в чат/логи: перенаправляйте вывод в файл и фильтруйте (секреты уже внутри версии).

Для боевого ЮKassa: заменить `PAYMENT_PROVIDER` на `yookassa`, добавить
`YOOKASSA_SHOP_ID` и `YOOKASSA_SECRET_KEY` в окружение версии функции.
Обновить спецификацию API Gateway: `yc serverless api-gateway update slideshow-api-gw --spec server/api-gateway.yaml`.

## Локальные скрипты

```bash
export YDB_ENDPOINT='grpcs://ydb.serverless.yandexcloud.net:2135'
export YDB_DATABASE='/ru-central1/b1gjpacq259gd47phvfp/etnt0qbak4egdrs1tfsg'
export YDB_SERVICE_ACCOUNT_KEY_FILE_CREDENTIALS="$HOME/.config/slideshow/yc-sa-key.json"

node scripts/init-db.js          # создать таблицы (идемпотентно)
node scripts/export-orders.js --out ~/orders.csv   # выгрузка для чеков НПД
node scripts/create-promo.js --code RUSTORE2026 --max 20 --days 90 --pro-days 365
# --days — срок жизни кода, --pro-days — срок Pro при активации
node scripts/revoke-order.js --oid ABCDEFGHJK      # отзыв заказа (возврат средств)
node scripts/revoke-order.js --oid ABCDEFGHJK --unrevoke  # снять отзыв
node scripts/reset-cooldown.js --oid ABCDEFGHJK    # точечно снять кулдаун перевыдачи (поддержка)
API_URL=https://d5dd8drp73goaok22o6t.k1mxzkh0.apigw.yandexcloud.net \
  SMOKE_PROMO_CODE=... node scripts/smoke-test.js

# Обёртка для промокодов: открой tools/promo.sh, поменяй DAYS/PRO_DAYS и запусти
./tools/promo.sh
```

Проверено на задеплоенном API (2026-12-16, `PAYMENT_PROVIDER=mock`): 23/23 проверок
smoke-теста (trial, order/reuse, status pending→succeeded, подпись P-256, reissue,
кулдаун, отмена, promo/идемпотентность/лимит, валидация). После прогона тестовые
записи из YDB удалены, таблицы пересозданы пустыми.

## Безопасность и эксплуатация (57.7)

- Rate limit: фиксированное окно (по умолчанию 1 ч) в таблице `rate_limits`; ключи
  `ip:<endpoint>:<sha256(ip)>` и `dev:<endpoint>:<dev>` — сырые IP в БД не пишутся.
  `/license/reissue`, `/promo`, `/order`, `/trial/start` ограничены по `dev` и IP;
  `/status` — по IP (1200/ч, достаточно для опроса каждые 2 с).
- При превышении возвращается `429 {"ok":false,"error":"rate_limited"}`.
- `GET /health` проверяет YDB, ключ подписи и настройки платежей; `503` при сбое.
  Используется для мониторинга/алерта в Yandex Cloud Monitoring.
- Алерты в Monium (проект `folder__b1g7pkkqm17bfav9l39v`, каталог
  `b1g7pkkqm17bfav9l39v`):
  - «slideshow-api: ошибки функции» — метрика `functions_errors`
    (`service="__serverless-functions__"`, `resource_id="slideshow-api"`),
    порог `> 0` (Warning 0 / Alarm 0.5);
  - «slideshow-api: 5xx API Gateway» — метрика
    `api_gateway.errors_count_per_second` (`service="__serverless-apigateway__"`,
    `gateway="slideshow-api-gw"`, `code=~"5.*"`), порог `> 0`;
  - уведомления — Telegram (`@aleks_krd_it`) и email; статусы срабатывания
    `Alarm`/`Warning`, политика отсутствия данных — `Ok` (без шума на `No data`).
- В логах только `kind`/`code`/`provider`/`http` и `oidHash` — первые 12 hex
  SHA-256 от номера заказа. По `oidHash` можно сопоставить запись с заказом, но
  восстановить сам `oid` нельзя. Без тел запросов, `dev`, `oid`, email и секретов.
  События: `order.created`, `order.paid`, `order.canceled`, `license.reissued`,
  `promo.activated`; ошибки (`order.payment_create`, `status.payment_get`,
  `status.payment_mismatch`, `status.activation_failed`) — тоже с `oidHash`.
- `OPTIONS`/неизвестные пути — `404/405`; тело запроса ограничено 16 КБ.

## Возврат средств и отзыв лицензии (57.8)

- Возврат делается вручную: платёж находится в ЛК ЮKassa по `oid` (metadata), затем
  заказ помечается отозванным:
  ```bash
  node scripts/revoke-order.js --oid <OID>            # отозвать
  node scripts/revoke-order.js --oid <OID> --unrevoke # снять отзыв
  ```
- `GET /entitlement?dev=` возвращает `revoked: true`, если на это устройство есть
  активация отозванного заказа и нет другого действующего Pro. Приложение раз в
  сутки проверяет `/entitlement` и при `revoked: true` удаляет локальную лицензию —
  Pro отключается без переустановки. При недоступности сети лицензия не удаляется.
- Отозванный заказ не восстанавливается через `/entitlement` и не выдаётся в
  «Мои покупки»; `/license/reissue` по нему возвращает `order_revoked`.
- Кулдаун перевыдачи (24 ч) можно снять точечно для обращения в поддержку:
  ```bash
  node scripts/reset-cooldown.js --oid <OID>
  ```
  Скрипт сдвигает время активаций заказа назад, чтобы кулдаун истёк; слоты и
  привязки устройств не меняются. Лимит 3 активаций это не обходит.
