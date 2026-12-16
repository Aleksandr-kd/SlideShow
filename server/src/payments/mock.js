'use strict';

/**
 * Mock-провайдер для локальных проверок и периода до готовности тестового
 * магазина ЮKassa. Оплата подтверждается страницей /mock/pay (только в mock).
 */
class MockPaymentProvider {
  constructor() {
    this.mode = 'mock';
  }

  async createPayment({ order, baseUrl }) {
    const payUrl = `${baseUrl}/mock/pay?oid=${encodeURIComponent(order.oid)}`;
    return {
      paymentId: `mock_${order.oid}`,
      payUrl,
      status: 'pending',
    };
  }

  async getPayment({ order }) {
    if (order.status === 'mock_paid' || order.status === 'succeeded') {
      return {
        status: 'succeeded',
        amountKop: order.amount,
        currency: 'RUB',
        oid: order.oid,
        dev: order.dev,
      };
    }
    if (order.status === 'canceled' || order.status === 'mock_canceled') {
      return {
        status: 'canceled',
        amountKop: order.amount,
        currency: 'RUB',
        oid: order.oid,
        dev: order.dev,
      };
    }
    return {
      status: 'pending',
      amountKop: order.amount,
      currency: 'RUB',
      oid: order.oid,
      dev: order.dev,
    };
  }
}

module.exports = { MockPaymentProvider };
