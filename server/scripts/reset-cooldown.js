'use strict';

/**
 * Точечно снять кулдаун перевыдачи для заказа (обращение в поддержку).
 * Пример:
 *   node scripts/reset-cooldown.js --oid ABCDEFGHJK
 *
 * Сдвигает время активаций заказа назад так, чтобы кулдаун (24 ч) истёк;
 * слоты и привязки устройств не меняются. Требуются доступы к YDB в env.
 */
const { config } = require('../src/config');
const repo = require('../src/repo');
const { closeDriver } = require('../src/ydb');

function arg(name, fallback = '') {
  const idx = process.argv.indexOf(`--${name}`);
  return idx >= 0 && process.argv[idx + 1] !== undefined ? process.argv[idx + 1] : fallback;
}

async function main() {
  const oid = arg('oid', '').trim().toUpperCase();
  if (!/^[A-HJ-NP-Z2-9]{10}$/.test(oid)) throw new Error('oid must match ^[A-HJ-NP-Z2-9]{10}$');
  const result = await repo.resetReissueCooldown(oid, Date.now(), config.reissueCooldownMs);
  if (!result.ok) throw new Error(result.reason || 'failed');
  console.log(JSON.stringify({
    oid,
    already_expired: !!result.already,
    shifted_ms: result.shiftedMs || 0,
  }));
}

main()
  .catch((err) => {
    console.error('reset-cooldown failed:', err && err.message ? err.message : err);
    process.exitCode = 1;
  })
  .finally(() => closeDriver());
