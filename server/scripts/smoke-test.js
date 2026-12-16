'use strict';

/**
 * Smoke-тест задеплоенного API (реальный URL API Gateway).
 * Запуск:
 *   API_URL=https://<gateway> node scripts/smoke-test.js
 * Для проверки промокода заранее создай код:
 *   node scripts/create-promo.js --code SMOKEXXXX --max 1 --days 1
 *   API_URL=... SMOKE_PROMO_CODE=SMOKEXXXX node scripts/smoke-test.js
 * Скрипт не требует YDB-доступов и не печатает секреты/тела ошибок.
 */
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

const API_URL = (process.env.API_URL || 'https://d5dd8drp73goaok22o6t.k1mxzkh0.apigw.yandexcloud.net').replace(/\/+$/, '');
const PUBLIC_KEY_PATH = process.env.LICENSE_PUBLIC_KEY_PATH
  || path.resolve(__dirname, '../../app/src/main/res/raw/license_pub.pem');
const PUBLIC_KEY = fs.readFileSync(PUBLIC_KEY_PATH, 'utf8');
const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';

let passed = 0;
let failed = 0;
function check(name, cond, extra = '') {
  if (cond) {
    passed += 1;
    console.log(`ok   ${name}${extra ? ` (${extra})` : ''}`);
  } else {
    failed += 1;
    console.log(`FAIL ${name}${extra ? ` (${extra})` : ''}`);
  }
}

function randomDev() {
  const bytes = crypto.randomBytes(10);
  let out = '';
  for (let i = 0; i < 10; i += 1) out += ALPHABET[bytes[i] % ALPHABET.length];
  return out;
}

function decodeB64Url(value) {
  let s = value.replace(/-/g, '+').replace(/_/g, '/');
  while (s.length % 4) s += '=';
  return Buffer.from(s, 'base64');
}

function verifyLicense(token) {
  if (typeof token !== 'string' || !token.includes('.')) return { ok: false };
  const [payloadPart, sigPart] = token.split('.');
  const payloadBytes = decodeB64Url(payloadPart);
  const sig = decodeB64Url(sigPart);
  let ok = false;
  try {
    ok = crypto.verify('sha256', payloadBytes, { key: crypto.createPublicKey(PUBLIC_KEY), dsaEncoding: 'der' }, sig);
  } catch (_) {
    ok = false;
  }
  let payload = null;
  try {
    payload = JSON.parse(payloadBytes.toString('utf8'));
  } catch (_) {
    payload = null;
  }
  return { ok, payload };
}

async function call(method, pathname, body) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 15000);
  try {
    const headers = { Accept: 'application/json' };
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    const response = await fetch(`${API_URL}${pathname}`, {
      method,
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
      signal: controller.signal,
    });
    const text = await response.text();
    let json = null;
    try {
      json = JSON.parse(text);
    } catch (_) {
      json = null;
    }
    return { status: response.status, json, text };
  } finally {
    clearTimeout(timer);
  }
}

