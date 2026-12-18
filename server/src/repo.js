'use strict';

const { execute, withTransaction, typed, ydb } = require('./ydb');
const { TypedValues } = ydb;
const { config } = require('./config');

// ---------- helpers ----------

function normalizeOrder(row) {
  if (!row) return null;
  return {
    oid: String(row.oid || ''),
    dev: String(row.dev || ''),
    plan: String(row.plan || config.planPro),
    amount: Number(row.amount || 0),
    status: String(row.status || ''),
    paymentId: String(row.payment_id || ''),
    payUrl: String(row.pay_url || ''),
    createdAt: Number(row.created_at || 0),
    issuedAt: row.issued_at === null || row.issued_at === undefined ? 0 : Number(row.issued_at),
    // 0 — бессрочная лицензия (старые выдачи до годовой модели).
    expiresAt: row.expires_at === null || row.expires_at === undefined ? 0 : Number(row.expires_at),
    revoked: row.revoked === true || row.revoked === 'true',
    email: String(row.email || ''),
  };
}

function normalizeActivation(row) {
  return {
    oid: String(row.oid || ''),
    dev: String(row.dev || ''),
    at: Number(row.at || 0),
    slot: Number(row.slot || 0),
  };
}

const ORDER_COLUMNS = 'oid, dev, plan, amount, status, payment_id, pay_url, created_at, issued_at, expires_at, revoked, email';

function orderParams(order) {
  return {
    oid: order.oid,
    dev: order.dev,
    plan: order.plan || config.planPro,
    amount: order.amount,
    status: order.status,
    payment_id: order.paymentId || '',
    pay_url: order.payUrl || '',
    created_at: order.createdAt,
    issued_at: order.issuedAt || 0,
    expires_at: order.expiresAt || 0,
    revoked: !!order.revoked,
    email: order.email || '',
  };
}

const UPSERT_ORDER = `
UPSERT INTO orders (${ORDER_COLUMNS})
VALUES ($oid, $dev, $plan, $amount, $status, $payment_id, $pay_url, $created_at, $issued_at, $expires_at, $revoked, $email);
`;

const UPSERT_ORDER_BY_DEV = `
UPSERT INTO orders_by_dev (dev, created_at, oid, status, plan, amount, expires_at)
VALUES ($dev, $created_at, $oid, $status, $plan, $amount, $expires_at);
`;

const UPSERT_ORDER_BY_EMAIL = `
UPSERT INTO orders_by_email (email, created_at, oid)
VALUES ($email, $created_at, $oid);
`;

function hasEmail(email) {
  return typeof email === 'string' && email.length > 0;
}

async function upsertOrderWithIndexes(exec, order) {
  const params = orderParams(order);
  await exec(UPSERT_ORDER, params);
  await exec(UPSERT_ORDER_BY_DEV, params);
  if (hasEmail(order.email)) await exec(UPSERT_ORDER_BY_EMAIL, params);
}

// ---------- health ----------

async function pingDb() {
  const rows = await execute('SELECT 1 AS ok;');
  return rows.length === 1 && Number(rows[0].ok) === 1;
}

// ---------- orders ----------

async function getOrder(oid) {
  const rows = await execute(`SELECT ${ORDER_COLUMNS} FROM orders WHERE oid = $oid;`, { oid });
  return rows.length ? normalizeOrder(rows[0]) : null;
}

async function insertOrder(order) {
  return withTransaction(async (exec) => {
    await upsertOrderWithIndexes(exec, order);
    return order;
  });
}

/** Обновляет статус/поля заказа и синхронно индекс по dev. */
async function updateOrder(order) {
  return withTransaction(async (exec) => {
    await upsertOrderWithIndexes(exec, order);
    return order;
  });
}

/**
 * Пометить заказ отозванным (возврат средств) или снять отзыв.
 * Возвращает обновлённый заказ или null, если заказ не найден.
 */
