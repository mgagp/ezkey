#!/usr/bin/env node
/**
 * stack-health-check — scan container logs, redact, score vs thresholds.
 * Cloud agent tooling; Git Bash best-effort, untested on macOS.
 */

import { execFileSync, spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import {
  assertAllowlistRegexAnchored,
  assertKnownAllowlistPhase,
  detectSecrets,
  extractLogger,
  isEmittedInPhaseWindows,
  isSecretChannelAllowlisted,
  parsePhaseWindows,
  resolveProductSource,
  sanitize,
  serviceNameMatches,
  signature,
  splitDockerLogLine,
} from './lib/quality-gate-secrets.mjs';
import { loadJson, parseArgs as parseFlagArgs } from './lib/quality-gate-util.mjs';

const SCRIPT_DIR = dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = resolve(SCRIPT_DIR, '..');
const KEYWORD = 'stack-health-check';
const APPS = ['admin-api', 'auth-api', 'integration-api'];
const HA_API_REPLICAS = [
  'ezkey-admin-api-1',
  'ezkey-admin-api-2',
  'ezkey-auth-api-1',
  'ezkey-auth-api-2',
  'ezkey-integration-api-1',
  'ezkey-integration-api-2',
  'ezkey-crypto-api-ha',
];

const args = parseFlagArgs(process.argv.slice(2), {
  '--output-dir': 'outputDir',
  '--jm-dir': 'jmDir',
  '--jm-ok': 'jmOk',
  '--thresholds': 'thresholds',
  '--allowlist': 'allowlist',
  '--phase': 'phase',
  '--phase-windows': 'phaseWindows',
  '--since': 'since',
  '--until': 'until',
  '--container-log-dir': 'containerLogDir',
});
const OUTPUT_DIR = args.outputDir || join(REPO_ROOT, 'logs', 'quality-gate', 'health');
const JM_DIR = args.jmDir || join(OUTPUT_DIR, 'javamelody');
const JM_OK = args.jmOk === '1' || args.jmOk === 'true';
const THRESHOLDS_PATH =
  args.thresholds || join(REPO_ROOT, 'config', 'quality-gate', 'thresholds.json');
const ALLOWLIST_PATH =
  args.allowlist || join(REPO_ROOT, 'config', 'quality-gate', 'log-allowlist.txt');
const GATE_PHASE =
  args.phase || process.env.QUALITY_GATE_PHASE || process.env.GATE_PHASE || '*';
const PHASE_WINDOWS_PATH =
  args.phaseWindows ||
  process.env.QUALITY_GATE_PHASE_WINDOWS ||
  '';
const DOCKER_LOGS_SINCE =
  args.since || process.env.QUALITY_GATE_LOG_SINCE || process.env.DOCKER_LOGS_SINCE || '';
const DOCKER_LOGS_UNTIL =
  args.until || process.env.QUALITY_GATE_LOG_UNTIL || process.env.DOCKER_LOGS_UNTIL || '';
const CONTAINER_LOG_DIR = args.containerLogDir || '';
// Host Jenkins, and the throwaway Playwright `*-e2e` containers (often left exited by a PR walk).
const NON_STACK_CONTAINERS = /^ezkey-jenkins$|-e2e$/;
const POSTGRES_SERVICE_RE = /postgres/i;
const POSTGRES_DEADLOCK_RE = /deadlock detected|\b40P01\b/i;
// A completed wait is not a deadlock. `still waiting for ShareLock` is the
// log_lock_waits line; `lock timeout` / 55P03 is a cancelled statement (#1645 follow-up).
const POSTGRES_LOCK_WAIT_RE = /lock timeout|\b55P03\b|still waiting for \S*Lock/i;

function main() {
  mkdirSync(OUTPUT_DIR, { recursive: true });
  const thresholds = loadJson(THRESHOLDS_PATH) || {};
  const allowlist = loadAllowlist(ALLOWLIST_PATH);
  const phaseWindows = loadPhaseWindowsFile(PHASE_WINDOWS_PATH);
  const checks = [];

  const logScan = scanContainers(allowlist, phaseWindows);
  writeFileSync(
    join(OUTPUT_DIR, 'container-logs.json'),
    `${JSON.stringify(logScan, null, 2)}\n`,
    'utf8',
  );
  writeFileSync(join(OUTPUT_DIR, 'container-logs.md'), renderLogMd(logScan), 'utf8');

  // Secret / PII — #750 by emission-time window (not scan phase); recovery codes stay RED.
  const rawHits = logScan.secretHits || [];
  const secretHits = rawHits.filter(
    (h) => !isSecretChannelAllowlisted(h, allowlist, phaseWindows),
  );
  const redSecrets = secretHits.filter((h) => h.severity === 'RED');
  const amberSecrets = secretHits.filter((h) => h.severity === 'AMBER');
  const distinctFindings = distinctSecretFindings(secretHits);
  pushCheck(
    checks,
    'containers.secretsInRawLogs',
    redSecrets.length,
    { amber: 1, red: 1 },
    redSecrets.length
      ? `Unmasked credential patterns in raw logs: ${redSecrets.length} (${distinctFindings.filter((f) => f.severity === 'RED').length} distinct)`
      : 'No unmasked credential patterns in raw container logs',
  );
  pushCheck(
    checks,
    'containers.emailLowPii',
    amberSecrets.filter((h) => (h.kinds || []).includes('email')).length,
    { amber: 1, red: 999999 },
    amberSecrets.some((h) => (h.kinds || []).includes('email'))
      ? `Low-PII email in logs (AMBER pending Christophe)`
      : 'No email PII in raw container logs',
  );

  const jmPath = join(JM_DIR, 'javamelody.curated.json');
  const jmMetaPath = join(JM_DIR, 'raw', 'snapshot-meta.json');
  const jm = loadJson(jmPath);
  const jmMeta = loadJson(jmMetaPath);
  scoreJavaMelodyFreshness(jm, jmMeta, JM_OK, thresholds.javamelody || {}, checks);
  const jmScore = scoreJavaMelody(jm, thresholds.javamelody || {}, checks);

  const containers = scoreContainers(
    logScan,
    thresholds.containers || {},
    allowlist,
    checks,
  );

  const health = {
    keyword: KEYWORD,
    generatedAt: new Date().toISOString(),
    thresholdsPath: THRESHOLDS_PATH,
    note: thresholds.note || '',
    scanPhase: GATE_PHASE,
    phaseWindowsPath: PHASE_WINDOWS_PATH || null,
    phaseWindowCount: phaseWindows ? phaseWindows.size : 0,
    logSince: DOCKER_LOGS_SINCE || null,
    logUntil: DOCKER_LOGS_UNTIL || null,
    javamelody: jmScore,
    containers,
    secretHits: secretHits.slice(0, 40),
    secretFindings: distinctFindings,
    checks,
  };
  health.verdict = aggregateVerdict(checks);

  writeFileSync(join(OUTPUT_DIR, 'health.json'), `${JSON.stringify(health, null, 2)}\n`, 'utf8');
  writeFileSync(join(OUTPUT_DIR, 'HEALTH.md'), renderMarkdown(health), 'utf8');

  console.log(`${KEYWORD}: ${health.verdict}`);
  console.log(`JSON: ${join(OUTPUT_DIR, 'health.json')}`);
  console.log(`Markdown: ${join(OUTPUT_DIR, 'HEALTH.md')}`);
  if (health.verdict === 'RED') {
    process.exitCode = 1;
  }
}

/* ---------- container scan ---------- */

function scanContainers(allowlist, phaseWindows) {
  let names = [];
  const fixtureLogs = new Map();
  if (CONTAINER_LOG_DIR && existsSync(CONTAINER_LOG_DIR)) {
    for (const file of readdirSync(CONTAINER_LOG_DIR)) {
      if (!file.endsWith('.log')) continue;
      const name = file.slice(0, -'.log'.length);
      names.push(name);
      fixtureLogs.set(name, readFileSync(join(CONTAINER_LOG_DIR, file), 'utf8'));
    }
  } else if (!CONTAINER_LOG_DIR) {
    try {
      const out = execFileSync(
        'docker',
        ['ps', '-a', '--filter', 'name=ezkey', '--format', '{{.Names}}'],
        { encoding: 'utf8' },
      );
      names = out.split(/\r?\n/).map((s) => s.trim()).filter(Boolean);
    } catch {
      names = [];
    }
  }

  // Host tooling that shares the `ezkey` name prefix but is not part of the stack under test:
  // Jenkins logs span months and its filenames trip the opaque-token pattern (false RED), and an
  // exited `-e2e` leftover counted as an unhealthy service (false RED).
  const skipped = names.filter((n) => NON_STACK_CONTAINERS.test(n));
  if (skipped.length) console.error(`${KEYWORD}: not scanned (outside the stack): ${skipped.join(', ')}`);
  names = names.filter((n) => !NON_STACK_CONTAINERS.test(n));

  const services = [];
  const secretHits = [];
  const ERROR_HINT = /\b(ERROR|Exception|OutOfMemoryError|FATAL)\b/i;
  const WARN_HINT = /\bWARN(ING)?\b/i;

  for (const name of names) {
    let inspect = {};
    if (!fixtureLogs.has(name)) {
      try {
        inspect = JSON.parse(execFileSync('docker', ['inspect', name], { encoding: 'utf8' }))[0];
      } catch {
        /* ignore */
      }
    }
    const state = inspect.State || {};
    const health = (state.Health || {}).Status;
    const restarts = Number(inspect.RestartCount || 0);
    // Trust Docker OOMKilled only. Exit 137 is SIGKILL and is also used by elective
    // ShedLockDistributedTest (`docker kill`); conflating it with OOM caused false RED.
    // Cgroup OOM sets OOMKilled=true; heap OOM with ExitOnOutOfMemoryError exits nonzero.
    const oom = Boolean(state.OOMKilled);
    const exitCode = state.ExitCode;
    const status = state.Status;

    let logs = '';
    let deadlockLines = 0;
    let lockWaitLines = 0;
    if (fixtureLogs.has(name)) {
      logs = fixtureLogs.get(name);
    } else try {
      // docker logs: container stdout→client stdout, stderr→client stderr — merge both.
      const dockerArgs = ['logs', '--timestamps', '--tail', '4000'];
      if (DOCKER_LOGS_SINCE) dockerArgs.push('--since', DOCKER_LOGS_SINCE);
      if (DOCKER_LOGS_UNTIL) dockerArgs.push('--until', DOCKER_LOGS_UNTIL);
      dockerArgs.push(name);
      const r = spawnSync('docker', dockerArgs, {
        encoding: 'utf8',
        maxBuffer: 20 * 1024 * 1024,
        stdio: ['ignore', 'pipe', 'pipe'],
      });
      logs = `${r.stdout || ''}${r.stderr || ''}`;
      if (r.error) logs = `<log-fetch-failed: ${r.error.message || r.error}>`;
    } catch (exc) {
      logs = `<log-fetch-failed: ${exc.message || exc}>`;
    }

    const errC = new Map();
    const warnC = new Map();
    let errTotal = 0;
    let warnTotal = 0;
    for (const rawLine of logs.split(/\r?\n/)) {
      if (!rawLine) continue;
      const { body, emittedAt } = splitDockerLogLine(rawLine);
      const secrets = detectSecrets(body);
      if (secrets.kinds.length) {
        const src = resolveProductSource(body);
        secretHits.push({
          service: name,
          kinds: secrets.kinds,
          severity: secrets.severity,
          valuePresent: secrets.valuePresent,
          logger: extractLogger(body),
          productPath: src?.path || null,
          productLines: src?.lines || null,
          note: src?.note || null,
          preview: sanitize(body).slice(0, 200),
          emittedAt: emittedAt ? emittedAt.toISOString() : null,
        });
      }
      if (POSTGRES_SERVICE_RE.test(name) && POSTGRES_DEADLOCK_RE.test(body)) {
        // Own counter. Not the SQL latency bands (#1645) and not the allowlisted
        // ERROR-signature tally: one deadlock must fail the gate by itself (#1656).
        deadlockLines += 1;
      }
      if (POSTGRES_SERVICE_RE.test(name) && POSTGRES_LOCK_WAIT_RE.test(body)) {
        // Independent of 40P01. A plain lock wait or lock_timeout is its own signal
        // (#1645 follow-up). Allowlisting the ERROR line does not clear this count.
        lockWaitLines += 1;
      }
      if (ERROR_HINT.test(body)) {
        errTotal += 1;
        const sig = signature(body);
        const prev = errC.get(sig) || { count: 0, allowlistedCount: 0 };
        prev.count += 1;
        if (isLineAllowlisted(sig, name, allowlist, emittedAt, phaseWindows)) {
          prev.allowlistedCount += 1;
        }
        errC.set(sig, prev);
      } else if (WARN_HINT.test(body)) {
        warnTotal += 1;
        const sig = signature(body);
        const prev = warnC.get(sig) || { count: 0, allowlistedCount: 0 };
        prev.count += 1;
        if (isLineAllowlisted(sig, name, allowlist, emittedAt, phaseWindows)) {
          prev.allowlistedCount += 1;
        }
        warnC.set(sig, prev);
      }
    }

    const oneshot = /migration|db-grants|bootstrap-init/i.test(name);
    services.push({
      name,
      status,
      health,
      restarts,
      oomKilled: oom,
      exitCode,
      oneshot,
      errorCount: errTotal,
      warnCount: warnTotal,
      deadlockLines,
      lockWaitLines,
      // Keep all signatures for transientIo scoring; report still shows top N.
      errorSignatures: [...errC.entries()]
        .sort((a, b) => b[1].count - a[1].count)
        .map(([sig, v]) => ({
          signature: sig,
          count: v.count,
          allowlistedCount: v.allowlistedCount,
        })),
      warnSignatures: [...warnC.entries()]
        .sort((a, b) => b[1].count - a[1].count)
        .map(([sig, v]) => ({
          signature: sig,
          count: v.count,
          allowlistedCount: v.allowlistedCount,
        })),
    });
  }

  return {
    generatedAt: new Date().toISOString(),
    serviceCount: services.length,
    services,
    secretHits,
    totals: {
      errorLines: services.reduce((a, s) => a + s.errorCount, 0),
      warnLines: services.reduce((a, s) => a + s.warnCount, 0),
      oomKills: services.filter((s) => s.oomKilled).length,
      unhealthy: services.filter((s) => !s.oneshot && s.health === 'unhealthy').length,
      maxRestarts: Math.max(0, ...services.filter((s) => !s.oneshot).map((s) => s.restarts)),
    },
  };
}

function renderLogMd(scan) {
  const lines = ['# Container log scan', '', `Services: ${scan.serviceCount}`, ''];
  for (const s of scan.services) {
    lines.push(
      `## ${s.name} — status=${s.status} health=${s.health} restarts=${s.restarts} oom=${s.oomKilled} errors=${s.errorCount} warns=${s.warnCount}`,
    );
    for (const sig of (s.errorSignatures || []).slice(0, 8)) {
      lines.push(`- ERROR ×${sig.count}: ${sig.signature}`);
    }
    lines.push('');
  }
  return `${lines.join('\n')}\n`;
}

/* ---------- scoring ---------- */

function scoreJavaMelodyFreshness(jm, jmMeta, jmOk, thr, checks) {
  const maxAge = thr.maxAgeSeconds ?? 600;
  if (!jmOk || !jm || !jm.ranked) {
    pushCheck(
      checks,
      'jm.data',
      1,
      { amber: 1, red: 1 },
      'JavaMelody data missing or dump failed — scored as no data (never GREEN)',
    );
    return;
  }
  const captured = jmMeta?.capturedAt ? Date.parse(jmMeta.capturedAt) : NaN;
  if (!Number.isFinite(captured)) {
    pushCheck(
      checks,
      'jm.data',
      1,
      { amber: 1, red: 2 },
      'JavaMelody snapshot-meta missing/unparseable — treat as stale (AMBER)',
    );
    return;
  }
  const ageSec = Math.max(0, (Date.now() - captured) / 1000);
  pushCheck(
    checks,
    'jm.freshness',
    ageSec,
    { amber: maxAge, red: maxAge * 3 },
    `JavaMelody snapshot age ${Math.round(ageSec)}s (max ${maxAge}s)`,
  );
}

function scoreJavaMelody(jm, thr, checks) {
  const perApp = {};
  if (!jm || !jm.ranked) {
    return { perApp, note: 'no JavaMelody data' };
  }
  const ranked = jm.ranked || {};
  let exclPattern;
  try {
    const excl = thr.httpErrorPctExclusions || {};
    exclPattern = excl.pattern ? new RegExp(excl.pattern, 'i') : /^Error\d+/i;
  } catch (e) {
    throw new Error(`Invalid httpErrorPctExclusions.pattern in thresholds: ${e.message}`);
  }
  const expectedErrorCaps = compileExpectedHttpErrorCaps(thr.httpErrorPctExpectedErrors);
  const routeBands = compileHttpRouteBands(thr.httpRouteBands);
  const sqlExclusions = compileSqlStatementExclusions(thr.sqlStatementExclusions);
  const sqlMinHits = readSqlMinHits(thr);
  const minHits = thr.httpErrorPct?.minHits ?? 20;

  for (const app of APPS) {
    const rankedHttp = ranked[app]?.http || [];
    // Rows with a route band (long polls, floored login/cancel) are scored on their own bands
    // only; the global latency bands look at the top 5 of the others (#1603).
    const http = rankedHttp.filter((row) => !routeBandFor(row, routeBands)).slice(0, 5);
    const banded = rankedHttp.filter((row) => routeBandFor(row, routeBands));
    const sqlRanked = ranked[app]?.sql || [];
    // Repeated statements feed sqlMean/sqlMax. A single hit is a separate band:
    // the 937 ms cold insert was a lock wait, not noise (#1645 follow-up).
    // Partition/DDL text is on neither band, so it is not counted twice.
    const sqlScored = sqlRanked.filter((row) =>
      sqlCountsTowardBands(row, sqlMinHits, sqlExclusions),
    );
    const sqlSingleHit = sqlRanked.filter((row) =>
      sqlCountsAsSingleHit(row, sqlMinHits, sqlExclusions),
    );
    const sql = sqlRanked.slice(0, 5);
    const appMeta = jm.perApp?.[app] || {};
    const lastValue = appMeta.lastValue || {};
    const errorHits = appMeta.errorHits || 0;

    const httpForErr = [...rankedHttp.slice(0, 5), ...banded]
      .filter((row, idx, rows) => rows.indexOf(row) === idx)
      .filter((row) => !exclPattern.test(row.name || ''));
    const topHttpMean = maxOf(http, 'mean');
    const topHttpMax = maxOf(http, 'maximum');
    const topHttpErrRow = httpForErr.reduce(
      (best, row) =>
        effectiveHttpErrorPct(row, expectedErrorCaps, app) > Number(best.errorRatePct || 0)
          ? {
              ...row,
              errorRatePct: effectiveHttpErrorPct(row, expectedErrorCaps, app),
            }
          : best,
      { errorRatePct: 0, hits: 0 },
    );
    const topHttpErr =
      Number(topHttpErrRow.hits || 0) >= minHits ? Number(topHttpErrRow.errorRatePct || 0) : 0;
    const topSqlMean = maxOf(sqlScored, 'mean');
    const topSqlMax = maxOf(sqlScored, 'maximum');
    const topSqlSingleHit = worstSqlMs(sqlSingleHit);

    pushCheck(checks, `jm.${app}.httpMean`, topHttpMean, thr.topHttpMeanMs, `Top HTTP mean ${topHttpMean} ms on ${app}`);
    pushCheck(checks, `jm.${app}.httpMax`, topHttpMax, thr.topHttpMaxMs, `Top HTTP max ${topHttpMax} ms on ${app}`);
    for (const row of banded) {
      const band = routeBandFor(row, routeBands);
      const route = sanitize(row.name || '');
      if (band.meanMs) {
        pushCheck(
          checks,
          `jm.${app}.route.${band.id}.httpMean`,
          Number(row.mean || 0),
          band.meanMs,
          `HTTP mean ${Number(row.mean || 0)} ms on ${route} (${app}, route band ${band.id})`,
        );
      }
      if (band.maxMs) {
        pushCheck(
          checks,
          `jm.${app}.route.${band.id}.httpMax`,
          Number(row.maximum || 0),
          band.maxMs,
          `HTTP max ${Number(row.maximum || 0)} ms on ${route} (${app}, route band ${band.id})`,
        );
      }
    }
    pushCheck(
      checks,
      `jm.${app}.httpErrorPct`,
      topHttpErr,
      thr.httpErrorPct,
      `Top HTTP error% ${topHttpErr} on ${app} (minHits=${minHits})`,
    );
    pushCheck(
      checks,
      `jm.${app}.sqlMean`,
      topSqlMean,
      thr.topSqlMeanMs,
      `Top SQL mean ${topSqlMean} ms on ${app} (minHits=${sqlMinHits}; DDL/partition excluded)`,
    );
    pushCheck(
      checks,
      `jm.${app}.sqlMax`,
      topSqlMax,
      thr.topSqlMaxMs,
      `Top SQL max ${topSqlMax} ms on ${app} (minHits=${sqlMinHits}; DDL/partition excluded)`,
    );
    pushCheck(
      checks,
      `jm.${app}.sqlSingleHit`,
      topSqlSingleHit,
      thr.topSqlSingleHitMs || { amber: 500, red: 2000 },
      `Single-hit SQL ${topSqlSingleHit} ms on ${app} (hits < ${sqlMinHits}; DDL/partition excluded)`,
    );
    pushCheck(checks, `jm.${app}.systemErrors`, errorHits, thr.systemErrorHits, `System error hits ${errorHits} on ${app}`);
    if (lastValue.waitingConnections != null) {
      pushCheck(
        checks,
        `jm.${app}.waitingConnections`,
        lastValue.waitingConnections,
        thr.waitingConnections,
        `Waiting connections ${lastValue.waitingConnections} on ${app}`,
      );
    }

    perApp[app] = {
      topHttp: [...http, ...banded].map((r) => ({
        name: sanitize(r.name || ''),
        hits: r.hits,
        mean: r.mean,
        maximum: r.maximum,
        errorRatePct: r.errorRatePct ?? 0,
      })),
      topSql: sql.map((r) => ({
        name: sanitize(r.name || ''),
        hits: r.hits,
        mean: r.mean,
        maximum: r.maximum,
        scored: sqlCountsTowardBands(r, sqlMinHits, sqlExclusions),
        singleHit: sqlCountsAsSingleHit(r, sqlMinHits, sqlExclusions),
      })),
      errorHits,
      lastValue: {
        usedMemory: lastValue.usedMemory ?? null,
        gc: lastValue.gc ?? null,
        activeThreads: lastValue.activeThreads ?? null,
        waitingConnections: lastValue.waitingConnections ?? null,
      },
    };
  }
  return { perApp, note: 'crypto-api is not in the JavaMelody collector application list' };
}

function readSqlMinHits(thr) {
  const mean = thr.topSqlMeanMs?.minHits;
  const max = thr.topSqlMaxMs?.minHits;
  if (mean != null && max != null && Number(mean) !== Number(max)) {
    throw new Error(
      'Invalid thresholds: topSqlMeanMs.minHits and topSqlMaxMs.minHits must match',
    );
  }
  const raw = mean != null ? mean : max;
  if (raw == null) return 2;
  const n = Number(raw);
  if (!Number.isFinite(n) || n < 1) {
    throw new Error('Invalid topSql minHits in thresholds: must be >= 1');
  }
  return n;
}

function compileSqlStatementExclusions(raw) {
  if (!raw) return [];
  if (!Array.isArray(raw)) {
    throw new Error('Invalid sqlStatementExclusions in thresholds: must be an array');
  }
  return raw.map((entry, idx) => {
    const where = `sqlStatementExclusions[${idx}]`;
    const pattern = String(entry?.pattern || '').trim();
    if (!pattern) {
      throw new Error(`Invalid ${where}.pattern in thresholds: must be non-empty`);
    }
    try {
      return new RegExp(pattern, 'i');
    } catch (e) {
      throw new Error(`Invalid ${where}.pattern in thresholds: ${e.message}`);
    }
  });
}

function sqlExcluded(row, exclusionPatterns) {
  const name = String(row?.name || '');
  return exclusionPatterns.some((re) => re.test(name));
}

function sqlCountsTowardBands(row, minHits, exclusionPatterns) {
  const hits = Number(row?.hits || 0);
  if (!(hits >= minHits)) return false;
  return !sqlExcluded(row, exclusionPatterns);
}

function sqlCountsAsSingleHit(row, minHits, exclusionPatterns) {
  const hits = Number(row?.hits || 0);
  if (!(hits >= 1 && hits < minHits)) return false;
  return !sqlExcluded(row, exclusionPatterns);
}

function worstSqlMs(rows) {
  let worst = 0;
  for (const row of rows) {
    const mean = Number(row.mean || 0);
    const maximum = Number(row.maximum || 0);
    const v = Math.max(mean, maximum);
    if (v > worst) worst = v;
  }
  return worst;
}

function compileHttpRouteBands(raw) {
  if (!raw) return [];
  if (!Array.isArray(raw)) {
    throw new Error('Invalid httpRouteBands in thresholds: must be an array');
  }
  return raw.map((entry, idx) => {
    const where = `httpRouteBands[${idx}]`;
    const id = String(entry?.id || '').trim();
    const pattern = String(entry?.pattern || '').trim();
    if (!/^[a-z0-9-]+$/.test(id)) {
      throw new Error(`Invalid ${where}.id in thresholds: lowercase letters, digits and dashes`);
    }
    if (!pattern) {
      throw new Error(`Invalid ${where}.pattern in thresholds: must be non-empty`);
    }
    if (!entry.meanMs && !entry.maxMs) {
      throw new Error(`Invalid ${where} in thresholds: needs meanMs and/or maxMs`);
    }
    let regex;
    try {
      regex = new RegExp(pattern, 'i');
    } catch (e) {
      throw new Error(`Invalid ${where}.pattern in thresholds: ${e.message}`);
    }
    return { id, regex, meanMs: entry.meanMs || null, maxMs: entry.maxMs || null };
  });
}

// JavaMelody names an HTTP row `path METHOD`, with digits and UUIDs replaced by `$`
// (http-transform-pattern): `/api/v$/admin/auth/login POST`. Threshold patterns are written
// `METHOD path`, with `v[^/]+` or `v1`; a row matches when any of these forms does (#1603).
const HTTP_ROW_PATH_FIRST = /^(\/\S*)\s+(GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS)$/i;

function httpRowNameForms(name) {
  const raw = String(name || '').trim();
  const pathFirst = raw.match(HTTP_ROW_PATH_FIRST);
  const methodFirst = pathFirst ? `${pathFirst[2].toUpperCase()} ${pathFirst[1]}` : raw;
  return [...new Set([raw, methodFirst, methodFirst.replace(/\/v\$(?=\/)/g, '/v1')])];
}

function httpRowMatches(regex, row) {
  return httpRowNameForms(row?.name).some((form) => regex.test(form));
}

function routeBandFor(row, routeBands) {
  return routeBands.find((band) => httpRowMatches(band.regex, row)) || null;
}

function compileExpectedHttpErrorCaps(raw) {
  if (!raw) return [];
  if (!Array.isArray(raw)) {
    throw new Error('Invalid httpErrorPctExpectedErrors in thresholds: must be an array');
  }
  return raw.map((entry, idx) => {
    const where = `httpErrorPctExpectedErrors[${idx}]`;
    const pattern = String(entry?.pattern || '').trim();
    const maxErrors = Number(entry?.maxErrors);
    const perHits = Number(entry?.perHits);
    if (!pattern) {
      throw new Error(`Invalid ${where}.pattern in thresholds: must be non-empty`);
    }
    if (!Number.isFinite(maxErrors) || maxErrors < 0) {
      throw new Error(`Invalid ${where}.maxErrors in thresholds: must be >= 0`);
    }
    if (!Number.isFinite(perHits) || perHits <= 0) {
      throw new Error(`Invalid ${where}.perHits in thresholds: must be > 0`);
    }
    const app = entry.app == null || entry.app === '' ? null : String(entry.app);
    if (app && !APPS.includes(app)) {
      throw new Error(`Invalid ${where}.app in thresholds: one of ${APPS.join(', ')}`);
    }
    let regex;
    try {
      regex = new RegExp(pattern, 'i');
    } catch (e) {
      throw new Error(`Invalid ${where}.pattern in thresholds: ${e.message}`);
    }
    return {
      regex,
      capPct: (maxErrors / perHits) * 100,
      app,
    };
  });
}

function effectiveHttpErrorPct(row, expectedErrorCaps, app) {
  const raw = Number(row?.errorRatePct || 0);
  if (!Number.isFinite(raw) || raw <= 0) return 0;
  for (const cap of expectedErrorCaps || []) {
    if (cap.app && cap.app !== app) continue;
    if (httpRowMatches(cap.regex, row) && raw <= cap.capPct) {
      return 0;
    }
  }
  return raw;
}

function scoreContainers(logScan, thr, allowlistEntries, checks) {
  const services = logScan.services || [];
  let oom = 0;
  let unhealthy = 0;
  let maxRestarts = 0;
  const errorSigs = [];
  const warnSigs = [];
  let totalErrors = 0;
  const transientCounts = {};

  for (const svc of services) {
    if (svc.oneshot) continue;
    maxRestarts = Math.max(maxRestarts, svc.restarts || 0);
    if (svc.oomKilled) oom += 1;
    if (svc.health === 'unhealthy' || svc.status === 'exited') unhealthy += 1;
    totalErrors += svc.errorCount || 0;
    for (const sig of svc.errorSignatures || []) {
      const allowed =
        (sig.allowlistedCount || 0) > 0 &&
        (sig.allowlistedCount || 0) >= (sig.count || 0);
      errorSigs.push({ service: svc.name, ...sig, allowlisted: allowed });
      for (const [label, band] of Object.entries(thr.transientIo || {})) {
        let matched = sig.signature.includes(label);
        if (!matched) {
          try {
            matched = new RegExp(label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'i').test(
              sig.signature,
            );
          } catch (e) {
            throw new Error(
              `Invalid transientIo pattern (blocking): ${label} — ${e.message}`,
            );
          }
        }
        if (matched) {
          transientCounts[label] = (transientCounts[label] || 0) + sig.count;
          void band;
        }
      }
    }
    for (const sig of svc.warnSignatures || []) {
      const allowed =
        (sig.allowlistedCount || 0) > 0 &&
        (sig.allowlistedCount || 0) >= (sig.count || 0);
      warnSigs.push({ service: svc.name, ...sig, allowlisted: allowed });
    }
  }

  for (const [label, band] of Object.entries(thr.transientIo || {})) {
    pushCheck(
      checks,
      `containers.transientIo.${label.replace(/\W+/g, '_')}`,
      transientCounts[label] || 0,
      band,
      `Transient I/O "${label}" count ${transientCounts[label] || 0}`,
    );
  }

  // Allowlist hygiene: expired / no-issue entries are blocking
  const badEntries = (allowlistEntries || []).filter((e) => e.hygieneBad);
  pushCheck(
    checks,
    'allowlist.hygiene',
    badEntries.length,
    { amber: 1, red: 1 },
    badEntries.length
      ? `Allowlist hygiene failures: ${badEntries.map((e) => e.raw).join('; ')}`
      : 'Allowlist hygiene OK',
  );

  const actionableErrors = errorSigs.filter((s) => !s.allowlisted);
  const actionableWarns = warnSigs.filter((s) => !s.allowlisted);

  pushCheck(checks, 'containers.restarts', maxRestarts, thr.restartsPerService, `Max container restarts ${maxRestarts}`);
  pushCheck(checks, 'containers.oom', oom, thr.oomKills, `OOM-killed containers ${oom}`);
  pushCheck(checks, 'containers.unhealthy', unhealthy, thr.unhealthyServices, `Unhealthy services ${unhealthy}`);
  pushCheck(
    checks,
    'containers.errorSignatures',
    actionableErrors.length,
    thr.distinctErrorSignatures,
    `Distinct actionable ERROR signatures ${actionableErrors.length}`,
  );
  pushCheck(
    checks,
    'containers.warnSignatures',
    actionableWarns.length,
    thr.distinctWarnSignatures,
    `Distinct actionable WARN signatures ${actionableWarns.length}`,
  );
  pushCheck(checks, 'containers.totalErrors', totalErrors, thr.totalErrorLines, `Total ERROR/exception lines ${totalErrors}`);
  const deadlockLines = services
    .filter((svc) => POSTGRES_SERVICE_RE.test(svc.name || ''))
    .reduce((sum, svc) => sum + (svc.deadlockLines || 0), 0);
  pushCheck(
    checks,
    'containers.postgresDeadlock',
    deadlockLines,
    thr.postgresDeadlock || { amber: 1, red: 1 },
    `PostgreSQL log deadlock detected / 40P01 lines ${deadlockLines}`,
  );
  const lockWaitLines = services
    .filter((svc) => POSTGRES_SERVICE_RE.test(svc.name || ''))
    .reduce((sum, svc) => sum + (svc.lockWaitLines || 0), 0);
  pushCheck(
    checks,
    'containers.postgresLockWait',
    lockWaitLines,
    thr.postgresLockWait || { amber: 1, red: 1 },
    `PostgreSQL log lock timeout / 55P03 / still-waiting lines ${lockWaitLines}`,
  );

  return {
    serviceCount: services.length,
    maxRestarts,
    oomKills: oom,
    unhealthy,
    totalErrorLines: totalErrors,
    topErrorSignatures: actionableErrors.sort((a, b) => b.count - a.count).slice(0, 15),
    topWarnSignatures: actionableWarns.sort((a, b) => b.count - a.count).slice(0, 10),
    allowlistedErrorCount: errorSigs.filter((s) => s.allowlisted).length,
    haReplicas: HA_API_REPLICAS.map((n) => {
      const svc = services.find((s) => s.name === n);
      return {
        name: n,
        status: svc?.status || 'missing',
        health: svc?.health || null,
        oom: svc?.oomKilled || false,
      };
    }),
  };
}

function pushCheck(checks, id, value, band, message) {
  checks.push({
    id,
    value: value == null ? null : Number(value),
    amber: band?.amber ?? null,
    red: band?.red ?? null,
    verdict: bandVerdict(value, band),
    message,
  });
}

function bandVerdict(value, band) {
  if (value == null || !band) return 'GREEN';
  const n = Number(value);
  if (!Number.isFinite(n)) return 'GREEN';
  if (band.red != null && n >= band.red) return 'RED';
  if (band.amber != null && band.amber > 0 && n >= band.amber) return 'AMBER';
  return 'GREEN';
}

function aggregateVerdict(checks) {
  if (checks.some((c) => c.verdict === 'RED')) return 'RED';
  if (checks.some((c) => c.verdict === 'AMBER')) return 'AMBER';
  return 'GREEN';
}

function maxOf(rows, field) {
  let m = 0;
  for (const row of rows) {
    const v = Number(row[field] || 0);
    if (v > m) m = v;
  }
  return m;
}

/* ---------- allowlist ---------- */

function loadAllowlist(path) {
  if (!existsSync(path)) return [];
  const today = new Date().toISOString().slice(0, 10);
  const entries = [];
  for (const line of readFileSync(path, 'utf8').split(/\r?\n/)) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const parts = trimmed.split('|').map((p) => p.trim());
    // service | phase | regex | issue | expires= | [kind=] | justification
    if (parts.length < 6) {
      entries.push({
        raw: trimmed,
        hygieneBad: true,
        reason: 'need service|phase|regex|issue|expires=|justification',
      });
      continue;
    }
    const [service, phaseField, pattern, issue, expiresField, ...rest] = parts;
    let kind = null;
    const justificationParts = [];
    for (const p of rest) {
      if (/^requires=/i.test(p)) {
        // requires= went with the #747 Compose retry: never let it read as justification
        // (the entry would silently become unconditional).
        throw new Error(
          `Allowlist requires= is no longer supported (removed with #747): ${trimmed}. Fix ${path}`,
        );
      } else if (/^kind=/i.test(p)) {
        kind = p.slice('kind='.length).trim();
      } else {
        justificationParts.push(p);
      }
    }
    const justification = justificationParts.join('|');
    const phases = phaseField.split(',').map((p) => p.trim()).filter(Boolean);
    for (const ph of phases) {
      try {
        assertKnownAllowlistPhase(ph);
      } catch (e) {
        throw new Error(`${e.message}. Fix ${path}`);
      }
    }
    const expM = /^expires=(\d{4}-\d{2}-\d{2})$/.exec(expiresField);
    const expires = expM ? expM[1] : null;
    const hasIssue = /^#\d+$/.test(issue);
    const expired = !expires || expires < today;
    assertAllowlistRegexAnchored(pattern);
    let re = null;
    try {
      re = new RegExp(pattern);
    } catch (e) {
      throw new Error(
        `Allowlist invalid regex (blocking): ${pattern} — ${e.message}. Fix ${path}`,
      );
    }
    const hygieneBad = !hasIssue || expired;
    entries.push({
      raw: trimmed,
      service,
      phases,
      pattern,
      issue,
      expires,
      justification,
      kind,
      re,
      hygieneBad,
      reason: hygieneBad
        ? !hasIssue
          ? 'missing issue'
          : `expired ${expires}`
        : null,
    });
  }
  return entries;
}

