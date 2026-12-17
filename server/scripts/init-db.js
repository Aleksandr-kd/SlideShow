'use strict';

/**
 * Создаёт таблицы YDB для сервиса (идемпотентно: CREATE TABLE IF NOT EXISTS).
 * Запуск локально:
 *   YDB_ENDPOINT=... YDB_DATABASE=... YDB_SERVICE_ACCOUNT_KEY_FILE_CREDENTIALS=... node scripts/init-db.js
 */
const { execute, closeDriver } = require('../src/ydb');

const DDL = [
  // 57.6: заказы; oid — первичный ключ, отдельные индексные таблицы по dev/email
  `CREATE TABLE IF NOT EXISTS orders (
    oid Utf8 NOT NULL,
    dev Utf8 NOT NULL,
    plan Utf8 NOT NULL,
    amount Int64 NOT NULL,
    status Utf8 NOT NULL,
    payment_id Utf8,
    pay_url Utf8,
    created_at Int64 NOT NULL,
    issued_at Int64,
    expires_at Int64,
    revoked Bool NOT NULL,
    email Utf8,
    PRIMARY KEY (oid)
  )`,
  `CREATE TABLE IF NOT EXISTS orders_by_dev (
    dev Utf8 NOT NULL,
    created_at Int64 NOT NULL,
    oid Utf8 NOT NULL,
    status Utf8 NOT NULL,
    plan Utf8 NOT NULL,
    amount Int64 NOT NULL,
    expires_at Int64 NOT NULL,
    PRIMARY KEY (dev, created_at, oid)
  )`,
  `CREATE TABLE IF NOT EXISTS orders_by_email (
    email Utf8 NOT NULL,
    created_at Int64 NOT NULL,
    oid Utf8 NOT NULL,
    PRIMARY KEY (email, created_at, oid)
  )`,
  // Слоты активаций: не более 3 устройств на заказ, at — для кулдауна 24 ч
  `CREATE TABLE IF NOT EXISTS activations (
    oid Utf8 NOT NULL,
    dev Utf8 NOT NULL,
    at Int64 NOT NULL,
    slot Uint32 NOT NULL,
    PRIMARY KEY (oid, dev)
  )`,
  // Триалы: started_at фиксируется один раз по dev
  `CREATE TABLE IF NOT EXISTS trials (
    dev Utf8 NOT NULL,
    started_at Int64 NOT NULL,
    PRIMARY KEY (dev)
  )`,
  // Промокоды и факты их активации (лимит по max_activations)
  `CREATE TABLE IF NOT EXISTS promos (
    code Utf8 NOT NULL,
    max_activations Uint32 NOT NULL,
    activations_count Uint32 NOT NULL,
    pro_days Uint32,
    created_at Int64 NOT NULL,
    expires_at Int64,
    PRIMARY KEY (code)
  )`,
  `CREATE TABLE IF NOT EXISTS promo_activations (
    code Utf8 NOT NULL,
    dev Utf8 NOT NULL,
    at Int64 NOT NULL,
    oid Utf8 NOT NULL,
    PRIMARY KEY (code, dev)
  )`,
  // Rate limit: фиксированное окно, ключ = endpoint:subject
  `CREATE TABLE IF NOT EXISTS rate_limits (
    key Utf8 NOT NULL,
    window_start Int64 NOT NULL,
    count Uint32 NOT NULL,
    PRIMARY KEY (key)
  )`,
];

// Миграции для уже созданных таблиц: годовая модель Pro добавила expires_at.
// Ошибка «колонка уже есть» на повторном запуске — штатная, пропускаем.
const MIGRATIONS = [
  'ALTER TABLE orders ADD COLUMN expires_at Int64;',
  'ALTER TABLE orders_by_dev ADD COLUMN expires_at Int64;',
  'ALTER TABLE promos ADD COLUMN pro_days Uint32;',
];

async function main() {
  for (const ddl of DDL) {
    const name = (ddl.match(/CREATE TABLE IF NOT EXISTS (\w+)/) || [])[1];
    await execute(ddl);
    console.log(`ok: ${name}`);
  }
  for (const migration of MIGRATIONS) {
    try {
      await execute(migration);
      console.log('ok: migration');
    } catch (err) {
      console.log('skip: migration (already applied)');
    }
  }
}

main()
  .catch((err) => {
    console.error('init-db failed:', err && err.message ? err.message : err);
    process.exitCode = 1;
  })
  .finally(() => closeDriver());
