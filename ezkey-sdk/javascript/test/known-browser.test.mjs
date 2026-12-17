// Unit tests for the known-browser helpers (run after `npm run build`: `npm test`).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const {
  KNOWN_BROWSER_COOKIE, KNOWN_BROWSER_IDLE_MS, KNOWN_BROWSER_MAX_AGE_MS,
  readKnownBrowser, rememberBrowser, forgetBrowser, forgetAllBrowsers,
} = require('../dist/src/index.js');

const DAY = 24 * 3600 * 1000;

class MemoryStore {
  rows = new Map(); // `${hash}|${username}` -> record
  failing = false;
  key(h, u) { return `${h}|${u}`; }
  async find(h, u) { if (this.failing) throw new Error('db down'); return this.rows.get(this.key(h, u)) ?? null; }
  async insert(h, u, now) { if (!this.rows.has(this.key(h, u))) this.rows.set(this.key(h, u), { createdAt: now, lastUsedAt: now }); }
  async touch(h, u, now) { const r = this.rows.get(this.key(h, u)); if (r) r.lastUsedAt = now; }
  async hasHash(h) { for (const k of this.rows.keys()) if (k.startsWith(h + '|')) return true; return false; }
  async remove(h, u) { this.rows.delete(this.key(h, u)); }
  async removeByHash(h) { for (const k of [...this.rows.keys()]) if (k.startsWith(h + '|')) this.rows.delete(k); }
  async removeAllForUsername(u) { for (const k of [...this.rows.keys()]) if (k.endsWith('|' + u)) this.rows.delete(k); }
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
    assert.equal(cookieValue(r), v);
    assert.equal(store.rows.size, 1);
  }
  assert.equal(await readKnownBrowser(reqWith(v), 'alice', store, { now: () => T0 + 85 * DAY }), true);
  assert.equal(await readKnownBrowser(reqWith(v), 'alice', store, { now: () => T0 + KNOWN_BROWSER_MAX_AGE_MS }), false);
});

test('a later Set-Cookie expires at the original cap, not 90 days from now', async () => {
  const store = new MemoryStore();
  const res = fakeRes();
  await rememberBrowser(reqWith(null), res, 'alice', store, { now: () => T0 });
  const v = cookieValue(res);
  const later = fakeRes();
  await rememberBrowser(reqWith(v), later, 'alice', store, { now: () => T0 + 25 * DAY });
  assert.match(later.headers['Set-Cookie'][0], /Max-Age=5616000$/); // 65 days left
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

test('forgetBrowser clears this browser; forgetAllBrowsers clears every browser of a username', async () => {
  const store = new MemoryStore();
  const a = fakeRes();
  const b = fakeRes();
  await rememberBrowser(reqWith(null), a, 'alice', store, { now: () => T0 });
  await rememberBrowser(reqWith(null), b, 'alice', store, { now: () => T0 });
  await rememberBrowser(reqWith(cookieValue(a)), fakeRes(), 'bob', store, { now: () => T0 });
  assert.equal(store.rows.size, 3);

  const out = fakeRes();
  await forgetBrowser(reqWith(cookieValue(a)), out, store);
  assert.equal(store.rows.size, 1);
  assert.match(out.headers['Set-Cookie'][0], /Max-Age=0$/);

  await forgetAllBrowsers('alice', store);
  assert.equal(store.rows.size, 0);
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
