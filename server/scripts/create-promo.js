'use strict';

/**
 * Создание промокода (для модерации RuStore/обзоров).
 * Пример:
 *   node scripts/create-promo.js --code RUSTORE2026 --max 20 --days 90 --pro-days 365
 *   node scripts/create-promo.js --max 10 --days 30 --pro-days 30
 *
 * --days     — сколько дней промокод можно активировать (срок жизни кода)
 * --pro-days — на сколько дней выдаётся Pro при активации (1..3650)
 * Промокод и лимиты — не секреты; приватный ключ и доступы к БД остаются в env.
 */
const crypto = require('crypto');
const repo = require('../src/repo');
const { closeDriver } = require('../src/ydb');

const CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';

function arg(name, fallback = '') {
  const idx = process.argv.indexOf(`--${name}`);
  return idx >= 0 && process.argv[idx + 1] !== undefined ? process.argv[idx + 1] : fallback;
}

function generateCode(length = 8) {
  const bytes = crypto.randomBytes(length);
  let out = '';
  for (let i = 0; i < length; i += 1) out += CODE_ALPHABET[bytes[i] % CODE_ALPHABET.length];
  return out;
}

async function main() {
  let code = arg('code', '').trim().toUpperCase();
  if (!code) code = generateCode(8);
  if (!/^[A-Z0-9-]{4,32}$/.test(code)) throw new Error('code must match ^[A-Z0-9-]{4,32}$');
  const maxActivations = Number.parseInt(arg('max', '20'), 10);
  if (!Number.isInteger(maxActivations) || maxActivations < 1 || maxActivations > 100000) {
    throw new Error('max must be 1..100000');
  }
  const days = Number.parseInt(arg('days', '90'), 10);
  if (!Number.isInteger(days) || days < 1 || days > 3650) throw new Error('days must be 1..3650');
  const proDays = Number.parseInt(arg('pro-days', '365'), 10);
  if (!Number.isInteger(proDays) || proDays < 1 || proDays > 3650) {
    throw new Error('pro-days must be 1..3650');
  }
  const now = Date.now();
  const expiresAt = now + days * 24 * 60 * 60 * 1000;
  await repo.createPromo({ code, maxActivations, createdAt: now, expiresAt, proDays });
  console.log(JSON.stringify({
    code,
    max_activations: maxActivations,
    pro_days: proDays,
    expires_at: new Date(expiresAt).toISOString(),
  }));
}

main()
  .catch((err) => {
    console.error('create-promo failed:', err && err.message ? err.message : err);
    process.exitCode = 1;
  })
  .finally(() => closeDriver());
