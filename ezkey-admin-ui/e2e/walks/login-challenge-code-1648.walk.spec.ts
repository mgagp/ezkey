import { expect, test } from '@playwright/test';

import { playwrightArtifactPath } from '../support/artifact-path';
import { mockAdminApi, type WalkLocale } from '../support/mock-admin-api';

/**
 * Walk case « every sign-in shows a code » (#1648). No checkbox on the form; the code panel is the
 * screen the person reads while holding the phone. A refused wait never blames the username.
 */

const copy = {
  en: {
    enterCode: 'Enter this code on your device',
    incomplete: 'Sign-in could not be completed. Start again.',
  },
  fr: {
    enterCode: 'Saisissez ce code sur votre appareil',
    incomplete: "La connexion n'a pas abouti. Recommencez.",
  },
} satisfies Record<WalkLocale, { enterCode: string; incomplete: string }>;

for (const locale of ['en', 'fr'] as const) {
  test(`mandatory challenge code on sign-in (${locale.toUpperCase()})`, async (
    { context, page },
    testInfo,
  ) => {
    const shot = (name: string) =>
      page.screenshot({
        path: playwrightArtifactPath(testInfo, `walk-1648-login-code-${locale}-${name}.png`),
        fullPage: true,
      });

    await page.setViewportSize({ width: 1280, height: 900 });
    await context.addInitScript((lng) => {
      localStorage.setItem('ezkey-admin-ui-lang', lng);
    }, locale);

    const loginBodies: string[] = [];
    let releaseWait: () => void = () => {};
    const waitHeld = new Promise<void>((resolve) => {
      releaseWait = resolve;
    });

    await mockAdminApi(page, [
      ({ path }) => (path === '/public/instance-info' ? { instanceName: 'Walk' } : undefined),
    ]);
    await page.route('**/api/v1/admin/auth/login', async (route) => {
      loginBodies.push(route.request().postData() ?? '');
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          authAttemptId: 42,
          challengeCode: 57,
          expiresAt: new Date(Date.now() + 180_000).toISOString(),
          waiterSecret: 'waiter-secret',
          success: false,
          status: 'pending',
        }),
      });
    });
    await page.route('**/api/v1/admin/auth/passwordless-wait', async (route) => {
      await waitHeld;
      await route.fulfill({
        status: 401,
        contentType: 'application/problem+json',
        body: JSON.stringify({
          type: 'https://ezkey.io/problems/authentication/invalid-credentials',
          title: 'Invalid Credentials',
          status: 401,
        }),
      });
    });
    await page.route('**/api/v1/admin/auth/passwordless-cancel', async (route) => {
      await route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/login');
    await expect(page.getByTestId('login-challenge-toggle')).toHaveCount(0);
    await shot('form');
    await page.getByTestId('login-username-input').fill('admin.docker');
    await page.getByTestId('login-submit-button').click();

    await expect(page.getByTestId('login-challenge-code')).toHaveText('57');
    await expect(page.getByTestId('login-challenge-panel')).toContainText(copy[locale].enterCode);
    expect(JSON.parse(loginBodies[0])).toEqual({ username: 'admin.docker' });
    await shot('code');

    releaseWait();
    await expect(page.getByRole('alert').filter({ hasText: copy[locale].incomplete })).toBeVisible();
    await shot('incomplete');
  });
}
