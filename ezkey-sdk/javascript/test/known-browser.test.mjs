// Unit tests for the known-browser helpers (run after `npm run build`: `npm test`).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const {
  KNOWN_BROWSER_COOKIE, KNOWN_BROWSER_IDLE_MS, KNOWN_BROWSER_MAX_AGE_MS,
  readKnownBrowser, beginBrowserLogin, prepareBrowserLogin, BrowserLoginInvalidated, forgetAllBrowsers,
} = require('../dist/src/index.js');

const DAY = 24 * 3600 * 1000;

class MemoryStore {
  rows = new Map(); // `${hash}|${username}` -> record
  versions = new Map();
  generation(u) { return this.versions.get(u) ?? 'initial'; }
  failing = false;
  key(h, u) { return `${h}|${u}`; }
  find(h, u) { if (this.failing) throw new Error('db down'); return this.rows.get(this.key(h, u)) ?? null; }
  insert(h, u, now) {
    if (this.rows.has(this.key(h, u))) return false;
    this.rows.set(this.key(h, u), { createdAt: now, lastUsedAt: now });
    return true;
  }
  touch(h, u, now) {
    const r = this.rows.get(this.key(h, u));
    if (!r) return false;
    r.lastUsedAt = now;
    return true;
  }
  hasHash(h) { for (const k of this.rows.keys()) if (k.startsWith(h + '|')) return true; return false; }
  remove(h, u) { return this.rows.delete(this.key(h, u)); }
  removeAllForUsername(u) {
    this.versions.set(u, this.generation(u) + 1);
    for (const k of [...this.rows.keys()]) if (k.endsWith('|' + u)) this.rows.delete(k);
    return true;
  }
}

// Model a full fresh attempt, including explicit approval when not known.
async function rememberBrowser(req, res, username, store, options) {
  const start = await beginBrowserLogin(req, username, store, options);
  const commit = await prepareBrowserLogin(req, start, options);
  const cookie = commit(store);
  if (cookie) res.setHeader('Set-Cookie', [...(res.getHeader('Set-Cookie') ?? []), cookie]);
}

function fakeRes() {
  const headers = {};
  return { headers, getHeader: (n) => headers[n], setHeader: (n, v) => { headers[n] = v; } };
}
const reqWith = (value) => ({ headers: value ? { cookie: `a=b; ${KNOWN_BROWSER_COOKIE}=${value}; c=d` } : {} });
const cookieValue = (res) => /__Host-ezkey_known_browser=([^;]*)/.exec(res.headers['Set-Cookie'].at(-1))[1];
const T0 = 1_800_000_000_000;

test('first approval sets a __Host- cookie with the fixed attributes, and the browser is then known', async () => {
  const store = new MemoryStore();
  const res = fakeRes();
  await rememberBrowser(reqWith(null), res, 'alice', store, { now: () => T0 });
  const cookie = res.headers['Set-Cookie'][0];
  assert.match(cookie, /^__Host-ezkey_known_browser=[A-Za-z0-9_-]{43}; Path=\/; Secure; HttpOnly; SameSite=Strict; Max-Age=7776000$/);
  assert.ok(!cookie.includes('Domain'));
  assert.equal(store.rows.size, 1);
  const [key] = store.rows.keys();
  assert.match(key, /^[0-9a-f]{64}\|alice$/); // only the hash is stored
  assert.ok(!key.includes(cookieValue(res)));
  assert.equal(await readKnownBrowser(reqWith(cookieValue(res)), 'alice', store, { now: () => T0 + DAY }), true);
});

test('known means exactly this username, a valid cookie shape and a live row', async () => {
  const store = new MemoryStore();
  const res = fakeRes();
  await rememberBrowser(reqWith(null), res, 'alice', store, { now: () => T0 });
  const v = cookieValue(res);
  assert.equal(await readKnownBrowser(reqWith(v), 'bob', store, { now: () => T0 }), false);
  assert.equal(await readKnownBrowser(reqWith(null), 'alice', store, { now: () => T0 }), false);
  assert.equal(await readKnownBrowser(reqWith('short'), 'alice', store, { now: () => T0 }), false);
});

