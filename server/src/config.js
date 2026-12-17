'use strict';

/**
 * Конфигурация сервиса. Все секреты — только из переменных окружения
 * Cloud Function; в репозитории и логах их нет.
 */
const DAY_MS = 24 * 60 * 60 * 1000;

function env(name, fallback = '') {
  const value = process.env[name];
  return value === undefined || value === null ? fallback : String(value);
}

function intEnv(name, fallback) {
  const raw = env(name).trim();
  if (!raw) return fallback;
  const parsed = Number.parseInt(raw, 10);
  return Number.isFinite(parsed) ? parsed : fallback;
}

const config = {
  appPackage: env('APP_PACKAGE', 'com.example.slideshow'),
  planPro: 'pro',
  priceKop: intEnv('PRICE_KOP', 49900),
  currency: 'RUB',
  trialDays: intEnv('TRIAL_DAYS', 14),
  maxActivations: intEnv('MAX_ACTIVATIONS', 3),
  reissueCooldownMs: intEnv('REISSUE_COOLDOWN_MS', DAY_MS),
  orderReuseMs: intEnv('ORDER_REUSE_MS', 30 * 60 * 1000),
  licenseKid: env('LICENSE_KID', 'k1'),
  ydbEndpoint: env('YDB_ENDPOINT'),
  ydbDatabase: env('YDB_DATABASE'),
  ydbMetadataCredentials: env('YDB_METADATA_CREDENTIALS') === '1',
  yookassaShopId: env('YOOKASSA_SHOP_ID'),
  yookassaSecretKey: env('YOOKASSA_SECRET_KEY'),
  yookassaApiUrl: env('YOOKASSA_API_URL', 'https://api.yookassa.ru/v3').replace(/\/+$/, ''),
  paymentProvider: env('PAYMENT_PROVIDER', '').trim().toLowerCase(),
  publicApiUrl: env('PUBLIC_API_URL', '').replace(/\/+$/, ''),
  paymentReturnUrl: env('PAYMENT_RETURN_URL', ''),
  licensePrivateKeyBase64: env('LICENSE_PRIVATE_KEY_BASE64'),
  licensePrivateKeyPem: env('LICENSE_PRIVATE_KEY_PEM'),
  rateLimitWindowMs: intEnv('RATE_LIMIT_WINDOW_MS', 60 * 60 * 1000),
  rateLimitDisabled: env('RATE_LIMIT_DISABLED') === '1',
};

config.trialMs = config.trialDays * DAY_MS;
// Срок Pro-лицензии: 12 месяцев, продление — вручную (автоплатежей нет).
config.proPeriodDays = intEnv('PRO_PERIOD_DAYS', 365);
config.proPeriodMs = config.proPeriodDays * DAY_MS;

/** Выбор платёжного провайдера: явный env или ЮKassa при наличии ключей, иначе mock. */
function paymentProviderMode() {
  if (config.paymentProvider === 'yookassa' || config.paymentProvider === 'mock') {
    return config.paymentProvider;
  }
  if (config.yookassaShopId && config.yookassaSecretKey) return 'yookassa';
  return 'mock';
}

module.exports = { config, paymentProviderMode, DAY_MS, env, intEnv };
