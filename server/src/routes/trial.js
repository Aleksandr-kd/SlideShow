'use strict';

const { config } = require('../config');
const { jsonResponse, parseBody, requireDev } = require('../http');
const repo = require('../repo');

/** POST /trial/start — идемпотентно фиксирует старт 14-дневного триала по dev. */
async function handleTrialStart(event) {
  const body = parseBody(event);
  const dev = requireDev(body.dev);
  const now = Date.now();
  const trial = await repo.startOrGetTrial(dev, now);
  const until = trial.startedAt + config.trialMs;
  const remaining = until - now;
  return jsonResponse(200, {
    ok: true,
    dev,
    started_at: trial.startedAt,
    until,
    days_left: remaining > 0 ? Math.ceil(remaining / (24 * 60 * 60 * 1000)) : 0,
    active: remaining > 0,
    trial_days: config.trialDays,
  });
}

module.exports = { handleTrialStart };
