'use strict';

const { config } = require('../config');
const {
  jsonResponse,
  HttpError,
  parseBody,
  queryParam,
  requireDev,
  requireOid,
  optionalEmail,
  baseUrl,
} = require('../http');
const repo = require('../repo');
const { hashId, logEvent } = require('../log');
const { generateOid } = require('../ids');
const { signLicense, hasSigningKey } = require('../license');
const { getPaymentProvider, PaymentProviderError } = require('../payments');
const { checkLimit } = require('../ratelimit');

function orderResponse(order) {
  return {
    ok: true,
    oid: order.oid,
    plan: order.plan,
    amount: order.amount,
    amount_rub: (order.amount / 100).toFixed(2),
    currency: config.currency,
    status: 'pending',
    pay_url: order.payUrl,
  };
}

function paymentReturnUrl(event) {
  if (config.paymentReturnUrl) return config.paymentReturnUrl;
  const base = baseUrl(event);
  return base ? `${base}/pay/return` : 'https://example.invalid/pay/return';
}

async function ensurePayment(order, event) {
  if (order.payUrl && order.paymentId) return order;
  const provider = getPaymentProvider();
  try {
    const payment = await provider.createPayment({
      order,
      baseUrl: baseUrl(event),
      returnUrl: paymentReturnUrl(event),
    });
    const updated = {
      ...order,
      paymentId: payment.paymentId,
      payUrl: payment.payUrl,
      status: order.status === 'mock_paid' ? 'mock_paid' : order.status,
    };
    await repo.updateOrder(updated);
    return updated;
  } catch (err) {
    if (err instanceof PaymentProviderError) {
      logEvent('error', 'order.payment_create', {
        provider: provider.mode,
        http: err.statusCode || 0,
        oidHash: hashId(order.oid),
      });
      throw new HttpError(502, 'payment_create_failed');
    }
    throw err;
  }
}

/** POST /order — создаёт (или переиспользует <=30 мин) заказ и платёж ЮKassa/mock. */
async function handleOrderCreate(event) {
  const body = parseBody(event);
  const dev = requireDev(body.dev);
  const plan = typeof body.plan === 'string' && body.plan.trim() ? body.plan.trim() : config.planPro;
  if (plan !== config.planPro) throw new HttpError(400, 'unsupported_plan');
  const email = optionalEmail(body.email);
  await checkLimit(event, 'order', dev, { devMax: 15, ipMax: 60 });
  const now = Date.now();

  const recent = await repo.findRecentOrdersByDev(dev, 10);
  for (const item of recent) {
    if (item.plan !== plan) continue;
    const age = now - item.createdAt;
    if (item.status === 'mock_paid') {
      const existing = await repo.getOrder(item.oid);
      if (existing && !existing.revoked) return jsonResponse(200, orderResponse(existing));
    }
    if (item.status === 'pending' && age >= 0 && age < config.orderReuseMs) {
      const existing = await repo.getOrder(item.oid);
      if (!existing || existing.revoked) continue;
      if (email && !existing.email) {
        existing.email = email;
        await repo.updateOrder(existing);
      }
      const paid = await ensurePayment(existing, event);
      if (paid.status === 'pending' || paid.status === 'mock_paid') return jsonResponse(200, orderResponse(paid));
    }
  }

  let oid = generateOid();
  // Крайне маловероятная коллизия — перегенерируем.
  for (let i = 0; i < 3; i += 1) {
    const clash = await repo.getOrder(oid);
    if (!clash) break;
    oid = generateOid();
  }
  const order = {
    oid,
    dev,
    plan,
    amount: config.priceKop,
    status: 'pending',
    paymentId: '',
    payUrl: '',
    createdAt: now,
    issuedAt: 0,
    revoked: false,
    email,
  };
  await repo.insertOrder(order);
  logEvent('info', 'order.created', {
    oidHash: hashId(order.oid),
    plan: order.plan,
    provider: getPaymentProvider().mode,
  });
  const paidOrder = await ensurePayment(order, event);
  return jsonResponse(200, orderResponse(paidOrder));
}

