// Back-end tests: the real HTTP handler and database, with a fake Ezkey Integration API client.
import { test, beforeEach, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import { createServer, type Server } from 'node:http';
import { DatabaseSync } from 'node:sqlite';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import type { AddressInfo } from 'node:net';
import { EzkeyIntegrationError, type AuthAttemptWaitResult } from 'ezkey-javascript-sdk';
import type { DemoLoginConfig } from '../../src/server/config.ts';
import { DemoLoginDb } from '../../src/server/db.ts';
import { createHandler, hashToken } from '../../src/server/http.ts';
import { LoginFlow, type IntegrationClient } from '../../src/server/login-flow.ts';

const config: DemoLoginConfig = {
  port: 0,
  dbPath: ':memory:',
  staticDir: './does-not-exist',
  integrationApiUrl: 'http://ezkey.test',
  integrationKey: 'k',
  secretKey: 's',
  authTtlSeconds: 60,
  sessionHours: 8,
  cookieSecure: false,
  trustProxy: false,
  loginRateLimitPerMinute: 100,
};

class FakeEzkey implements IntegrationClient {
  calls: string[] = [];
  /** Options of each create call. */
  createOptions: Array<Record<string, unknown>> = [];
  qrPayload: string | null = 'EZKA2|8TwuT20EDLaFxFkYPaqn0A|42|AAECAwQFBgcICQoLDA0ODw|https://auth.example.org';
  qrSvg: string | null = '<svg xmlns="http://www.w3.org/2000/svg"><rect width="1" height="1"/></svg>';
  createError: unknown = null;
  waitError: unknown = null;
  cancelError: unknown = null;
  /** When set, the created attempt is already expired on the app clock. */
  createExpiresAt: string | null = null;
  challenge: number | null = 42;
  waitResults: Array<AuthAttemptWaitResult | Promise<AuthAttemptWaitResult>> = [];

  async createAuthAttemptByUserIdentifier(userIdentifier: string, options: Record<string, unknown> = {}) {
    this.calls.push(`create:${userIdentifier}`);
    this.createOptions.push(options);
    if (this.createError) throw this.createError;
    return {
      authAttemptId: 41,
      authAttemptChallenge: this.challenge,
      timeoutSeconds: 60,
      expiresAt: this.createExpiresAt ?? new Date(Date.now() + 60_000).toISOString(),
      authAttemptQrPayload: this.qrPayload,
      authAttemptQrSvg: this.qrSvg,
    };
  }
  async waitForAuthAttempt(id: number) {
    this.calls.push(`wait:${id}`);
    if (this.waitError) throw this.waitError;
    return this.waitResults.shift() ?? { status: 'PENDING' as const, completed: false, timeoutReached: true };
  }
  async cancelAuthAttempt(id: number) {
    this.calls.push(`cancel:${id}`);
    if (this.cancelError) throw this.cancelError;
    return { authAttemptId: id, authAttemptStatus: 'EXPIRED' };
  }
}

let db: DemoLoginDb;
let ezkey: FakeEzkey;
let server: Server;
let base: string;

beforeEach(async () => {
  db = new DemoLoginDb(':memory:');
  db.addUser('alice', 'Alice Martin', 'alice@ezkey');
  ezkey = new FakeEzkey();
  server = createServer(createHandler(config, db, new LoginFlow(db, ezkey, 60)));
  await new Promise<void>((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
});

afterEach(async () => {
  await new Promise((r) => server.close(r));
  db.close();
});

const browserFlows = new Map<string, string>();

async function post(path: string, body: unknown = {}, headers: Record<string, string> = {}) {
  const flow = path.split('/')[3];
  const nonce = flow && browserFlows.get(flow);
  if (nonce) headers = { cookie: nonce, ...headers };
  const res = await fetch(base + path, { method: 'POST', headers: { 'Content-Type': 'application/json', ...headers }, body: JSON.stringify(body) });
  const data = (await res.json()) as Record<string, unknown>;
  const cookies = res.headers.getSetCookie();
  if (data.loginId) browserFlows.set(String(data.loginId), cookies[0].split(';')[0]);
  return { status: res.status, body: data, cookie: cookies.find(c => c.startsWith('demo_login_session=')) ?? null };
}

test('approved: maps the app user to its Ezkey id, opens a session, /api/me works, logout ends it', async () => {
  const start = await post('/api/login', { username: ' Alice ' });
  assert.equal(start.status, 200);
  assert.equal(start.body.challengeCode, 42);
  assert.deepEqual(ezkey.calls, ['create:alice@ezkey']);

  ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
  const done = await post(`/api/login/${start.body.loginId}/wait`);
  assert.equal(done.body.state, 'approved');
  assert.match(done.cookie ?? '', /demo_login_session=[^;]+; Path=\/; HttpOnly; SameSite=Strict/);
  const cookie = done.cookie!.split(';')[0];

  const me = await fetch(base + '/api/me', { headers: { cookie } });
  assert.equal(me.status, 200);
  assert.equal(((await me.json()) as { user: { username: string } }).user.username, 'alice');

  await post('/api/logout', {}, { cookie });
  assert.equal((await fetch(base + '/api/me', { headers: { cookie } })).status, 401);
});

test('a created attempt without a code is withdrawn and the sign-in fails', async () => {
  ezkey.challenge = null;
  const start = await post('/api/login', { username: 'alice' });
  assert.equal(start.status, 500);
  assert.deepEqual(ezkey.calls, ['create:alice@ezkey', 'cancel:41']);
});

test('an invalid issuer deadline cannot become a fresh local sign-in window', async () => {
  ezkey.createExpiresAt = 'not-a-date';
  const start = await post('/api/login', { username: 'alice' });
  assert.equal(start.status, 500);
  assert.deepEqual(ezkey.calls, ['create:alice@ezkey', 'cancel:41']);
  assert.equal(start.body.loginId, undefined);
});

test('the session token is stored hashed, never in clear', async () => {
  const start = await post('/api/login', { username: 'alice' });
  ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
  const done = await post(`/api/login/${start.body.loginId}/wait`);
  const token = done.cookie!.split(';')[0].split('=')[1];
  assert.equal(db.findSession(token), null);
});

test('unknown or disabled app user never reaches Ezkey', async () => {
  const unknown = await post('/api/login', { username: 'mallory' });
  assert.deepEqual([unknown.status, unknown.body.error], [403, 'account-unavailable']);
  db.setUserActive('alice', false);
  const disabled = await post('/api/login', { username: 'alice' });
  assert.deepEqual([disabled.status, disabled.body.error], [403, 'account-unavailable']);
  assert.deepEqual(ezkey.calls, []);
});

test('refused, invalid and expired outcomes are reported without a session', async () => {
  for (const [status, state] of [['REJECTED', 'refused'], ['INVALID', 'invalid'], ['EXPIRED', 'expired']] as const) {
    const start = await post('/api/login', { username: 'alice' });
    ezkey.waitResults.push({ status, completed: true, timeoutReached: false });
    const done = await post(`/api/login/${start.body.loginId}/wait`);
    assert.equal(done.body.state, state);
    assert.equal(done.cookie, null);
    // A finished login cannot be waited on again.
    assert.equal((await post(`/api/login/${start.body.loginId}/wait`)).body.error, 'login-not-found');
  }
});

test('pending reports whether the device opened the request', async () => {
  const start = await post('/api/login', { username: 'alice' });
  ezkey.waitResults.push({ status: 'READ', completed: false, timeoutReached: true });
  assert.deepEqual((await post(`/api/login/${start.body.loginId}/wait`)).body, { state: 'pending', read: true });
});

test('cancel withdraws the attempt in Ezkey', async () => {
  const start = await post('/api/login', { username: 'alice' });
  assert.equal((await post(`/api/login/${start.body.loginId}/cancel`)).body.state, 'cancelled');
  assert.deepEqual(ezkey.calls, ['create:alice@ezkey', 'cancel:41']);
});

test('user disabled while approving: the application still refuses', async () => {
  const start = await post('/api/login', { username: 'alice' });
  db.setUserActive('alice', false);
  ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
  const done = await post(`/api/login/${start.body.loginId}/wait`);
  assert.deepEqual([done.status, done.body.error, done.cookie], [403, 'account-unavailable', null]);
});

test('Ezkey errors map to stable codes', async () => {
  const cases: Array<[EzkeyIntegrationError, number, string]> = [
    [new EzkeyIntegrationError('x', 0), 503, 'service-unavailable'],
    [new EzkeyIntegrationError('x', 401), 503, 'configuration-error'],
    [new EzkeyIntegrationError('x', 403), 403, 'enrollment-other-integration'],
    [new EzkeyIntegrationError('x', 400), 409, 'enrollment-unavailable'],
    [new EzkeyIntegrationError('x', 404), 409, 'enrollment-unavailable'],
    [new EzkeyIntegrationError('x', 422), 409, 'enrollment-unavailable'],
    [new EzkeyIntegrationError('x', 409, 'https://ezkey.io/problems/auth-attempt-pending-exists'), 409, 'attempt-pending'],
    [new EzkeyIntegrationError('x', 409, 'https://ezkey.io/problems/auth-attempt-creation-cooldown'), 409, 'cooldown'],
    [new EzkeyIntegrationError('x', 429), 429, 'rate-limited'],
    [new EzkeyIntegrationError('x', 500), 503, 'service-unavailable'],
  ];
  for (const [error, status, code] of cases) {
    ezkey.createError = error;
    const res = await post('/api/login', { username: 'alice' });
    assert.deepEqual([res.status, res.body.error], [status, code], `HTTP ${error.status} ${error.problemType ?? ''}`);
  }
});

test('blank, non-string, and oversized usernames never reach Ezkey', async () => {
  const blank = await post('/api/login', { username: '   ' });
  const number = await post('/api/login', { username: 12 });
  const longName = await post('/api/login', { username: 'a'.repeat(129) });
  assert.deepEqual([blank.status, blank.body.error], [400, 'invalid-request']);
  assert.deepEqual([number.status, number.body.error], [400, 'invalid-request']);
  assert.deepEqual([longName.status, longName.body.error], [400, 'invalid-request']);
  assert.deepEqual(ezkey.calls, []);
});

test('a failed wait drops the pending login and opens no session', async () => {
  const start = await post('/api/login', { username: 'alice' });
  ezkey.waitError = new EzkeyIntegrationError('down', 0);
  const done = await post(`/api/login/${start.body.loginId}/wait`);
  assert.deepEqual([done.status, done.body.error, done.cookie], [503, 'service-unavailable', null]);
  assert.equal((await post(`/api/login/${start.body.loginId}/wait`)).body.error, 'login-not-found');
});

test('cancel still ends the login when Ezkey refuses the cancel', async () => {
  const start = await post('/api/login', { username: 'alice' });
  ezkey.cancelError = new EzkeyIntegrationError('gone', 409);
  const done = await post(`/api/login/${start.body.loginId}/cancel`);
  assert.deepEqual([done.status, done.body.state], [200, 'cancelled']);
  assert.equal((await post(`/api/login/${start.body.loginId}/wait`)).body.error, 'login-not-found');
});

test('a still-pending Ezkey result expires once the app clock is past the attempt', async () => {
  ezkey.createExpiresAt = new Date(Date.now() - 10_000).toISOString();
  const start = await post('/api/login', { username: 'alice' });
  ezkey.waitResults.push({ status: 'PENDING', completed: false, timeoutReached: true });
  const done = await post(`/api/login/${start.body.loginId}/wait`);
  assert.equal(done.body.state, 'expired');
  assert.equal(done.cookie, null);
  assert.equal((await post(`/api/login/${start.body.loginId}/wait`)).body.error, 'login-not-found');
});

test('not configured: refused before any call', async () => {
  const flow = new LoginFlow(db, null, 60);
  await assert.rejects(flow.start('alice', async () => assert.fail(), 'nonce'), /not-configured/);
});

test('unsafe requests must be same-origin JSON', async () => {
  const form = await fetch(base + '/api/login', { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: 'username=alice' });
  assert.equal(form.status, 403);
  const crossOrigin = await post('/api/login', { username: 'alice' }, { Origin: 'https://evil.example' });
  assert.equal(crossOrigin.status, 403);
  assert.deepEqual(ezkey.calls, []);
});

test('security headers are set on API responses', async () => {
  const res = await fetch(base + '/api/info');
  assert.match(res.headers.get('content-security-policy') ?? '', /frame-ancestors 'none'/);
  assert.equal(res.headers.get('x-content-type-options'), 'nosniff');
  assert.equal(res.headers.get('cache-control'), 'no-store');
});

test('a forged session cookie is ignored', async () => {
  const res = await fetch(base + '/api/me', { headers: { cookie: 'demo_login_session=forged-token' } });
  assert.equal(res.status, 401);
});

test('static files: the shell at /, real files only, 404 otherwise', async () => {
  const { mkdtempSync, writeFileSync, mkdirSync } = await import('node:fs');
  const { tmpdir } = await import('node:os');
  const { join } = await import('node:path');
  const dir = mkdtempSync(join(tmpdir(), 'demo-login-web-'));
  writeFileSync(join(dir, 'index.html'), '<!doctype html><title>shell</title>');
  mkdirSync(join(dir, 'assets'));
  writeFileSync(join(dir, 'assets', 'app.js'), 'console.log(1)');
  const staticServer = createServer(createHandler({ ...config, staticDir: dir }, db, new LoginFlow(db, ezkey, 60)));
  await new Promise<void>((r) => staticServer.listen(0, '127.0.0.1', r));
  const url = `http://127.0.0.1:${(staticServer.address() as AddressInfo).port}`;
  try {
    assert.equal((await fetch(url + '/')).status, 200);
    const asset = await fetch(url + '/assets/app.js');
    assert.equal(asset.status, 200);
    assert.match(asset.headers.get('cache-control') ?? '', /immutable/);
    for (const path of ['/actuator/health', '/monitoring', '/../package.json', '/%2e%2e/package.json', '/%E0%A4%A']) {
      assert.equal((await fetch(url + path)).status, 404, path);
    }
  } finally {
    await new Promise((r) => staticServer.close(r));
  }
});

// --- QR sign-in fluid path: QR next to the code, known-browser cookie (TB-2026-12-17, slice 2) ---

const KNOWN = '__Host-ezkey_known_browser';

async function withSecureServer<T>(run: (base: string) => Promise<T>): Promise<T> {
  const secure = createServer(createHandler({ ...config, cookieSecure: true }, db, new LoginFlow(db, ezkey, 60)));
  await new Promise<void>((r) => secure.listen(0, '127.0.0.1', r));
  try {
    return await run(`http://127.0.0.1:${(secure.address() as AddressInfo).port}`);
  } finally {
    await new Promise((r) => secure.close(r));
  }
}

async function postTo(url: string, path: string, body: unknown = {}, headers: Record<string, string> = {}) {
  const res = await fetch(url + path, { method: 'POST', headers: { 'Content-Type': 'application/json', ...headers }, body: JSON.stringify(body) });
  return { status: res.status, body: (await res.json()) as Record<string, unknown>, cookies: res.headers.getSetCookie() };
}

async function approve(url: string, headers: Record<string, string> = {}) {
  const start = await postTo(url, '/api/login', { username: 'alice' }, headers);
  ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
  // The browser that started the login carries the flow cookie it was given.
  const flow = start.cookies.find((c) => c.includes('demo_login_flow_'))?.split(';')[0];
  const waitHeaders = { ...headers, cookie: [headers.cookie, flow].filter(Boolean).join('; ') };
  return { start, done: await postTo(url, `/api/login/${start.body.loginId}/wait`, {}, waitHeaders) };
}

test('the QR comes back as an image next to the code; the code stays', async () => {
  const start = await post('/api/login', { username: 'alice' });
  assert.equal(start.body.challengeCode, 42);
  assert.match(String(start.body.qrImage), /^data:image\/svg\+xml;base64,/);
  assert.equal(JSON.stringify(start.body).includes('EZKA2'), false, 'the raw payload never goes to the browser');
});

test('an older Ezkey (no QR) or an odd SVG gives no image, the sign-in still works', async () => {
  ezkey.qrSvg = null;
  assert.equal((await post('/api/login', { username: 'alice' })).body.qrImage, null);
  ezkey.qrSvg = 'not an svg';
  assert.equal((await post('/api/login', { username: 'alice' })).body.qrImage, null);
  ezkey.qrSvg = '<svg>' + 'x'.repeat(70_000) + '</svg>';
  assert.equal((await post('/api/login', { username: 'alice' })).body.qrImage, null);
});

test('without HTTPS no known-browser cookie is set and knownBrowser is never sent', async () => {
  const { done } = await approve(base);
  assert.equal(done.cookies.some((c) => c.startsWith(KNOWN)), false);
  await post('/api/login', { username: 'alice' });
  assert.equal(ezkey.createOptions.every((o) => o.knownBrowser === undefined), true);
});

test('known browser: approved sign-in sets the cookie, the next create says knownBrowser, another browser does not', async () => {
  await withSecureServer(async (url) => {
    const first = await approve(url);
    assert.equal(ezkey.createOptions[0].knownBrowser, undefined, 'a new browser is not known');
    const cookie = first.done.cookies.find((c) => c.startsWith(KNOWN));
    assert.match(cookie ?? '', /^__Host-ezkey_known_browser=[A-Za-z0-9_-]{43}; Path=\/; Secure; HttpOnly; SameSite=Strict; Max-Age=\d+$/);
    assert.ok(first.done.cookies.some((c) => c.startsWith('demo_login_session=')), 'the session cookie is still set');
    const known = cookie!.split(';')[0];

    await postTo(url, '/api/login', { username: 'alice' }, { cookie: known });
    assert.equal(ezkey.createOptions[1].knownBrowser, true);

    // The same cookie on an attempt for another username is not known for that username.
    db.addUser('bob', 'Bob', 'bob@ezkey');
    await postTo(url, '/api/login', { username: 'bob' }, { cookie: known });
    assert.equal(ezkey.createOptions[2].knownBrowser, undefined);

    // A browser without the cookie is not known.
    await postTo(url, '/api/login', { username: 'alice' });
    assert.equal(ezkey.createOptions[3].knownBrowser, undefined);
  });
});

test('a refused or expired sign-in never makes the browser known', async () => {
  await withSecureServer(async (url) => {
    const start = await postTo(url, '/api/login', { username: 'alice' });
    ezkey.waitResults.push({ status: 'REJECTED', completed: true, timeoutReached: false });
    const done = await finishLogin(url, start);
    assert.equal(done.body.state, 'refused');
    assert.equal(done.cookies.some((c) => c.startsWith(KNOWN)), false);
  });
});

test('a browser that did not start the login (stolen loginId) gets neither a session nor trust', async () => {
  await withSecureServer(async (url) => {
    const start = await postTo(url, '/api/login', { username: 'alice' });
    ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
    const done = await postTo(url, '/api/login/' + start.body.loginId + '/wait');
    assert.equal(done.status, 404);
    assert.deepEqual(done.cookies.filter(c => !c.includes('Max-Age=0')), []);
    assert.equal((await finishLogin(url, start)).body.state, 'approved');
  });
});

test('a planted cookie value is not adopted as the known-browser value', async () => {
  await withSecureServer(async (url) => {
    const planted = `${KNOWN}=${'P'.repeat(43)}`;
    const { done } = await approve(url, { cookie: planted });
    const set = done.cookies.find((c) => c.startsWith(KNOWN))!;
    assert.equal(set.includes('P'.repeat(43)), false);
  });
});

test('"Forget all browsers" needs a session, revokes this account and preserves the shared cookie', async () => {
  await withSecureServer(async (url) => {
    assert.equal((await postTo(url, '/api/browsers/forget-all')).status, 401);

    const first = await approve(url);
    const known = first.done.cookies.find((c) => c.startsWith(KNOWN))!.split(';')[0];
    const session = first.done.cookies.find((c) => c.startsWith('demo_login_session='))!.split(';')[0];
    // A second browser (an attacker's) is known too.
    const second = await approve(url);
    const other = second.done.cookies.find((c) => c.startsWith(KNOWN))!.split(';')[0];

    const out = await postTo(url, '/api/browsers/forget-all', {}, { cookie: `${session}; ${known}` });
    assert.equal(out.body.state, 'forgotten');
    // The attacker's session (second approval) is ended too; the caller's own session stays.
    const otherSession = second.done.cookies.find((c) => c.startsWith('demo_login_session='))!.split(';')[0];
    assert.equal((await fetch(url + '/api/me', { headers: { cookie: otherSession } })).status, 401);
    assert.equal((await fetch(url + '/api/me', { headers: { cookie: session } })).status, 200);
    assert.deepEqual(out.cookies, []);

    for (const cookie of [known, other]) {
      await postTo(url, '/api/login', { username: 'alice' }, { cookie });
      assert.equal(ezkey.createOptions.at(-1)!.knownBrowser, undefined, 'every browser is forgotten, not only this one');
    }
  });
});

test('an inconclusive lookup at start permits explicit login without new trust', async () => {
  await withSecureServer(async (url) => {
    const first = await approve(url);
    const known = first.done.cookies.find((c) => c.startsWith(KNOWN))!.split(';')[0];
    const original = db.findKnownBrowser.bind(db);
    db.findKnownBrowser = () => {
      throw new Error('db down');
    };
    try {
      const start = await postTo(url, '/api/login', { username: 'alice' }, { cookie: known });
      assert.equal(start.status, 200);
      assert.equal(ezkey.createOptions.at(-1)!.knownBrowser, undefined);
      ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
      const done = await finishLogin(url, start, known);
      assert.equal(done.cookies.some((c) => c.startsWith(KNOWN)), false);
      assert.equal(done.body.state, 'approved');
    } finally {
      db.findKnownBrowser = original;
    }
  });
});

test('never logged: the QR payload, the SVG and the known-browser cookie value stay out of the logs', async () => {
  const lines: string[] = [];
  const out = console.log;
  const err = console.error;
  console.log = (...a: unknown[]) => void lines.push(a.join(' '));
  console.error = (...a: unknown[]) => void lines.push(a.join(' '));
  try {
    await withSecureServer(async (url) => {
      const first = await approve(url);
      const value = first.done.cookies.find((c) => c.startsWith(KNOWN))!.split(';')[0].split('=')[1];
      await postTo(url, '/api/login', { username: 'alice' }, { cookie: `${KNOWN}=${value}` });
      const joined = lines.join('\n');
      assert.ok(joined.includes('login_started'), 'the flow did log');
      for (const secret of ['EZKA2', 'AAECAwQFBgcICQoLDA0ODw', '<svg', value]) {
        assert.equal(joined.includes(secret), false, `logs must not contain ${secret}`);
      }
    });
  } finally {
    console.log = out;
    console.error = err;
  }
});

function finishLogin(url: string, start: Awaited<ReturnType<typeof postTo>>, browser?: string) {
  const flow = start.cookies.find(c => c.includes('demo_login_flow_'))!.split(';')[0];
  return postTo(url, '/api/login/' + start.body.loginId + '/wait', {}, { cookie: [browser, flow].filter(Boolean).join('; ') });
}

test('recycling the account between lookup and browser capture cannot mix two identities', async t => {
  await withSecureServer(async url => {
    const original = db.findUser('alice')!;
    const generation = db.loginGeneration.bind(db);
    // Simulate the CLI committing between the two reads. SQLite reuses the last row id.
    const capture = t.mock.method(db, 'loginGeneration', (username: string) => {
      db.removeUser(username);
      db.addUser(username, null, 'replacement@ezkey');
      return generation(username);
    }, { times: 1 });
    const attempt = await postTo(url, '/api/login', { username: 'ALICE' });
    assert.equal(capture.mock.callCount(), 1);
    assert.equal(db.findUser('alice')!.id, original.id);
    assert.deepEqual([attempt.status, attempt.body.error], [403, 'account-unavailable']);
    assert.deepEqual(ezkey.calls, []);
    assert.deepEqual(attempt.cookies, []);
    assert.equal((await approve(url)).done.body.state, 'approved');
    assert.equal(ezkey.calls[0], 'create:replacement@ezkey');
  });
});

test('a recreated account cannot inherit a pending approval even when SQLite reuses its id', async () => {
  await withSecureServer(async url => {
    const original = db.findUser('alice')!;
    const start = await postTo(url, '/api/login', { username: original.username });
    db.removeUser(original.username);
    const replacement = db.addUser(original.username, null, 'replacement@ezkey');
    assert.equal(replacement.id, original.id);
    ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
    const done = await finishLogin(url, start);
    assert.equal(done.status, 409);
    assert.equal(done.cookies.some(c => !c.includes('Max-Age=0')), false);
    assert.equal(db.deleteSessionsForUser(replacement.id), 0);
    assert.equal(db.findUser('alice')!.lastLoginAt, null);
  });
});

for (const phase of ['before poll', 'during wait', 'before consumption'] as const) {
  test('late ACCEPTED cannot issue a session or renew browser trust: ' + phase, async t => {
    const origin = Date.parse('2026-12-18T12:00:00Z');
    t.mock.timers.enable({ apis: ['Date'], now: origin });
    await withSecureServer(async url => {
      const first = await approve(url);
      const known = first.done.cookies.find(c => c.startsWith(KNOWN))!.split(';')[0];
      const hash = hashToken(known.split('=')[1]);
      const prior = db.findKnownBrowser(hash, 'alice');
      const user = db.findUser('alice')!;
      assert.equal(db.deleteSessionsForUser(user.id), 1);
      const start = await postTo(url, '/api/login', { username: 'alice' }, { cookie: known });
      assert.equal(ezkey.createOptions.at(-1)!.knownBrowser, true);
      const deadline = Date.parse(String(start.body.expiresAt));
      t.mock.timers.setTime(deadline - 1);
      const expire = () => t.mock.timers.setTime(deadline);
      if (phase === 'before poll') expire();
      if (phase === 'before consumption') {
        // Time spent preparing Web Crypto or waiting for the SQLite write lock counts too.
        const transact = db.transaction.bind(db);
        t.mock.method(db, 'transaction', <T>(work: () => T) => transact(() => {
          expire();
          return work();
        }), { times: 1 });
      }
      const wait = t.mock.method(ezkey, 'waitForAuthAttempt', async () => {
        if (phase === 'during wait') expire();
        return { status: 'ACCEPTED' as const, completed: true, timeoutReached: false };
      });
      const done = await finishLogin(url, start, known);
      assert.deepEqual([done.status, done.body.state], [200, 'expired']);
      assert.equal(wait.mock.callCount(), phase === 'before poll' ? 0 : 1);
      assert.equal(done.cookies.some(c => !c.includes('Max-Age=0')), false);
      assert.equal(db.deleteSessionsForUser(user.id), 0);
      assert.deepEqual(db.findKnownBrowser(hash, 'alice'), prior);
      assert.equal(db.findUser('alice')!.lastLoginAt, user.lastLoginAt);
      assert.equal((await finishLogin(url, start, known)).status, 404);
    });
  });
}

test('a delayed first approval cannot establish a new browser association', async t => {
  t.mock.timers.enable({ apis: ['Date'], now: Date.parse('2026-12-18T12:00:00Z') });
  await withSecureServer(async url => {
    const start = await postTo(url, '/api/login', { username: 'alice' });
    const insert = t.mock.method(db, 'insertKnownBrowser');
    ezkey.waitForAuthAttempt = async () => {
      t.mock.timers.setTime(Date.parse(String(start.body.expiresAt)) + 60_000);
      return { status: 'ACCEPTED', completed: true, timeoutReached: false };
    };
    const done = await finishLogin(url, start);
    assert.equal(done.body.state, 'expired');
    assert.equal(insert.mock.callCount(), 0);
    assert.equal(done.cookies.some(c => !c.includes('Max-Age=0')), false);
    assert.equal(db.deleteSessionsForUser(db.findUser('alice')!.id), 0);
  });
});

test('an explicit approval one millisecond before the deadline can still open a session', async t => {
  t.mock.timers.enable({ apis: ['Date'], now: Date.parse('2026-12-18T12:00:00Z') });
  await withSecureServer(async url => {
    const start = await postTo(url, '/api/login', { username: 'alice' });
    t.mock.timers.setTime(Date.parse(String(start.body.expiresAt)) - 1);
    ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
    const done = await finishLogin(url, start);
    assert.equal(done.body.state, 'approved');
    assert.ok(done.cookies.some(c => c.startsWith(KNOWN)));
    assert.ok(done.cookies.some(c => c.startsWith('demo_login_session=')));
  });
});

test('revocation blocks outstanding known and explicit approvals and preserves a second user', async () => {
  await withSecureServer(async url => {
    const first = await approve(url);
    const known = first.done.cookies.find(c => c.startsWith(KNOWN))!.split(';')[0];
    const session = first.done.cookies.find(c => c.startsWith('demo_login_session='))!.split(';')[0];
    db.addUser('bob', 'Bob', 'bob@ezkey');
    const bob = await postTo(url, '/api/login', { username: 'bob' }, { cookie: known });
    ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
    assert.equal((await finishLogin(url, bob, known)).body.state, 'approved');
    const pending = await postTo(url, '/api/login', { username: 'alice' }, { cookie: known });
    assert.equal(ezkey.createOptions.at(-1)!.knownBrowser, true);
    const explicit = await postTo(url, '/api/login', { username: 'alice' });
    await postTo(url, '/api/browsers/forget-all', {}, { cookie: session });
    for (const start of [pending, explicit]) {
      ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
      const done = await finishLogin(url, start, start === pending ? known : undefined);
      assert.equal(done.body.error, 'login-not-found');
      assert.deepEqual(done.cookies.filter(c => !c.includes('Max-Age=0')), []);
    }
    await postTo(url, '/api/login', { username: 'bob' }, { cookie: known });
    assert.equal(ezkey.createOptions.at(-1)!.knownBrowser, true);
    assert.equal((await approve(url, { cookie: known })).done.body.state, 'approved');
    assert.equal(ezkey.createOptions.at(-1)!.knownBrowser, undefined);
  });
});

test('changed cookie and rollback of a failed session write', async () => {
  await withSecureServer(async url => {
    const first = await approve(url);
    const known = first.done.cookies.find(c => c.startsWith(KNOWN))!.split(';')[0];
    const start = await postTo(url, '/api/login', { username: 'alice' }, { cookie: known });
    ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
    const changed = await finishLogin(url, start);
    assert.equal(changed.body.error, 'login-not-found');
    assert.deepEqual(changed.cookies.filter(c => !c.includes('Max-Age=0')), []);
    const create = db.createSession.bind(db);
    const insert = db.insertKnownBrowser.bind(db);
    let attemptedHash = '';
    db.insertKnownBrowser = (hash, user, now) => { attemptedHash = hash; return insert(hash, user, now); };
    db.createSession = () => { throw new Error('simulated write failure'); };
    try {
      const { done } = await approve(url);
      assert.equal(done.status, 500);
      assert.deepEqual(done.cookies.filter(c => !c.includes('Max-Age=0')), []);
      assert.ok(attemptedHash);
      assert.equal(db.hasKnownBrowserHash(attemptedHash), false);
    } finally {
      db.createSession = create;
      db.insertKnownBrowser = insert;
    }
  });
});

test('the local HTTP demo binds the login but never establishes trust', async () => {
  const start = await postTo(base, '/api/login', { username: 'alice' });
  const path = '/api/login/' + start.body.loginId;
  assert.equal((await postTo(base, path + '/wait')).status, 404);
  assert.equal((await postTo(base, path + '/cancel')).status, 404);
  assert.deepEqual(ezkey.calls, ['create:alice@ezkey']);
});

for (const action of ['complete', 'cancel', 'revoke'] as const) {
  test('two blocked waiters vs ' + action + ' create at most one session and one association', async () => {
    await withSecureServer(async url => {
      const owner = await approve(url);
      const session = owner.done.cookies.find(c => c.startsWith('demo_login_session='))!.split(';')[0];
      const initial = owner.done.cookies.find(c => c.startsWith(KNOWN))!.split(';')[0];
      const start = await postTo(url, '/api/login', { username: 'alice' });
      const cookie = start.cookies[0].split(';')[0];
      let reached!: () => void;
      const blocked = new Promise<void>(resolve => { reached = resolve; });
      let release!: (answer: AuthAttemptWaitResult) => void;
      const answer = new Promise<AuthAttemptWaitResult>(resolve => { release = resolve; });
      let entered = 0;
      ezkey.waitForAuthAttempt = async () => {
        if (++entered === 2) reached();
        return answer;
      };
      const completions = Promise.all([finishLogin(url, start), finishLogin(url, start)]);
      await blocked;
      if (action === 'cancel') {
        const cancelled = await postTo(url, '/api/login/' + start.body.loginId + '/cancel', {}, { cookie });
        assert.equal(cancelled.body.state, 'cancelled');
      } else if (action === 'revoke') {
        await postTo(url, '/api/browsers/forget-all', {}, { cookie: session });
      }
      release({ status: 'ACCEPTED', completed: true, timeoutReached: false });
      const both = await completions;
      const successes = both.filter(reply => reply.body.state === 'approved');
      assert.equal(successes.length, action === 'complete' ? 1 : 0);
      const others = both.filter(reply => reply.body.state !== 'approved');
      assert.ok(others.every(reply => reply.body.error === 'login-not-found'));
      assert.ok(others.every(reply => reply.cookies.every(c => c.includes('Max-Age=0'))));
      assert.equal(db.deleteSessionsForUser(db.findUser('alice')!.id, hashToken(session.split('=')[1])), successes.length);
      assert.equal(db.hasKnownBrowserHash(hashToken(initial.split('=')[1])), action !== 'revoke');
      for (const done of successes) {
        const known = done.cookies.find(c => c.startsWith(KNOWN))!.split(';')[0];
        assert.ok(db.findKnownBrowser(hashToken(known.split('=')[1]), 'alice'));
        assert.ok(done.cookies.some(c => c.startsWith('__Host-demo_login_flow_') && c.includes('Max-Age=0')));
      }
    });
  });
}

test('upgrade forgets unversioned trust exactly once and never transfers it to a recycled username', () => {
  const directory = mkdtempSync(join(tmpdir(), 'ezkey-demo-upgrade-'));
  const file = join(directory, 'demo.sqlite');
  try {
    const prior = new DatabaseSync(file);
    prior.exec(`CREATE TABLE known_browsers (
      browser_hash TEXT NOT NULL, username TEXT NOT NULL COLLATE NOCASE,
      created_at INTEGER NOT NULL, last_used_at INTEGER NOT NULL,
      PRIMARY KEY(browser_hash,username));
      INSERT INTO known_browsers VALUES ('legacy','alice',1,1);`);
    prior.close();
    const upgraded = new DemoLoginDb(file);
    assert.equal(upgraded.hasKnownBrowserHash('legacy'), false);
    upgraded.addUser('alice', null, 'alice1');
    const generation = upgraded.loginGeneration('alice');
    upgraded.insertKnownBrowser('current', 'alice', Date.now());
    upgraded.close();
    const reopened = new DemoLoginDb(file);
    assert.equal(reopened.hasKnownBrowserHash('current'), true);
    assert.equal(reopened.loginGeneration('alice'), generation);
    reopened.removeUser('alice');
    reopened.addUser('alice', null, 'alice2');
    assert.notEqual(reopened.loginGeneration('alice'), generation);
    assert.equal(reopened.hasKnownBrowserHash('current'), false);
    reopened.close();
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
});

for (const days of [30, 90]) {
  test('a known approval crossing day ' + days + ' issues no session or association refresh', async t => {
    const day = 86_400_000;
    const origin = Date.parse('2026-10-01T00:00:00Z');
    t.mock.timers.enable({ apis: ['Date'], now: origin });
    await withSecureServer(async url => {
      const first = await approve(url);
      const known = first.done.cookies.find(c => c.startsWith(KNOWN))!.split(';')[0];
      const hash = hashToken(known.split('=')[1]);
      // Keep the idle window open while reaching the absolute deadline.
      if (days === 90) {
        for (const offset of [25, 50, 75]) {
          t.mock.timers.setTime(origin + offset * day);
          assert.equal((await approve(url, { cookie: known })).done.body.state, 'approved');
        }
      }
      db.deleteExpiredSessions();
      const prior = db.findKnownBrowser(hash, 'alice');
      assert.equal(prior?.createdAt, origin);
      t.mock.timers.setTime(origin + days * day - 1000);
      db.deleteExpiredSessions();
      const pending = await postTo(url, '/api/login', { username: 'alice' }, { cookie: known });
      assert.equal(ezkey.createOptions.at(-1)!.knownBrowser, true);
      t.mock.timers.setTime(origin + days * day);
      ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
      const done = await finishLogin(url, pending, known);
      assert.equal(done.status, 409);
      assert.deepEqual(done.cookies.filter(c => !c.includes('Max-Age=0')), []);
      assert.deepEqual(db.findKnownBrowser(hash, 'alice'), prior);
      assert.equal(db.deleteSessionsForUser(db.findUser('alice')!.id), 0);
      const retry = await approve(url, { cookie: known });
      assert.equal(ezkey.createOptions.at(-1)!.knownBrowser, undefined);
      assert.equal(retry.done.body.state, 'approved');
      assert.equal(db.findKnownBrowser(hash, 'alice')?.createdAt, origin + days * day);
    });
  });
}
