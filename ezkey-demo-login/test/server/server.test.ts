// Back-end tests: the real HTTP handler and database, with a fake Ezkey Integration API client.
import { test, beforeEach, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { EzkeyIntegrationError, type AuthAttemptWaitResult } from 'ezkey-javascript-sdk';
import type { DemoLoginConfig } from '../../src/server/config.ts';
import { DemoLoginDb } from '../../src/server/db.ts';
import { createHandler } from '../../src/server/http.ts';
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
  qrPayload: string | null = 'EZKA1|3|7|SELECTORSELECTORSELECT|http://auth.test';
  qrSvg: string | null = '<svg xmlns="http://www.w3.org/2000/svg"><rect width="1" height="1"/></svg>';
  createError: unknown = null;
  waitError: unknown = null;
  cancelError: unknown = null;
  /** When set, the created attempt is already expired on the app clock. */
  createExpiresAt: string | null = null;
  challenge: number | null = 7;
  waitResults: AuthAttemptWaitResult[] = [];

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

async function post(path: string, body: unknown = {}, headers: Record<string, string> = {}) {
  const res = await fetch(base + path, { method: 'POST', headers: { 'Content-Type': 'application/json', ...headers }, body: JSON.stringify(body) });
  return { status: res.status, body: (await res.json()) as Record<string, unknown>, cookie: res.headers.get('set-cookie') };
}

test('approved: maps the app user to its Ezkey id, opens a session, /api/me works, logout ends it', async () => {
  const start = await post('/api/login', { username: ' Alice ' });
  assert.equal(start.status, 200);
  assert.equal(start.body.challengeCode, 7);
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
  await assert.rejects(flow.start('alice'), /not-configured/);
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
  const flow = start.cookies.find((c) => c.startsWith('__Host-demo_login_flow='))?.split(';')[0];
  const waitHeaders = { ...headers, cookie: [headers.cookie, flow].filter(Boolean).join('; ') };
  return { start, done: await postTo(url, `/api/login/${start.body.loginId}/wait`, {}, waitHeaders) };
}

test('the QR comes back as an image next to the code; the code stays', async () => {
  const start = await post('/api/login', { username: 'alice' });
  assert.equal(start.body.challengeCode, 7);
  assert.match(String(start.body.qrImage), /^data:image\/svg\+xml;base64,/);
  assert.equal(JSON.stringify(start.body).includes('EZKA1'), false, 'the raw payload never goes to the browser');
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
    const done = await postTo(url, `/api/login/${start.body.loginId}/wait`);
    assert.equal(done.cookies.some((c) => c.startsWith(KNOWN)), false);
  });
});

test('a browser that did not start the login (stolen loginId) gets the session but never becomes known', async () => {
  await withSecureServer(async (url) => {
    const start = await postTo(url, '/api/login', { username: 'alice' });
    ezkey.waitResults.push({ status: 'ACCEPTED', completed: true, timeoutReached: false });
    const done = await postTo(url, `/api/login/${start.body.loginId}/wait`); // no flow cookie
    assert.equal(done.body.state, 'approved');
    assert.equal(done.cookies.some((c) => c.startsWith(KNOWN)), false);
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

test('"Forget all browsers" needs a session, empties the store and clears the cookie', async () => {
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
    assert.ok(out.cookies.some((c) => c.startsWith(KNOWN) && c.includes('Max-Age=0')));

    for (const cookie of [known, other]) {
      await postTo(url, '/api/login', { username: 'alice' }, { cookie });
      assert.equal(ezkey.createOptions.at(-1)!.knownBrowser, undefined, 'every browser is forgotten, not only this one');
    }
  });
});

test('a failing known-browser store never blocks the sign-in (fail-open)', async () => {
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
      const done = await postTo(url, `/api/login/${start.body.loginId}/wait`, {}, { cookie: known });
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
      for (const secret of ['EZKA1', 'SELECTORSELECTORSELECT', '<svg', value]) {
        assert.equal(joined.includes(secret), false, `logs must not contain ${secret}`);
      }
    });
  } finally {
    console.log = out;
    console.error = err;
  }
});
