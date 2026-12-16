'use strict';

const crypto = require('crypto');

// 32 символа без похожих I/O/0/1 — номер заказа удобно диктовать и вводить.
const OID_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const OID_LENGTH = 10;

function generateOid() {
  const bytes = crypto.randomBytes(OID_LENGTH);
  let out = '';
  for (let i = 0; i < OID_LENGTH; i += 1) {
    out += OID_ALPHABET[bytes[i] % OID_ALPHABET.length];
  }
  return out;
}

module.exports = { generateOid, OID_ALPHABET, OID_LENGTH };
