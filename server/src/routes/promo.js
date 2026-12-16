'use strict';

const { config } = require('../config');
const { jsonResponse, HttpError, parseBody, requireDev, requirePromoCode } = require('../http');
const repo = require('../repo');
const { generateOid } = require('../ids');
const { signLicense, hasSigningKey } = require('../license');
const { checkLimit } = require('../ratelimit');

/** POST /promo — активация промокода (модерация RuStore/обзоры), лимит в promos. */
async function handlePromo(event) {
  const body = parseBody(event);
  const dev = requireDev(body.dev);
  const code = requirePromoCode(body.code);
  await checkLimit(event, 'promo', dev, { devMax: 10, ipMax: 30 });
  if (!hasSigningKey()) throw new HttpError(503, 'signing_unavailable');
  const now = Date.now();
  let oid = generateOid();
  for (let i = 1; i < 3; i += 1) {
    const clash = await repo.getOrder(oid);
    if (!clash) break;
    oid = generateOid();
  }
  const result = await repo.redeemPromo({ code, dev, newOid: oid, now });
  if (!result.ok) {
    if (result.reason === 'promo_not_found') throw new HttpError(404, 'promo_not_found');
    if (result.reason === 'promo_expired') throw new HttpError(409, 'promo_expired');
    if (result.reason === 'promo_limit_reached') throw new HttpError(409, 'promo_limit_reached');
    throw new HttpError(409, 'promo_failed');
  }
  const order = result.order;
  if (!order) throw new HttpError(409, 'promo_failed');
  const license = signLicense({ dev, oid: order.oid, iat: now });
  return jsonResponse(200, {
    ok: true,
    oid: order.oid,
    dev,
    license,
    plan: config.planPro,
    iat: now,
    promo: code,
    restored: !!result.existing,
  });
}

module.exports = { handlePromo };
