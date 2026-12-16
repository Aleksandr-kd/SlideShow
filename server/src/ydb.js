'use strict';

const ydb = require('ydb-sdk');
const grpc = require('@grpc/grpc-js');
const { Driver, getCredentialsFromEnv, TypedValues } = ydb;
const { config } = require('./config');

/**
 * Токен сервисного аккаунта Cloud Function из metadata-сервиса Yandex Cloud.
 * ydb-sdk MetadataAuthService требует @yandex-cloud/nodejs-sdk, поэтому
 * запрашиваем токен сами и отдаём его в формате x-ydb-auth-ticket.
 */
class CloudFunctionMetadataAuthService {
  constructor() {
    this.token = '';
    this.expiresAt = 0;
    this.pending = null;
  }

  async refreshToken() {
    const url = process.env.YDB_METADATA_ENDPOINT
      || 'http://169.254.169.254/computeMetadata/v1/instance/service-accounts/default/token';
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 3000);
    try {
      const response = await fetch(url, {
        headers: { 'Metadata-Flavor': 'Google' },
        signal: controller.signal,
      });
      if (!response.ok) throw new Error(`metadata http ${response.status}`);
      const data = await response.json();
      if (!data || !data.access_token) throw new Error('metadata token missing');
      this.token = String(data.access_token);
      const ttl = Number(data.expires_in) > 0 ? Number(data.expires_in) : 3600;
      this.expiresAt = Date.now() + ttl * 1000;
    } finally {
      clearTimeout(timer);
    }
  }

  async getAuthMetadata() {
    if (!this.token || Date.now() >= this.expiresAt - 60000) {
      if (!this.pending) {
        this.pending = this.refreshToken().finally(() => {
          this.pending = null;
        });
      }
      await this.pending;
    }
    const metadata = new grpc.Metadata();
    metadata.add('x-ydb-auth-ticket', this.token);
    return metadata;
  }
}

function createAuthService() {
  if (config.ydbMetadataCredentials) return new CloudFunctionMetadataAuthService();
  return getCredentialsFromEnv();
}

let driverPromise = null;
let driverInstance = null;

function createDriver() {
  if (!config.ydbEndpoint || !config.ydbDatabase) {
    throw new Error('YDB_ENDPOINT and YDB_DATABASE are required');
  }
  const driver = new Driver({
    endpoint: config.ydbEndpoint,
    database: config.ydbDatabase,
    authService: createAuthService(),
  });
  driverInstance = driver;
  return driver;
}

async function getDriver() {
  if (!driverPromise) {
    driverPromise = (async () => {
      const driver = createDriver();
      const ready = await driver.ready(10000);
      if (!ready) throw new Error('YDB driver is not ready');
      return driver;
    })().catch((err) => {
      driverPromise = null;
      throw err;
    });
  }
  return driverPromise;
}

async function closeDriver() {
  const driver = driverInstance;
  driverInstance = null;
  driverPromise = null;
  if (driver) {
    try {
      await driver.destroy();
    } catch (_) {
      // закрытие сессии при завершении скрипта не критично
    }
  }
}

/** Префикс "$" для параметров Query Service и типизация значений. */
function bindParams(params) {
  const out = {};
  for (const [key, value] of Object.entries(params || {})) {
    const name = key.startsWith('$') ? key : `$${key}`;
    out[name] = toTyped(value);
  }
  return out;
}

function toTyped(value) {
  if (value && typeof value === 'object' && value.__typed) return value.value;
  if (typeof value === 'boolean') return TypedValues.bool(value);
  if (typeof value === 'number' && Number.isInteger(value)) return TypedValues.int64(value);
  if (typeof value === 'string') return TypedValues.utf8(value);
  throw new Error('Unsupported YDB parameter type');
}

/** Помечает значение как уже типизированное (для uint32/optional и т.п.). */
function typed(value) {
  return { __typed: true, value };
}

async function collectRows(res) {
  const rows = [];
  for await (const resultSet of res.resultSets) {
    for await (const row of resultSet.rows) {
      rows.push(normalizeRow(row));
    }
  }
  if (res.opFinished) await res.opFinished;
  return rows;
}

function snakeCaseKey(key) {
  return key.replace(/([a-z0-9])([A-Z])/g, '$1_$2').toLowerCase();
}

/**
 * Query Service ydb-sdk всегда отдаёт имена колонок в camelCase
 * (snakeToCamelCaseConversion). В репозитории используется snake_case,
 * поэтому нормализуем ключи обратно.
 */
function normalizeRow(row) {
  const out = {};
  for (const [key, value] of Object.entries(row || {})) {
    const name = /[A-Z]/.test(key) ? snakeCaseKey(key) : key;
    if (value && typeof value === 'object' && typeof value.toNumber === 'function') {
      out[name] = value.toNumber();
    } else if (typeof value === 'bigint') {
      out[name] = Number(value);
    } else {
      out[name] = value;
    }
  }
  return out;
}

/** Один запрос (с автотранзакцией для изменений). */
async function execute(text, params, options = {}) {
  const driver = await getDriver();
  const { transaction = false, idempotent = false } = options;
  return driver.queryClient.do({
    idempotent,
    fn: async (session) => {
      const args = {
        text,
        parameters: bindParams(params),
      };
      if (transaction) {
        args.txControl = { beginTx: { serializableReadWrite: {} }, commitTx: true };
      }
      const res = await session.execute(args);
      return collectRows(res);
    },
  });
}

/**
 * Транзакция: fn получает exec(text, params), который выполняет запросы
 * в рамках одной сериализуемой транзакции. Возврат fn фиксирует транзакцию.
 */
async function withTransaction(fn) {
  const driver = await getDriver();
  return driver.queryClient.doTx({
    fn: async (session) => {
      const exec = async (text, params) => {
        const res = await session.execute({
          text,
          parameters: bindParams(params),
        });
        return collectRows(res);
      };
      return fn(exec);
    },
  });
}

async function healthCheck() {
  const rows = await execute('SELECT 1 AS ok;');
  return rows.length === 1 && Number(rows[0].ok) === 1;
}

module.exports = { execute, withTransaction, healthCheck, closeDriver, typed, ydb };
