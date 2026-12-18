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
  const now = Date.now();
  const orders = [];
  let activeOrder = null;
  let revokedActivation = false;
  for (const item of recent) {
    if (item.status !== 'succeeded') continue;
    const order = await repo.getOrder(item.oid);
    if (!order) continue;
    const activation = await repo.getActivation(order.oid, dev);
    if (!activation) continue;
    // Отозванный заказ (возврат средств): в «Мои покупки» не показываем,
    // но запоминаем — приложению нужно снять локальный Pro на этом dev.
    if (order.revoked) {
      revokedActivation = true;
      continue;
    }
    // «Мои покупки» после переустановки: возвращаем все заказы, активированные
    // на этот dev, даже истёкшие — чтобы был номер заказа для чека/поддержки.
    orders.push({
      oid: order.oid,
      status: 'succeeded',
      created_at: order.createdAt,
      paid_at: order.issuedAt || order.createdAt,
      amount_rub: (order.amount / 100).toFixed(2),
      expires_at: order.expiresAt || 0,
    });
    // Истёкший Pro не восстанавливаем: пусть пользователь продлит его вручную.
    if (!activeOrder && (order.expiresAt === 0 || now < order.expiresAt)) {
      activeOrder = order;
    }
  }

  const response = { ok: true, pro: false, revoked: false, orders };
  if (activeOrder) {
    const license = signLicense({
      dev,
      oid: activeOrder.oid,
      iat: now,
      expiresAt: activeOrder.expiresAt,
    });
    response.pro = true;
    response.oid = activeOrder.oid;
    response.license = license;
    response.iat = now;
    response.expires_at = activeOrder.expiresAt || 0;
  } else if (revokedActivation) {
    // Действующего Pro нет, но есть отозванный заказ с активацией на этот dev:
    // приложение должно удалить локальную лицензию (полноценный отзыв).
    response.revoked = true;
  }
  return jsonResponse(200, response);
}

module.exports = { handleEntitlement };