async function setRevoked(oid, revoked) {
  const order = await getOrder(oid);
  if (!order) return null;
  order.revoked = !!revoked;
  await updateOrder(order);
  return order;
}

/**
 * Индексирует заказ по устройству, на котором он активирован (reissue).
 * Нужно, чтобы `/entitlement` и «Мои покупки» видели заказ на новом устройстве,
 * а не только на том, с которого он был создан.
 */
async function indexOrderForDev(order, dev) {
  const params = { ...orderParams(order), dev };
  await execute(UPSERT_ORDER_BY_DEV, params, { transaction: true });
}

/** Последние заказы устройства (для идемпотентности /order и списка покупок). */
async function findRecentOrdersByDev(dev, limit = 10) {
  const rows = await execute(
    `SELECT oid, status, plan, amount, created_at, expires_at FROM orders_by_dev
     WHERE dev = $dev ORDER BY created_at DESC LIMIT ${Number(limit) | 0};`,
    { dev }
  );
  return rows.map((r) => ({
    oid: String(r.oid || ''),
    status: String(r.status || ''),
    plan: String(r.plan || ''),
    amount: Number(r.amount || 0),
    createdAt: Number(r.created_at || 0),
    expiresAt: r.expires_at === null || r.expires_at === undefined ? 0 : Number(r.expires_at),
  }));
}

/**
 * Максимальный срок Pro на устройстве среди уже оплаченных заказов.
 * Нужен для продления от даты окончания: второй платёж добавляет год к
 * текущему сроку, а не начинает новый период с даты оплаты.
 */
async function maxExpiresAtForDev(dev) {
  const rows = await execute(
    `SELECT MAX(expires_at) AS max_exp FROM orders_by_dev
     WHERE dev = $dev AND status = 'succeeded';`,
    { dev }
  );
  return rows.length ? Number(rows[0].max_exp || 0) : 0;
}

async function findLatestOrderByEmail(email) {
  if (!hasEmail(email)) return null;
  const rows = await execute(
    'SELECT oid FROM orders_by_email WHERE email = $email ORDER BY created_at DESC LIMIT 20;',
    { email }
  );
  for (const row of rows) {
    const order = await getOrder(String(row.oid));
    if (order && order.status === 'succeeded' && !order.revoked) return order;
  }
  return null;
}

// ---------- activations ----------

async function getActivations(oid) {
  const rows = await execute(
    'SELECT oid, dev, at, slot FROM activations WHERE oid = $oid;',
    { oid }
  );
  return rows.map(normalizeActivation).sort((a, b) => a.at - b.at || a.slot - b.slot);
}

async function getActivation(oid, dev) {
  const rows = await execute(
    'SELECT oid, dev, at, slot FROM activations WHERE oid = $oid AND dev = $dev;',
    { oid, dev }
  );
  return rows.length ? normalizeActivation(rows[0]) : null;
}

/**
 * Атомарно занимает слот активации при выдаче лицензии.
 * limit — максимум устройств (3), cooldownMs — интервал между новыми устройствами.
 * Возвращает {ok, reason, activation, existing}.
 */
async function allocateActivation(oid, dev, now, { limit, cooldownMs }) {
  return withTransaction(async (exec) => {
    const rows = await exec(
      'SELECT oid, dev, at, slot FROM activations WHERE oid = $oid;',
      { oid }
    );
    const activations = rows.map(normalizeActivation).sort((a, b) => a.at - b.at || a.slot - b.slot);
    const existing = activations.find((a) => a.dev === dev);
    if (existing) {
      return { ok: true, existing: true, activation: existing };
    }
    if (activations.length >= limit) {
      return { ok: false, reason: 'limit_reached' };
    }
    const lastAt = activations.reduce((max, a) => Math.max(max, a.at), 0);
    if (lastAt > 0 && now - lastAt < cooldownMs) {
      return { ok: false, reason: 'cooldown', retryAfterMs: cooldownMs - (now - lastAt) };
    }
    const slot = activations.length + 1;
    await exec(
      `UPSERT INTO activations (oid, dev, at, slot)
       VALUES ($oid, $dev, $at, $slot);`,
      { oid, dev, at: now, slot: typed(TypedValues.uint32(slot)) }
    );
    return { ok: true, existing: false, activation: { oid, dev, at: now, slot } };
  });
}

