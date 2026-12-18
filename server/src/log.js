'use strict';

const crypto = require('crypto');

/**
 * Короткий необратимый идентификатор для логов.
 *
 * По хешу нельзя восстановить oid/dev (пространство oid — 32^10), но зная
 * исходное значение, можно сопоставить запись в логах с заказом:
 * hashId(oid) = первые 12 hex SHA-256. Сам oid/dev/email в логи не попадают.
 */
function hashId(value) {
  if (value === undefined || value === null || value === '') return '';
  return crypto.createHash('sha256').update(String(value)).digest('hex').slice(0, 12);
}

/** Структурированная строка лога: level + kind + безопасные поля. */
function logEvent(level, kind, fields = {}) {
  const line = JSON.stringify({ level, kind, ...fields });
  if (level === 'error') console.error(line);
  else console.log(line);
}

module.exports = { hashId, logEvent };
