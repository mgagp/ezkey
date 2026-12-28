/// <reference types="node" />
import { execFileSync } from 'node:child_process';

import { defineConfig, devices } from '@playwright/test';

const DEFAULT_ADMIN_UI_URL = 'http://127.0.0.1:4173';
const skipWebServer = process.env.PLAYWRIGHT_SKIP_WEBSERVER === '1';
// CI walks the built bundle (`npm run build:test` first), not the dev server.
const walkBundle = process.env.PLAYWRIGHT_WALK_BUNDLE === '1';

// Vite 8.4 exits when a second dev process starts for the same project, even
// on another port. An ambient `npm run dev` on :5173 (cloud env terminal or a
// developer session) made the quality-gate webServer abort with 0 tests (#1644).
// Reuse that server. Do not stop it.
function looksLikeViteDevServer(url: string): boolean {
  const probe = `
    const url = process.argv[1];
    const ac = new AbortController();
    const timer = setTimeout(() => ac.abort(), 2000);
    fetch(url, { signal: ac.signal })
      .then(async (response) => {
        const body = await response.text();
        clearTimeout(timer);
        process.exit(body.includes('/@vite/client') ? 0 : 1);
      })
      .catch(() => {
        clearTimeout(timer);
        process.exit(1);
      });
  `;
  try {
    execFileSync(process.execPath, ['-e', probe, url], { stdio: 'ignore' });
    return true;
  } catch {
    return false;
  }
}

function resolveAdminUiUrl(requested: string): { url: string; reusedAmbient: boolean } {
  const normalized = requested.replace(/\/$/, '');
  if (looksLikeViteDevServer(normalized) || looksLikeViteDevServer(`${normalized}/`)) {
    return { url: normalized, reusedAmbient: false };
  }
  const dedicated =
    normalized === DEFAULT_ADMIN_UI_URL || normalized === 'http://localhost:4173';
  if (dedicated) {
    for (const candidate of ['http://127.0.0.1:5173/', 'http://localhost:5173/']) {
      if (looksLikeViteDevServer(candidate)) {
        return { url: candidate.replace(/\/$/, ''), reusedAmbient: true };
      }
    }
  }
  return { url: normalized, reusedAmbient: false };
}

const requestedAdminUiUrl = process.env.EZKEY_ADMIN_UI_URL ?? DEFAULT_ADMIN_UI_URL;
const resolvedAdminUi = skipWebServer
  ? { url: requestedAdminUiUrl.replace(/\/$/, ''), reusedAmbient: false }
  : resolveAdminUiUrl(requestedAdminUiUrl);
const adminUiUrl = resolvedAdminUi.url;
if (resolvedAdminUi.reusedAmbient) {
  console.error(
    `[playwright] Reusing ambient Vite at ${adminUiUrl} (Vite 8.4 project lock; leaving the dev server running).`,
  );
}

export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: 1,
  timeout: 90_000,
  expect: {
    timeout: 15_000,
  },
  outputDir: 'test-results/browser/artifacts',
  reporter: [
    ['list', { printSteps: true }],
    ['html', { outputFolder: 'playwright-report', open: 'never' }],
  ],
  use: {
    baseURL: adminUiUrl,
    headless: process.env.PLAYWRIGHT_HEADED !== '1',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    video: process.env.PLAYWRIGHT_CAPTURE_VIDEO === '1' ? 'retain-on-failure' : 'off',
  },
  projects: [
    {
      // Device-backed suite: clean-start stack + pre-seeded Demo Device.
      name: 'chromium',
      testIgnore: 'walks/**',
      use: {
        ...devices['Desktop Chrome'],
      },
    },
    {
      // Walk Gate walks against a mocked Admin API (Vite only, no stack): `npm run test:walk`. Runs in ci-gate.
      name: 'walk-mocked',
      testMatch: 'walks/**/*.walk.spec.ts',
      // Each walk mocks its own API, so they can share a server: `-- --workers=4`.
      fullyParallel: true,
      use: {
        ...devices['Desktop Chrome'],
      },
    },
  ],
  webServer: skipWebServer
    ? undefined
    : {
        command: `npm run ${walkBundle ? 'preview' : 'dev'} -- --host 127.0.0.1 --port 4173`,
        url: adminUiUrl,
        // When an ambient Vite is already up, url points at it and this skips
        // the command so Vite's project lock does not abort the run (#1644).
        reuseExistingServer: true,
        timeout: 120_000,
      },
});
