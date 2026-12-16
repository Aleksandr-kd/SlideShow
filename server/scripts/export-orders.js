'use strict';

/**
 * Экспорт заказов в CSV для чеков НПД («Мой налог»).
 * Запуск:
 *   YDB_ENDPOINT=... YDB_DATABASE=... YDB_SERVICE_ACCOUNT_KEY_FILE_CREDENTIALS=... \
 *     node scripts/export-orders.js [--out orders.csv]
 * Поля: oid, created_at, issued_at, amount_rub, status, plan, activations, dev, email, revoked.
 * В stdout/файл не попадают секреты; dev — обезличенный идентификатор устройства.
 */
const fs = require('fs');
const { execute, closeDriver } = require('../src/ydb');

function csvCell(value) {
  const s = value === null || value === undefined ? '' : String(value);
  if (/[",\r\n]/.test(s)) return `"${s.replace(/"/g, '""')}"`;
  return s;
}

function iso(ms) {
  const n = Number(ms || 0);
  return n > 0 ? new Date(n).toISOString() : '';
}

function rub(kop) {
  const n = Number(kop || 0);
  return (n / 100).toFixed(2);
}

async function main() {
  const outIndex = process.argv.indexOf('--out');
  const outFile = outIndex >= 0 ? process.argv[outIndex + 1] : '';

  const orders = await execute(
    `SELECT oid, dev, plan, amount, status, created_at, issued_at, revoked, email
     FROM orders;`
  );
  const activations = await execute('SELECT oid, dev, at FROM activations;');
  const activationCount = new Map();
  for (const row of activations) {
    const oid = String(row.oid || '');
    activationCount.set(oid, (activationCount.get(oid) || 0) + 1);
  }
  orders.sort((a, b) => Number(a.created_at || 0) - Number(b.created_at || 0));

  const lines = ['oid,created_at,issued_at,amount_rub,status,plan,activations,dev,email,revoked'];
  for (const o of orders) {
    const oid = String(o.oid || '');
    lines.push(
      [
        oid,
        iso(o.created_at),
        iso(o.issued_at),
        rub(o.amount),
        String(o.status || ''),
        String(o.plan || ''),
        activationCount.get(oid) || 0,
        String(o.dev || ''),
        String(o.email || ''),
        o.revoked === true || o.revoked === 'true' ? 'yes' : 'no',
      ]
        .map(csvCell)
        .join(',')
    );
  }
  const csv = `${lines.join('\n')}\n`;
  if (outFile) {
    fs.writeFileSync(outFile, csv, { encoding: 'utf8', mode: 0o600 });
    console.log(`exported ${orders.length} orders -> ${outFile}`);
  } else {
    process.stdout.write(csv);
  }
}

main()
  .catch((err) => {
    console.error('export-orders failed:', err && err.message ? err.message : err);
    process.exitCode = 1;
  })
  .finally(() => closeDriver());
