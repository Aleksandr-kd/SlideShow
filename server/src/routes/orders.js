'use strict';

const { config } = require('../config');
const {
  jsonResponse,
  HttpError,
  parseBody,
  requireDev,
  optionalEmail,
  baseUrl,
} = require('../http');
const repo = require('../repo');
const { generateOid } = require('../ids');
const { getPaymentProvider, PaymentProviderError } = require('../payments');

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
      console.error(JSON.stringify({
        level: 'error',
        kind: 'order.payment_create',
        provider: provider.mode,
        http: err.statusCode || 0,
      }));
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
  const now = Date.now();

  const recent = await repo.findRecentOrdersByDev(dev, 10);
  for (const item of recent) {
    if (item.plan !== plan) continue;
    const age = now - item.createdAt;
    if (item.status === 'mock_paid') {
      const existing = await repo.getOrder(item.oid);
      if (existing && !existing.revoked) return orderResponse(existing);
    }
    if (item.status === 'pending' && age >= 0 && age < config.orderReuseMs) {
      const existing = await repo.getOrder(item.oid);
      if (!existing || existing.revoked) continue;
      if (email && !existing.email) {
        existing.email = email;
        await repo.updateOrder(existing);
      }
      const paid = await ensurePayment(existing, event);
      if (paid.status === 'pending' || paid.status === 'mock_paid') return orderResponse(paid);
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
  const paidOrder = await ensurePayment(order, event);
  return jsonResponse(200, orderResponse(paidOrder));
}

module.exports = {
  handleOrderCreate,
  paymentReturnUrl,
  orderResponse,
};
