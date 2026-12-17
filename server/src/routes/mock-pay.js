'use strict';

const { jsonResponse, htmlResponse, HttpError, queryParam, requireOid } = require('../http');
const repo = require('../repo');
const { getPaymentProvider } = require('../payments');
const { checkLimit } = require('../ratelimit');

function escapeHtml(value) {
  return String(value)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function page(title, body) {
  return `<!doctype html><html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${escapeHtml(title)}</title><style>body{font-family:sans-serif;max-width:420px;margin:40px auto;padding:0 16px;color:#222}a.btn,button{display:block;padding:14px 20px;margin:16px 0;background:#6750a4;color:#fff;text-align:center;border-radius:12px;text-decoration:none;border:0;font-size:16px;width:100%}a.btn.secondary{background:#e0e0e0;color:#222}p{line-height:1.5}</style></head><body>${body}</body></html>`;
}

/** GET /mock/pay?oid=... — тестовая страница оплаты (только PAYMENT_PROVIDER=mock). */
async function handleMockPay(event) {
  if (getPaymentProvider().mode !== 'mock') throw new HttpError(404, 'not_found');
  const oid = requireOid(queryParam(event, 'oid'));
  await checkLimit(event, 'mock_pay', '', { ipMax: 120 });
  const order = await repo.getOrder(oid);
  if (!order) throw new HttpError(404, 'order_not_found');
  if (order.revoked) throw new HttpError(409, 'order_revoked');

  const cancel = queryParam(event, 'cancel') === '1';
  if (cancel && order.status === 'pending') {
    order.status = 'mock_canceled';
    await repo.updateOrder(order);
  }
  const confirm = queryParam(event, 'confirm') === '1';
  if (confirm && order.status === 'pending') {
    order.status = 'mock_paid';
    await repo.updateOrder(order);
  }
  const status = order.status;
  if (status === 'succeeded') {
    return htmlResponse(200, page('Оплата подтверждена', '<h1>Оплата уже подтверждена</h1><p>Вернитесь в приложение — Pro активируется автоматически.</p><a class="btn" href="/pay/return">Вернуться в приложение</a>'));
  }
  if (status === 'mock_paid') {
    return htmlResponse(200, page('Оплата подтверждена', '<h1>Тестовая оплата подтверждена</h1><p>Вернитесь в приложение — нажмите «Проверить снова», если Pro ещё не включился.</p><a class="btn" href="/pay/return">Вернуться в приложение</a>'));
  }
  if (status === 'canceled' || status === 'mock_canceled') {
    return htmlResponse(200, page('Оплата отменена', '<h1>Оплата отменена</h1><p>Вернитесь в приложение.</p><a class="btn" href="/pay/return">Вернуться в приложение</a>'));
  }
  const safeOid = encodeURIComponent(oid);
  return htmlResponse(
    200,
    page(
      'Тестовая оплата',
      `<h1>Тестовая оплата</h1><p>Заказ <b>${escapeHtml(oid)}</b>, сумма <b>${(order.amount / 100).toFixed(2)} ₽</b>. Это mock-режим без списания денег.</p><a class="btn" href="/mock/pay?oid=${safeOid}&amp;confirm=1">Оплатить (mock)</a><a class="btn secondary" href="/mock/pay?oid=${safeOid}&amp;cancel=1">Отмена</a><a class="btn secondary" href="/pay/return">Вернуться в приложение</a>`
    )
  );
}

/** GET /pay/return — страница возврата после ЮKassa (открывается в Custom Tabs). */
async function handlePayReturn() {
  return htmlResponse(
    200,
    page(
      'Слайд-шоу на Всё',
      '<h1>Спасибо!</h1><p>Вернитесь в приложение «Слайд-шоу на Всё» — оно само проверит оплату и включит Pro.</p>'
    )
  );
}

module.exports = { handleMockPay, handlePayReturn };
