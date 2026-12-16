'use strict';

const crypto = require('crypto');
const { config } = require('./config');

const PRO_FEATURES = ['autostart', 'unlimited_photos', 'music'];

function b64url(buffer) {
  return Buffer.from(buffer)
    .toString('base64')
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/g, '');
}

function loadPrivateKey() {
  let pem = '';
  if (config.licensePrivateKeyBase64) {
    pem = Buffer.from(config.licensePrivateKeyBase64.trim(), 'base64').toString('utf8');
  } else if (config.licensePrivateKeyPem) {
    pem = config.licensePrivateKeyPem.replace(/\\n/g, '\n');
  }
  if (!pem || !pem.includes('PRIVATE KEY')) {
    throw new Error('license signing key is not configured');
  }
  return pem;
}

function hasSigningKey() {
  try {
    const pem = loadPrivateKey();
    crypto.createPrivateKey(pem);
    return true;
  } catch (_) {
    return false;
  }
}

/**
 * Подписывает лицензию v1: base64url(payload) + "." + base64url(ECDSA P-256 DER).
 * Поля и порядок совпадают с tools/license/README.md и LicensePayload.kt.
 *
 * `expiresAt` (epoch ms) — срок действия Pro. 0/не задано — бессрочная
 * лицензия (совместимость со старыми выдачами до годовой модели).
 */
function signLicense({ dev, oid, iat = Date.now(), expiresAt = 0 }) {
  const payload = {
    v: 1,
    kid: config.licenseKid || 'k1',
    pkg: config.appPackage,
    dev,
    plan: config.planPro,
    feat: PRO_FEATURES.slice(),
    oid,
    iat,
  };
  if (expiresAt > 0) payload.exp = expiresAt;
  const payloadBytes = Buffer.from(JSON.stringify(payload), 'utf8');
  const privateKey = crypto.createPrivateKey(loadPrivateKey());
  const signature = crypto.sign('sha256', payloadBytes, { key: privateKey, dsaEncoding: 'der' });
  return `${b64url(payloadBytes)}.${b64url(signature)}`;
}

module.exports = { signLicense, hasSigningKey, PRO_FEATURES, b64url };