test('idle limit: 30 days after the last approval, absolute cap: 90 days after the first, never extended', async () => {
  const store = new MemoryStore();
  const res = fakeRes();
  await rememberBrowser(reqWith(null), res, 'alice', store, { now: () => T0 });
  const v = cookieValue(res);
  // idle limit
  assert.equal(await readKnownBrowser(reqWith(v), 'alice', store, { now: () => T0 + KNOWN_BROWSER_IDLE_MS - 1 }), true);
  assert.equal(await readKnownBrowser(reqWith(v), 'alice', store, { now: () => T0 + KNOWN_BROWSER_IDLE_MS }), false);
  // presenting the cookie refreshed nothing
  assert.equal(store.rows.values().next().value.lastUsedAt, T0);
  // approvals every 20 days keep it alive until the 90-day cap, with the same value and row
  let now = T0;
  for (let i = 0; i < 4; i++) {
    now += 20 * DAY;
    const r = fakeRes();
    await rememberBrowser(reqWith(v), r, 'alice', store, { now: () => now });
    assert.deepEqual(r.headers, {});
    assert.equal(store.rows.size, 1);
  }
  assert.equal(await readKnownBrowser(reqWith(v), 'alice', store, { now: () => T0 + 85 * DAY }), true);
  assert.equal(await readKnownBrowser(reqWith(v), 'alice', store, { now: () => T0 + KNOWN_BROWSER_MAX_AGE_MS }), false);
});

test('an approval near A’s absolute deadline cannot shorten the shared browser cookie for B', async () => {
  const store = new MemoryStore();
  const res = fakeRes();
  await rememberBrowser(reqWith(null), res, 'alice', store, { now: () => T0 });
  const req = reqWith(cookieValue(res));
  for (const d of [20, 40, 60, 80]) {
    await rememberBrowser(req, fakeRes(), 'alice', store, { now: () => T0 + d * DAY });
  }
  const bob = fakeRes();
  await rememberBrowser(req, bob, 'bob', store, { now: () => T0 + 85 * DAY });
  assert.equal(cookieValue(bob), cookieValue(res));
  const later = fakeRes();
  await rememberBrowser(req, later, 'alice', store, { now: () => T0 + 89 * DAY });
  assert.deepEqual(later.headers, {});
  assert.equal(await readKnownBrowser(req, 'alice', store, { now: () => T0 + 90 * DAY }), false);
  assert.equal(await readKnownBrowser(req, 'bob', store, { now: () => T0 + 90 * DAY }), true);
});

test('an expired pair gets a new row, counted from the new explicit approval', async () => {
  const store = new MemoryStore();
  const res = fakeRes();
  await rememberBrowser(reqWith(null), res, 'alice', store, { now: () => T0 });
  const old = cookieValue(res);
  const later = fakeRes();
  await rememberBrowser(reqWith(old), later, 'alice', store, { now: () => T0 + 100 * DAY });
  assert.equal(await readKnownBrowser(reqWith(old), 'alice', store, { now: () => T0 + 101 * DAY }), true);
  assert.equal(store.rows.size, 1);
  assert.match(later.headers['Set-Cookie'][0], /Max-Age=7776000$/);
});

test('one browser, several usernames: one row per pair, the cookie value is shared', async () => {
  const store = new MemoryStore();
  const res = fakeRes();
  await rememberBrowser(reqWith(null), res, 'alice', store, { now: () => T0 });
  const v = cookieValue(res);
  await rememberBrowser(reqWith(v), fakeRes(), 'bob', store, { now: () => T0 });
  assert.equal(store.rows.size, 2);
  assert.equal(await readKnownBrowser(reqWith(v), 'bob', store, { now: () => T0 }), true);
});

test('fail-open for the signal: a store error reads as not known', async () => {
  const store = new MemoryStore();
  const res = fakeRes();
  await rememberBrowser(reqWith(null), res, 'alice', store, { now: () => T0 });
  store.failing = true;
  assert.equal(await readKnownBrowser(reqWith(cookieValue(res)), 'alice', store, { now: () => T0 }), false);
});

test('without HTTPS no cookie is set and no browser is known', async () => {
  const store = new MemoryStore();
  const res = fakeRes();
  await rememberBrowser(reqWith(null), res, 'alice', store, { secure: false });
  assert.deepEqual(res.headers, {});
  assert.equal(store.rows.size, 0);
  assert.equal(await readKnownBrowser(reqWith('A'.repeat(43)), 'alice', store, { secure: false }), false);
});

