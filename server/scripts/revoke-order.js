'use strict';

/**
 * Отзыв заказа (возврат средств) или снятие отзыва.
 * Пример:
 *   node scripts/revoke-order.js --oid ABCDEFGHJK
 *   node scripts/revoke-order.js --oid ABCDEFGHJK --unrevoke
 *
 * Требуются доступы к YDB в env (как у остальных скриптов). Секретов не печатает.
 * После отзыва заказ не восстанавливается через /entitlement, а приложение при
 * периодической проверке снимает локальный Pro (полноценный отзыв, 57.8).
 */
const repo = require('../src/repo');
const { closeDriver } = require('../src/ydb');

function arg(name, fallback = '') {
  const idx = process.argv.indexOf(`--${name}`);
  return idx >= 0 && process.argv[idx + 1] !== undefined ? process.argv[idx + 1] : fallback;
}

async function main() {
  const oid = arg('oid', '').trim().toUpperCase();
  if (!/^[A-HJ-NP-Z2-9]{10}$/.test(oid)) throw new Error('oid must match ^[A-HJ-NP-Z2-9]{10}$');
  const unrevoke = process.argv.includes('--unrevoke');
  const order = await repo.setRevoked(oid, !unrevoke);
  if (!order) throw new Error('order not found');
  console.log(JSON.stringify({
    oid: order.oid,
    dev: order.dev,
    status: order.status,
    revoked: order.revoked,
    expires_at: order.expiresAt || 0,
  }));
}

main()
  .catch((err) => {
    console.error('revoke-order failed:', err && err.message ? err.message : err);
    process.exitCode = 1;
  })
  .finally(() => closeDriver());
