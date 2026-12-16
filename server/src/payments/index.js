'use strict';

const { paymentProviderMode } = require('../config');
const { MockPaymentProvider } = require('./mock');
const { YooKassaPaymentProvider, PaymentProviderError } = require('./yookassa');

let cachedMode = null;
let cachedProvider = null;

function getPaymentProvider() {
  const mode = paymentProviderMode();
  if (!cachedProvider || cachedMode !== mode) {
    cachedProvider = mode === 'yookassa' ? new YooKassaPaymentProvider() : new MockPaymentProvider();
    cachedMode = mode;
  }
  return cachedProvider;
}

module.exports = { getPaymentProvider, PaymentProviderError, paymentProviderMode };
