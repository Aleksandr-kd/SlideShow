'use strict';

const { jsonResponse } = require('../http');
const { config, paymentProviderMode } = require('../config');
const { pingDb } = require('../repo');
const { hasSigningKey } = require('../license');

/** GET /health — проверка БД, ключа подписи и настроек платежей (без секретов). */
async function handleHealth() {
  const checks = { db: false, signing: false, payments: false };
  try {
    checks.db = await pingDb();
  } catch (_) {
    checks.db = false;
  }
  checks.signing = hasSigningKey();
  const mode = paymentProviderMode();
  checks.payments = mode === 'mock'
    ? true
    : Boolean(config.yookassaShopId && config.yookassaSecretKey && config.yookassaApiUrl);
  const ok = checks.db && checks.signing && checks.payments;
  return jsonResponse(ok ? 200 : 503, {
    ok,
    service: 'slideshow-api',
    ts: Date.now(),
    checks,
    payment_provider: mode,
  });
}

module.exports = { handleHealth };
