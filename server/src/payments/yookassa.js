'use strict';

const { config } = require('../config');

class PaymentProviderError extends Error {
  constructor(message, statusCode) {
    super(message);
    this.name = 'PaymentProviderError';
    this.statusCode = statusCode || 0;
  }
}

function amountToKop(value) {
  const match = /^(\d+)(?:\.(\d{1,2}))?$/.exec(String(value || '').trim());
  if (!match) return -1;
  const rub = Number.parseInt(match[1], 10);
  const kop = Number.parseInt(((match[2] || '') + '00').slice(0, 2), 10);
  return rub * 100 + kop;
}

function kopToAmount(kop) {
  const rub = Math.floor(kop / 100);
  const rest = String(kop % 100).padStart(2, '0');
  return `${rub}.${rest}`;
}

function authHeader() {
  const raw = `${config.yookassaShopId}:${config.yookassaSecretKey}`;
  return `Basic ${Buffer.from(raw, 'utf8').toString('base64')}`;
}

async function yookassaRequest(path, { method = 'GET', body, idempotenceKey } = {}) {
  if (!config.yookassaShopId || !config.yookassaSecretKey) {
    throw new PaymentProviderError('yookassa credentials are not configured');
  }
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 9000);
  try {
    const headers = {
      Authorization: authHeader(),
      Accept: 'application/json',
    };
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    if (idempotenceKey) headers['Idempotence-Key'] = idempotenceKey;
    const response = await fetch(`${config.yookassaApiUrl}${path}`, {
      method,
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
      signal: controller.signal,
    });
    const text = await response.text();
    let data = null;
    try {
      data = text ? JSON.parse(text) : null;
    } catch (_) {
      data = null;
    }
    if (!response.ok) {
      throw new PaymentProviderError(`yookassa http ${response.status}`, response.status);
    }
    if (!data || typeof data !== 'object') {
      throw new PaymentProviderError('yookassa invalid response');
    }
    return data;
  } catch (err) {
    if (err instanceof PaymentProviderError) throw err;
    throw new PaymentProviderError(`yookassa request failed: ${err.name || 'error'}`);
  } finally {
    clearTimeout(timer);
  }
}

class YooKassaPaymentProvider {
  constructor() {
    this.mode = 'yookassa';
  }

  async createPayment({ order, returnUrl }) {
    const payload = {
      amount: { value: kopToAmount(order.amount), currency: config.currency },
      capture: true,
      confirmation: {
        type: 'redirect',
        return_url: returnUrl,
      },
      description: `Заказ ${order.oid} — Слайд-шоу на Всё Pro`,
      metadata: { oid: order.oid, dev: order.dev },
    };
    const data = await yookassaRequest('/payments', {
      method: 'POST',
      body: payload,
      idempotenceKey: order.oid,
    });
    const confirmation = data.confirmation || {};
    const payUrl = confirmation.confirmation_url || '';
    if (!data.id || !payUrl) {
      throw new PaymentProviderError('yookassa response without confirmation url');
    }
    return {
      paymentId: String(data.id),
      payUrl: String(payUrl),
      status: String(data.status || 'pending'),
    };
  }

  async getPayment({ order }) {
    const paymentId = order.paymentId || `mock_${order.oid}`;
    const data = await yookassaRequest(`/payments/${encodeURIComponent(paymentId)}`);
    const amount = data.amount || {};
    const metadata = data.metadata || {};
    return {
      status: String(data.status || 'pending'),
      amountKop: amountToKop(amount.value),
      currency: String(amount.currency || ''),
      oid: String(metadata.oid || ''),
      dev: String(metadata.dev || ''),
    };
  }
}

module.exports = { YooKassaPaymentProvider, PaymentProviderError, amountToKop, kopToAmount };
