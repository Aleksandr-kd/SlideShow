'use strict';

const crypto = require('crypto');
const { config } = require('./config');
const { clientIp, HttpError } = require('./http');
const repo = require('./repo');

// В YDB храним только хеш IP (не сам адрес) — для ограничения частоты запросов.
function hashIp(ip) {
  return crypto.createHash('sha256').update(`slideshow-rate-limit:${ip}`).digest('hex').slice(0, 32);
}

async function checkLimit(event, endpoint, dev, { devMax = 0, ipMax = 0 } = {}) {
  const now = Date.now();
  if (ipMax > 0) {
    const ipKey = `ip:${endpoint}:${hashIp(clientIp(event))}`;
    const ipResult = await repo.hitRateLimit(ipKey, now, config.rateLimitWindowMs, ipMax);
    if (!ipResult.allowed) throw new HttpError(429, 'rate_limited');
  }
  if (devMax > 0 && dev) {
    const devKey = `dev:${endpoint}:${dev}`;
    const devResult = await repo.hitRateLimit(devKey, now, config.rateLimitWindowMs, devMax);
    if (!devResult.allowed) throw new HttpError(429, 'rate_limited');
  }
}

module.exports = { checkLimit, hashIp };