/**
 * Точечно снять кулдаун перевыдачи для заказа (обращение в поддержку):
 * сдвигает время активаций назад так, чтобы последняя была раньше
 * `now - cooldownMs`. Слоты и привязки устройств не меняются.
 */
async function resetReissueCooldown(oid, now, cooldownMs) {
  const activations = await getActivations(oid);
  if (!activations.length) return { ok: false, reason: 'no_activations' };
  const lastAt = activations.reduce((max, a) => Math.max(max, a.at), 0);
  if (lastAt === 0 || now - lastAt >= cooldownMs) {
    return { ok: true, already: true, shiftedMs: 0 };
  }
  const shift = (now - cooldownMs) - lastAt; // отрицательный
  await withTransaction(async (exec) => {
    for (const a of activations) {
      await exec(
        `UPSERT INTO activations (oid, dev, at, slot)
         VALUES ($oid, $dev, $at, $slot);`,
        {
          oid,
          dev: a.dev,
          at: Math.max(0, a.at + shift),
          slot: typed(TypedValues.uint32(a.slot)),
        }
      );
    }
  });
  return { ok: true, already: false, shiftedMs: shift };
}

// ---------- trials ----------

async function startOrGetTrial(dev, now) {
  return withTransaction(async (exec) => {
    const rows = await exec('SELECT dev, started_at FROM trials WHERE dev = $dev;', { dev });
    if (rows.length) {
      return { dev, startedAt: Number(rows[0].started_at), created: false };
    }
    await exec(
      'UPSERT INTO trials (dev, started_at) VALUES ($dev, $started_at);',
      { dev, started_at: now }
    );
    return { dev, startedAt: now, created: true };
  });
}

// ---------- promos ----------

async function getPromo(code) {
  const rows = await execute(
    'SELECT code, max_activations, activations_count, pro_days, created_at, expires_at FROM promos WHERE code = $code;',
    { code }
  );
  if (!rows.length) return null;
  const r = rows[0];
  return {
    code: String(r.code || ''),
    maxActivations: Number(r.max_activations || 0),
    activationsCount: Number(r.activations_count || 0),
    // 0 — срок Pro берётся из общего PRO_PERIOD_DAYS (старые промокоды).
    proDays: Number(r.pro_days || 0),
    createdAt: Number(r.created_at || 0),
    expiresAt: r.expires_at === null || r.expires_at === undefined ? 0 : Number(r.expires_at),
  };
}

async function createPromo({ code, maxActivations, createdAt, expiresAt, proDays = 0 }) {
  return execute(
    `UPSERT INTO promos (code, max_activations, activations_count, pro_days, created_at, expires_at)
     VALUES ($code, $max_activations, $zero, $pro_days, $created_at, $expires_at);`,
    {
      code,
      max_activations: typed(TypedValues.uint32(maxActivations)),
      zero: typed(TypedValues.uint32(0)),
      pro_days: typed(TypedValues.uint32(proDays || 0)),
      created_at: createdAt,
      expires_at: expiresAt || 0,
    },
    { transaction: true }
  );
}

/**
 * Активация промокода: атомарно проверяет лимит/срок, идемпотентность по dev,
 * создаёт заказ (amount=0, succeeded) и запись promo_activations.
 */