test('the Set-Cookie of the application is kept', async () => {
  const res = fakeRes();
  res.setHeader('Set-Cookie', ['session=1']);
  await rememberBrowser(reqWith(null), res, 'alice', new MemoryStore(), { now: () => T0 });
  assert.equal(res.headers['Set-Cookie'].length, 2);
  assert.equal(res.headers['Set-Cookie'][0], 'session=1');
});

test('forgetAllBrowsers forgets only that account on every browser', async () => {
  const store = new MemoryStore();
  const a = fakeRes();
  const b = fakeRes();
  await rememberBrowser(reqWith(null), a, 'alice', store, { now: () => T0 });
  await rememberBrowser(reqWith(null), b, 'alice', store, { now: () => T0 });
  await rememberBrowser(reqWith(cookieValue(a)), fakeRes(), 'bob', store, { now: () => T0 });
  assert.equal(store.rows.size, 3);

  forgetAllBrowsers('alice', store);
  assert.equal(store.rows.size, 1);
  assert.equal(await readKnownBrowser(reqWith(cookieValue(a)), 'bob', store, { now: () => T0 }), true);
  assert.equal(await readKnownBrowser(reqWith(cookieValue(b)), 'alice', store, { now: () => T0 }), false);
});

test('a cookie value the store has never seen is not adopted', async () => {
  const store = new MemoryStore();
  const planted = 'P'.repeat(43);
  const res = fakeRes();
  await rememberBrowser(reqWith(planted), res, 'alice', store, { now: () => T0 });
  assert.notEqual(cookieValue(res), planted);
  assert.equal(await readKnownBrowser(reqWith(planted), 'alice', store, { now: () => T0 }), false);
});

for (const boundary of [KNOWN_BROWSER_IDLE_MS, KNOWN_BROWSER_MAX_AGE_MS]) {
  test('a known attempt cannot renew trust at the boundary ' + boundary, async () => {
    const store = new MemoryStore();
    const res = fakeRes();
    await rememberBrowser(reqWith(null), res, 'alice', store, { now: () => T0 });
    const req = reqWith(cookieValue(res));
    const row = [...store.rows.values()][0];
    if (boundary === KNOWN_BROWSER_MAX_AGE_MS) row.lastUsedAt = T0 + 89 * DAY;
    const start = await beginBrowserLogin(req, 'alice', store, { now: () => T0 + boundary - 1 });
    assert.equal(start.knownBrowser, true);
    const before = { ...row };
    const commit = await prepareBrowserLogin(req, start, { now: () => T0 + boundary });
    assert.throws(() => commit(store), BrowserLoginInvalidated);
    assert.deepEqual([...store.rows.values()], [before]);
  });
}

test('revocation also invalidates a pending explicit login with no previous row', async () => {
  const store = new MemoryStore();
  const req = reqWith(null);
  const commit = await prepareBrowserLogin(req, await beginBrowserLogin(req, 'alice', store));
  forgetAllBrowsers('alice', store);
  assert.throws(() => commit(store), BrowserLoginInvalidated);
  assert.equal(store.rows.size, 0);
});

test('a failed or async write cannot be taken for a committed association', async () => {
  for (const result of [false, Promise.resolve(true)]) {
    const req = reqWith(null);
    const store = new MemoryStore();
    store.insert = () => result;
    const finish = await prepareBrowserLogin(req, await beginBrowserLogin(req, 'alice', store));
    assert.throws(() => finish(store), BrowserLoginInvalidated);
    store.removeAllForUsername = () => result;
    assert.throws(() => forgetAllBrowsers('alice', store), BrowserLoginInvalidated);
  }
});

test('a known login cannot finish twice or touch a missing association', async () => {
  const store = new MemoryStore();
  const res = fakeRes();
  await rememberBrowser(reqWith(null), res, 'alice', store);
  const req = reqWith(cookieValue(res));
  const started = await beginBrowserLogin(req, 'alice', store);
  const finish = await prepareBrowserLogin(req, started);
  assert.equal(finish(store), null);
  assert.throws(() => finish(store), BrowserLoginInvalidated);
  const failedTouch = await prepareBrowserLogin(req, started);
  store.touch = () => false;
  assert.throws(() => failedTouch(store), BrowserLoginInvalidated);
});
