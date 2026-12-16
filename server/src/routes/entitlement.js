'use strict';

const { jsonResponse, HttpError, queryParam, requireDev } = require('../http');
const repo = require('../repo');
const { signLicense, hasSigningKey } = require('../license');
const { checkLimit } = require('../ratelimit');

/**
 * GET /entitlement?dev= — авто-восстановление Pro после переустановки.
 *
 * Лицензия выдаётся только если на этот `dev` уже есть активация оплаченного
 * (не отозванного) заказа: слот активации не тратится, кулдаун не применяется.
 * Чужой `dev` бесполезен — лицензия подписывается на запрошенный `dev`, а он
 * вычисляется из ANDROID_ID + пакета + подписи APK и перебору не поддаётся.
 */
async function handleEntitlement(event) {
  const dev = requireDev(queryParam(event, 'dev'));
  await checkLimit(event, 'entitlement', dev, { devMax: 30, ipMax: 120 });
  if (!hasSigningKey()) throw new HttpError(503, 'signing_unavailable');

  const recent = await repo.findRecentOrdersByDev(dev, 20);
  for (const item of recent) {
    if (item.status !== 'succeeded') continue;
    const order = await repo.getOrder(item.oid);
    if (!order || order.revoked) continue;
    const activation = await repo.getActivation(order.oid, dev);
    if (!activation) continue;
    const now = Date.now();
    const license = signLicense({ dev, oid: order.oid, iat: now });
    return jsonResponse(200, {
      ok: true,
      pro: true,
      oid: order.oid,
      license,
      iat: now,
    });
  }
  return jsonResponse(200, { ok: true, pro: false });
}

module.exports = { handleEntitlement };
