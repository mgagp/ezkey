// Unit tests for the Auth API wrapper (run after `npm run build`: `npm test`).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { EzkeyClient } = require('../dist/src/index.js');

test('Auth API calls name the protocol generation (#2036)', async (t) => {
  const calls = [];
  t.mock.method(globalThis, 'fetch', async (url, init) => {
    calls.push({ url, init });
    return new Response(JSON.stringify({ enrollmentId: 1 }), {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    });
  });

  await EzkeyClient.createWithUrls('http://admin.test', 'http://auth.test').auth().bindEnrollment('token');

  assert.equal(calls[0].url, 'http://auth.test/api/v1/enrollments/bind');
  assert.equal(new Headers(calls[0].init.headers).get('Ezkey-Protocol-Generation'), '1');
});