async function redeemPromo({ code, dev, newOid, now, expiresAt = 0 }) {
  return withTransaction(async (exec) => {
    const promoRows = await exec(
      'SELECT code, max_activations, activations_count, pro_days, created_at, expires_at FROM promos WHERE code = $code;',
      { code }
    );
    if (!promoRows.length) return { ok: false, reason: 'promo_not_found' };
    const promo = {
      code: String(promoRows[0].code || ''),
      maxActivations: Number(promoRows[0].max_activations || 0),
      activationsCount: Number(promoRows[0].activations_count || 0),
      expiresAt: promoRows[0].expires_at === null || promoRows[0].expires_at === undefined ? 0 : Number(promoRows[0].expires_at),
    };
    if (promo.expiresAt > 0 && now >= promo.expiresAt) return { ok: false, reason: 'promo_expired' };

    const existingRows = await exec(
      'SELECT code, dev, at, oid FROM promo_activations WHERE code = $code AND dev = $dev;',
      { code, dev }
    );
    if (existingRows.length) {
      const existingOid = String(existingRows[0].oid || '');
      const orderRows = await exec(
        `SELECT ${ORDER_COLUMNS} FROM orders WHERE oid = $oid;`,
        { oid: existingOid }
      );
      return { ok: true, existing: true, order: orderRows.length ? normalizeOrder(orderRows[0]) : null };
    }
    if (promo.activationsCount >= promo.maxActivations) {
      return { ok: false, reason: 'promo_limit_reached' };
    }

    const order = {
      oid: newOid,
      dev,
      plan: config.planPro,
      amount: 0,
      status: 'succeeded',
      paymentId: '',
      payUrl: '',
      createdAt: now,
      issuedAt: now,
      expiresAt,
      revoked: false,
      email: '',
    };
    await upsertOrderWithIndexes(exec, order);
    await exec(
      `UPSERT INTO activations (oid, dev, at, slot)
       VALUES ($oid, $dev, $at, $slot);`,
      { oid: newOid, dev, at: now, slot: typed(TypedValues.uint32(1)) }
    );
    await exec(
      `UPSERT INTO promo_activations (code, dev, at, oid)
       VALUES ($code, $dev, $at, $oid);`,
      { code, dev, at: now, oid: newOid }
    );
    await exec(
      'UPDATE promos SET activations_count = $count WHERE code = $code;',
      { code, count: typed(TypedValues.uint32(promo.activationsCount + 1)) }
    );
    return { ok: true, existing: false, order };
  });
}

// ---------- rate limits ----------

/**
 * Фиксированное окно (окно = windowMs): возвращает {allowed, remaining, retryAfterSec}.
 * При RATE_LIMIT_DISABLED=1 всегда разрешает (локальные тесты).
 */
async function hitRateLimit(key, now, windowMs, max) {
  if (config.rateLimitDisabled || max <= 0) {
    return { allowed: true, remaining: max };
  }
  return withTransaction(async (exec) => {
    const rows = await exec(
      'SELECT window_start, count FROM rate_limits WHERE key = $key;',
      { key }
    );
    let windowStart = rows.length ? Number(rows[0].window_start || 0) : 0;
    let count = rows.length ? Number(rows[0].count || 0) : 0;
    if (!rows.length || now - windowStart >= windowMs || now < windowStart) {
      windowStart = now;
      count = 0;
    }
    if (count >= max) {
      return {
        allowed: false,
        remaining: 0,
        retryAfterSec: Math.max(1, Math.ceil((windowStart + windowMs - now) / 1000)),
      };
    }
    count += 1;
    await exec(
      `UPSERT INTO rate_limits (key, window_start, count)
       VALUES ($key, $window_start, $count);`,
      { key, window_start: windowStart, count: typed(TypedValues.uint32(count)) }
    );
    return { allowed: true, remaining: Math.max(0, max - count) };
  });
}

module.exports = {
  pingDb,
  getOrder,
  insertOrder,
  updateOrder,
  setRevoked,
  indexOrderForDev,
  findRecentOrdersByDev,
  findLatestOrderByEmail,
  getActivations,
  getActivation,
  allocateActivation,
  resetReissueCooldown,
  startOrGetTrial,
  getPromo,
  createPromo,
  redeemPromo,
  hitRateLimit,
  normalizeOrder,
  maxExpiresAtForDev,
};