async function main() {
  console.log(`API: ${API_URL}`);
  const ping = await call('GET', '/ping');
  check('GET /ping', ping.status === 200 && ping.json && ping.json.ok === true);

  const time = await call('GET', '/time');
  check('GET /time', time.status === 200 && Number.isFinite(time.json && time.json.now));

  const health = await call('GET', '/health');
  check('GET /health', health.status === 200 && health.json && health.json.ok === true,
    health.json ? `provider=${health.json.payment_provider}` : `http=${health.status}`);

  const devA = randomDev();
  const devB = randomDev();
  const devC = randomDev();

  const trial1 = await call('POST', '/trial/start', { dev: devA });
  check('POST /trial/start', trial1.status === 200 && trial1.json.ok === true
    && trial1.json.days_left === 14 && trial1.json.until - trial1.json.started_at === 14 * 86400000);
  const trial2 = await call('POST', '/trial/start', { dev: devA });
  check('POST /trial/start идемпотентен', trial2.status === 200 && trial2.json.started_at === trial1.json.started_at);

  const order = await call('POST', '/order', { dev: devA, plan: 'pro' });
  check('POST /order', order.status === 200 && order.json.ok === true
    && /^[A-HJ-NP-Z2-9]{10}$/.test(order.json.oid)
    && order.json.amount === 49900 && Boolean(order.json.pay_url));
  const orderAgain = await call('POST', '/order', { dev: devA, plan: 'pro' });
  check('POST /order переиспользует заказ 30 мин', orderAgain.status === 200
    && orderAgain.json.oid === order.json.oid && orderAgain.json.pay_url === order.json.pay_url);
  const oid = order.json.oid;

  const pending = await call('GET', `/status?oid=${encodeURIComponent(oid)}`);
  check('GET /status до оплаты = pending', pending.status === 200 && pending.json.status === 'pending');

  // Mock-оплата (только при PAYMENT_PROVIDER=mock на сервере).
  if (order.json.pay_url && order.json.pay_url.includes('/mock/pay')) {
    const confirm = await fetch(`${order.json.pay_url}&confirm=1`, { method: 'GET', signal: AbortSignal.timeout(15000) });
    const confirmText = await confirm.text();
    check('mock-оплата подтверждена', confirm.status === 200 && confirmText.includes('подтверждена'));
  } else {
    check('mock-оплата (пропущена: боевой провайдер)', false, 'нужен тестовый магазин ЮKassa');
  }

  const paid = await call('GET', `/status?oid=${encodeURIComponent(oid)}`);
  check('GET /status после оплаты = succeeded', paid.status === 200 && paid.json.status === 'succeeded' && Boolean(paid.json.license));
  const parsed = verifyLicense(paid.json && paid.json.license);
  check('подпись лицензии P-256 валидна', parsed.ok === true);
  check('payload лицензии корректен', Boolean(parsed.payload)
    && parsed.payload.v === 1 && parsed.payload.kid === 'k1'
    && parsed.payload.pkg === 'com.example.slideshow'
    && parsed.payload.dev === devA && parsed.payload.oid === oid
    && parsed.payload.plan === 'pro'
    && Array.isArray(parsed.payload.feat) && parsed.payload.feat.length >= 3);

  const paidAgain = await call('GET', `/status?oid=${encodeURIComponent(oid)}`);
  check('GET /status повторно отдаёт валидную лицензию', paidAgain.status === 200
    && paidAgain.json.status === 'succeeded' && verifyLicense(paidAgain.json.license).ok === true);

  const reSame = await call('POST', '/license/reissue', { dev: devA, oid });
  check('POST /license/reissue на тот же dev', reSame.status === 200 && reSame.json.ok === true
    && verifyLicense(reSame.json.license).ok === true);

  const reNew = await call('POST', '/license/reissue', { dev: devB, oid });
  // На боевом сервере с кулдауном 24 ч ожидаем 429 reissue_cooldown; при отключённом кулдауне — 200.
  check('POST /license/reissue на новый dev (кулдаун)', reNew.status === 429 && reNew.json.error === 'reissue_cooldown'
    || (reNew.status === 200 && reNew.json.ok === true),
    `http=${reNew.status}${reNew.json && reNew.json.error ? ` error=${reNew.json.error}` : ''}`);

  // Отмена платежа (mock).
  const cancelOrder = await call('POST', '/order', { dev: devC, plan: 'pro' });
  if (cancelOrder.status === 200 && cancelOrder.json.pay_url && cancelOrder.json.pay_url.includes('/mock/pay')) {
    await fetch(`${cancelOrder.json.pay_url}&cancel=1`, { method: 'GET', signal: AbortSignal.timeout(15000) });
    const canceled = await call('GET', `/status?oid=${encodeURIComponent(cancelOrder.json.oid)}`);
    check('GET /status после отмены = canceled', canceled.status === 200 && canceled.json.status === 'canceled');
  }

  if (process.env.SMOKE_PROMO_CODE) {
    const code = process.env.SMOKE_PROMO_CODE.trim().toUpperCase();
    const promo1 = await call('POST', '/promo', { dev: devC, code });
    check('POST /promo', promo1.status === 200 && promo1.json.ok === true
      && verifyLicense(promo1.json.license).ok === true
      && verifyLicense(promo1.json.license).payload.dev === devC);
    const promo2 = await call('POST', '/promo', { dev: devC, code });
    check('POST /promo идемпотентен', promo2.status === 200 && promo2.json.ok === true
      && promo2.json.oid === promo1.json.oid && promo2.json.restored === true);
    const promoLimit = await call('POST', '/promo', { dev: devB, code });
    check('POST /promo лимит', promoLimit.status === 409 && promoLimit.json.error === 'promo_limit_reached');
  }

  const badDev = await call('POST', '/trial/start', { dev: 'x' });
  check('некорректный dev → 400', badDev.status === 400);
  const badOid = await call('GET', '/status?oid=x');
  check('некорректный oid → 400', badOid.status === 400);
  const wrongMethod = await call('GET', '/order');
  check('неверный метод → 405', wrongMethod.status === 405);
  const notFound = await call('GET', '/no-such-route');
  check('неизвестный путь → 404', notFound.status === 404);

  console.log(`\nИтого: ${passed} ok, ${failed} failed`);
  if (failed > 0) process.exitCode = 1;
}

main().catch((err) => {
  console.error('smoke-test failed:', err && err.name ? err.name : 'error');
  process.exitCode = 1;
});
