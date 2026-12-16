'use strict';

const { jsonResponse, HttpError, method, pathOf } = require('./src/http');
const { handleTrialStart } = require('./src/routes/trial');
const { handleOrderCreate, handleOrderStatus, handleLicenseReissue } = require('./src/routes/orders');
const { handleMockPay, handlePayReturn } = require('./src/routes/mock-pay');
const { handlePromo } = require('./src/routes/promo');
const { handleEntitlement } = require('./src/routes/entitlement');
const { handleHealth } = require('./src/routes/health');
const { checkLimit } = require('./src/ratelimit');

function normalizePath(event) {
  let path = pathOf(event) || '/';
  if (!path.startsWith('/')) path = `/${path}`;
  if (path.length > 1) path = path.replace(/\/+$/, '');
  return path;
}

function routeKey(event) {
  return `${method(event)} ${normalizePath(event)}`;
}

function handlePing() {
  return jsonResponse(200, { ok: true, service: 'slideshow-api', ts: Date.now() });
}

async function handleTime(event) {
  await checkLimit(event, 'time', '', { ipMax: 240 });
  return jsonResponse(200, { now: Date.now() });
}

const ROUTES = {
  'GET /ping': handlePing,
  'GET /time': handleTime,
  'GET /health': handleHealth,
  'POST /trial/start': handleTrialStart,
  'POST /order': handleOrderCreate,
  'GET /status': handleOrderStatus,
  'POST /license/reissue': handleLicenseReissue,
  'POST /promo': handlePromo,
  'GET /entitlement': handleEntitlement,
  'GET /mock/pay': handleMockPay,
  'GET /pay/return': handlePayReturn,
};

function logError(kind, err) {
  // Не логируем тела запросов, dev, oid, email и секреты — только класс/код ошибки.
  const code = err && (err.code || err.name) ? String(err.code || err.name) : 'unknown';
  console.error(JSON.stringify({ level: 'error', kind, code }));
}

exports.handler = async (event, context) => {
  const key = routeKey(event);
  const handler = ROUTES[key];
  if (!handler) {
    const knownPath = Object.values(ROUTES).length > 0 &&
      Object.keys(ROUTES).some((k) => k.split(' ')[1] === normalizePath(event));
    return jsonResponse(knownPath ? 405 : 404, { ok: false, error: knownPath ? 'method_not_allowed' : 'not_found' });
  }
  try {
    return await handler(event, context);
  } catch (err) {
    if (err instanceof HttpError) {
      return jsonResponse(err.status, { ok: false, error: err.code });
    }
    logError(key, err);
    return jsonResponse(500, { ok: false, error: 'internal_error' });
  }
};