/** GET /status?oid= — ленивая проверка платежа в ЮKassa и выдача лицензии. */
async function handleOrderStatus(event) {
  const oid = requireOid(queryParam(event, 'oid'));
  await checkLimit(event, 'status', '', { ipMax: 1200 });
  const order = await repo.getOrder(oid);
  if (!order) throw new HttpError(404, 'order_not_found');
  if (order.revoked) throw new HttpError(409, 'order_revoked');
  if (order.status === 'succeeded') {
    if (!hasSigningKey()) throw new HttpError(503, 'signing_unavailable');
    const now = Date.now();
    const license = signLicense({
      dev: order.dev,
      oid: order.oid,
      iat: now,
      expiresAt: order.expiresAt,
    });
    return jsonResponse(200, {
      ok: true,
      oid: order.oid,
      status: 'succeeded',
      plan: order.plan,
      dev: order.dev,
      license,
      iat: now,
      issued_at: order.issuedAt || now,
      expires_at: order.expiresAt || 0,
    });
  }
  if (order.status === 'canceled') {
    return jsonResponse(200, { ok: true, oid: order.oid, status: 'canceled' });
  }

  const provider = getPaymentProvider();
  let payment;
  try {
    payment = await provider.getPayment({ order });
  } catch (err) {
    if (err instanceof PaymentProviderError) {
      logEvent('error', 'status.payment_get', {
        provider: provider.mode,
        http: err.statusCode || 0,
        oidHash: hashId(order.oid),
      });
      throw new HttpError(503, 'payment_unavailable');
    }
    throw err;
  }

  let paymentStatus = String(payment.status || 'pending');
  if (paymentStatus === 'waiting_for_capture') paymentStatus = 'pending';

  if (paymentStatus === 'canceled') {
    if (order.status !== 'canceled') {
      order.status = 'canceled';
      await repo.updateOrder(order);
      logEvent('info', 'order.canceled', { oidHash: hashId(order.oid) });
    }
    return jsonResponse(200, { ok: true, oid: order.oid, status: 'canceled' });
  }

  if (paymentStatus !== 'succeeded') {
    return jsonResponse(200, { ok: true, oid: order.oid, status: 'pending' });
  }

  // Сверка суммы/валюты и привязки metadata к заказу — до выдачи лицензии.
  if (
    Number(payment.amountKop) !== Number(order.amount) ||
    String(payment.currency || '') !== config.currency ||
    (payment.oid && String(payment.oid) !== order.oid) ||
    (payment.dev && String(payment.dev) !== order.dev)
  ) {
    logEvent('error', 'status.payment_mismatch', { oidHash: hashId(order.oid) });
    throw new HttpError(409, 'payment_mismatch');
  }
  if (!hasSigningKey()) throw new HttpError(503, 'signing_unavailable');

  const now = Date.now();
  const activation = await repo.allocateActivation(order.oid, order.dev, now, {
    limit: config.maxActivations,
    cooldownMs: config.reissueCooldownMs,
  });
  if (!activation.ok) {
    logEvent('error', 'status.activation_failed', { oidHash: hashId(order.oid) });
    throw new HttpError(409, 'activation_failed');
  }
  // Продление от даты окончания: второй платёж добавляет период к текущему
  // сроку, поэтому несколько оплат подряд дают несколько лет Pro.
  const base = Math.max(now, await repo.maxExpiresAtForDev(order.dev));
  const expiresAt = base + config.proPeriodMs;
  order.status = 'succeeded';
  order.issuedAt = now;
  order.expiresAt = expiresAt;
  if (payment.paymentId) order.paymentId = String(payment.paymentId);
  await repo.updateOrder(order);
  logEvent('info', 'order.paid', {
    oidHash: hashId(order.oid),
    plan: order.plan,
    expiresAt: order.expiresAt,
  });
  const license = signLicense({
    dev: order.dev,
    oid: order.oid,
    iat: now,
    expiresAt: order.expiresAt,
  });
  return jsonResponse(200, {
    ok: true,
    oid: order.oid,
    status: 'succeeded',
    plan: order.plan,
    dev: order.dev,
    license,
    iat: now,
    issued_at: now,
    expires_at: order.expiresAt,
  });
}

/**
 * POST /license/reissue — перевыдача лицензии на другой dev по oid или email.
 * Лимит устройств (3) и кулдаун 24 ч проверяются атомарно в repo.allocateActivation.
 */
async function handleLicenseReissue(event) {
  const body = parseBody(event);
  const dev = requireDev(body.dev);
  const hasOid = body.oid !== undefined && body.oid !== null && String(body.oid).trim() !== '';
  const oidInput = hasOid ? requireOid(body.oid) : '';
  const email = optionalEmail(body.email);
  if (!oidInput && !email) throw new HttpError(400, 'oid_or_email_required');
  await checkLimit(event, 'reissue', dev, { devMax: 10, ipMax: 30 });

  let order = null;
  if (oidInput) {
    order = await repo.getOrder(oidInput);
  } else {
    order = await repo.findLatestOrderByEmail(email);
  }
  if (!order) throw new HttpError(404, 'order_not_found');
  if (order.revoked) throw new HttpError(409, 'order_revoked');
  if (order.status !== 'succeeded') throw new HttpError(409, 'order_not_paid');
  if (!hasSigningKey()) throw new HttpError(503, 'signing_unavailable');

  const now = Date.now();
  if (order.expiresAt > 0 && now >= order.expiresAt) {
    throw new HttpError(409, 'order_expired');
  }
  const result = await repo.allocateActivation(order.oid, dev, now, {
    limit: config.maxActivations,
    cooldownMs: config.reissueCooldownMs,
  });
  if (!result.ok) {
    if (result.reason === 'limit_reached') throw new HttpError(409, 'activation_limit_reached');
    if (result.reason === 'cooldown') throw new HttpError(429, 'reissue_cooldown');
    throw new HttpError(409, 'activation_failed');
  }
  // Индексируем заказ по новому устройству: /entitlement и «Мои покупки» должны
  // видеть его на этом dev (авто-восстановление после переустановки, поддержка).
  await repo.indexOrderForDev(order, dev);
  const license = signLicense({
    dev,
    oid: order.oid,
    iat: now,
    expiresAt: order.expiresAt,
  });
  logEvent('info', 'license.reissued', {
    oidHash: hashId(order.oid),
    restored: !result.existing,
  });
  return jsonResponse(200, {
    ok: true,
    oid: order.oid,
    dev,
    license,
    plan: config.planPro,
    iat: now,
    expires_at: order.expiresAt || 0,
    restored: !result.existing,
  });
}

module.exports = {
  handleOrderCreate,
  handleOrderStatus,
  handleLicenseReissue,
  paymentReturnUrl,
  orderResponse,
};