/**
 * Error/warn allowlist by emission-time phase window.
 */
function isLineAllowlisted(sig, serviceName, allowlist, emittedAt, phaseWindows) {
  for (const entry of allowlist) {
    if (entry.hygieneBad || !entry.re || entry.kind === 'secret-channel') continue;
    if (!serviceNameMatches(entry.service, serviceName)) continue;
    if (!isEmittedInPhaseWindows(emittedAt, entry.phases, phaseWindows)) continue;
    if (entry.re.test(sig)) return true;
  }
  return false;
}

function loadPhaseWindowsFile(path) {
  if (!path || !existsSync(path)) return new Map();
  try {
    return parsePhaseWindows(readFileSync(path, 'utf8'));
  } catch {
    return new Map();
  }
}

/* ---------- report ---------- */

function renderMarkdown(health) {
  const lines = [
    '# Stack health check',
    '',
    `- **Verdict:** ${health.verdict}`,
    `- **Generated:** ${health.generatedAt}`,
  ];
  if (health.note) lines.push(`- **Note:** ${health.note}`);
  lines.push('', '## Checks', '', '| Id | Verdict | Value | Amber | Red | Message |', '| --- | --- | ---: | ---: | ---: | --- |');
  for (const c of health.checks) {
    lines.push(
      `| ${c.id} | ${c.verdict} | ${fmt(c.value)} | ${fmt(c.amber)} | ${fmt(c.red)} | ${sanitize(c.message)} |`,
    );
  }
  lines.push('', '## JavaMelody top HTTP / SQL', '');
  for (const app of APPS) {
    const block = health.javamelody?.perApp?.[app];
    if (!block) continue;
    lines.push(`### ${app}`, '', 'HTTP:');
    for (const row of block.topHttp || []) {
      lines.push(
        `- ${row.name} — hits ${row.hits}, mean ${row.mean} ms, max ${row.maximum} ms, err% ${row.errorRatePct}`,
      );
    }
    lines.push('SQL:');
    for (const row of block.topSql || []) {
      const name = String(row.name || '').replace(/\s+/g, ' ').slice(0, 120);
      const scoredNote =
        row.scored === false ? (row.singleHit ? ' (single-hit band)' : ' (not scored)') : '';
      lines.push(
        `- ${name} — hits ${row.hits}, mean ${row.mean} ms, max ${row.maximum} ms${scoredNote}`,
      );
    }
    lines.push('');
  }
  lines.push('## Actionable ERROR signatures', '');
  const tops = health.containers?.topErrorSignatures || [];
  if (!tops.length) lines.push('_None._');
  else for (const sig of tops) lines.push(`- [${sig.service}] ×${sig.count}: ${sig.signature}`);
  lines.push('', `Allowlisted ERROR signatures: ${health.containers?.allowlistedErrorCount ?? 0}`, '');
  lines.push('## Secret / PII findings (distinct)', '');
  const findings = health.secretFindings || [];
  if (!findings.length) lines.push('_None._');
  else {
    lines.push(
      '| Severity | Service | Kind | Logger | Value present | Product | Preview |',
      '| --- | --- | --- | --- | --- | --- | --- |',
    );
    for (const f of findings) {
      const prod =
        f.productPath && f.productPath !== 'unknown'
          ? `${f.productPath}:${f.productLines}`
          : f.logger || '—';
      lines.push(
        `| ${f.severity} | ${f.service} | ${f.kinds.join(',')} | ${f.logger || '—'} | ${f.valuePresent} | ${prod} | ${f.preview.replace(/\|/g, '/')} |`,
      );
    }
  }
  return `${lines.join('\n')}\n`;
}

function distinctSecretFindings(hits) {
  const map = new Map();
  for (const h of hits) {
    // Collapse timestamps / ids so one log statement → one finding row.
    const sig = signature(h.preview || '');
    const key = [h.severity, h.kinds.join(','), h.logger, h.productPath, h.productLines, sig].join(
      '|',
    );
    if (!map.has(key)) map.set(key, { ...h, count: 1 });
    else map.get(key).count += 1;
  }
  return [...map.values()].sort((a, b) => {
    if (a.severity !== b.severity) return a.severity === 'RED' ? -1 : 1;
    return b.count - a.count;
  });
}

function fmt(v) {
  return v == null ? '—' : String(v);
}

main();
