'use strict';

const { config } = require('./config');

class HttpError extends Error {
  constructor(status, code, message) {
    super(message || code);
    this.status = status;
    this.code = code;
  }
}

function jsonResponse(statusCode, body) {
  return {
    statusCode,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'Cache-Control': 'no-store',
      'X-Content-Type-Options': 'nosniff',
    },
    body: JSON.stringify(body),
  };
}

function htmlResponse(statusCode, html) {
  return {
    statusCode,
    headers: {
      'Content-Type': 'text/html; charset=utf-8',
      'Cache-Control': 'no-store',
      'X-Content-Type-Options': 'nosniff',
      'X-Frame-Options': 'DENY',
      'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'",
    },
    body: html,
  };
}

function headerValue(event, name) {
  const headers = (event && event.headers) || {};
  const wanted = name.toLowerCase();
  for (const [key, value] of Object.entries(headers)) {
    if (key.toLowerCase() === wanted) return String(value || '');
  }
  return '';
}

function parseBody(event) {
  const raw = event && event.body;
  if (raw === undefined || raw === null || raw === '') return {};
  if (Buffer.byteLength(raw, 'utf8') > 16 * 1024) {
    throw new HttpError(413, 'payload_too_large');
  }
  let text = raw;
  if (event.isBase64Encoded) text = Buffer.from(raw, 'base64').toString('utf8');
  try {
    const parsed = JSON.parse(text);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      throw new HttpError(400, 'invalid_json');
    }
    return parsed;
  } catch (e) {
    if (e instanceof HttpError) throw e;
    throw new HttpError(400, 'invalid_json');
  }
}

function queryParam(event, name) {
  const params = (event && (event.queryStringParameters || event.params)) || {};
  const value = params[name];
  return value === undefined || value === null ? '' : String(value);
}

function clientIp(event) {
  const forwarded = headerValue(event, 'x-forwarded-for');
  if (forwarded) {
    const first = forwarded.split(',')[0].trim();
    if (first) return first;
  }
  const real = headerValue(event, 'x-real-ip');
  if (real) return real;
  const ctx = event && event.requestContext && event.requestContext.identity;
  return (ctx && ctx.sourceIp) || 'unknown';
}

function method(event) {
  return String((event && (event.httpMethod || (event.requestContext && event.requestContext.http && event.requestContext.http.method))) || 'GET').toUpperCase();
}

/** Путь запроса: API Gateway кладёт его в event.path / pathParams, прямой вызов функции — "/". */
function baseUrl(event) {
  if (config.publicApiUrl) return config.publicApiUrl;
  const host = headerValue(event, 'host') || headerValue(event, 'x-forwarded-host');
  if (!host) return '';
  const proto = headerValue(event, 'x-forwarded-proto') || 'https';
  return `${proto}://${host}`;
}

function pathOf(event) {
  const direct = event && event.path;
  if (direct && direct !== '/') return direct;
  return '/';
}

const DEV_RE = /^[A-Z2-7]{10}$/;
const OID_RE = /^[A-HJ-NP-Z2-9]{10}$/;
const PROMO_RE = /^[A-Z0-9-]{4,32}$/;
const EMAIL_RE = /^[^\s@]{1,64}@[^\s@]{1,190}\.[^\s@]{2,}$/;

function requireDev(value) {
  const dev = typeof value === 'string' ? value.trim().toUpperCase() : '';
  if (!DEV_RE.test(dev)) throw new HttpError(400, 'invalid_dev');
  return dev;
}

function requireOid(value) {
  const oid = typeof value === 'string' ? value.trim().toUpperCase() : '';
  if (!OID_RE.test(oid)) throw new HttpError(400, 'invalid_oid');
  return oid;
}

function optionalEmail(value) {
  if (value === undefined || value === null || value === '') return '';
  const email = String(value).trim().toLowerCase();
  if (email.length > 254 || !EMAIL_RE.test(email)) throw new HttpError(400, 'invalid_email');
  return email;
}

function requirePromoCode(value) {
  const code = typeof value === 'string' ? value.trim().toUpperCase() : '';
  if (!PROMO_RE.test(code)) throw new HttpError(400, 'invalid_promo');
  return code;
}

module.exports = {
  HttpError,
  baseUrl,
  jsonResponse,
  htmlResponse,
  headerValue,
  parseBody,
  queryParam,
  clientIp,
  method,
  pathOf,
  requireDev,
  requireOid,
  optionalEmail,
  requirePromoCode,
};
