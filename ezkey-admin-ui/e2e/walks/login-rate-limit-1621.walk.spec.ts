import { expect, test } from '@playwright/test';

import { playwrightArtifactPath } from '../support/artifact-path';
import { mockAdminApi, type WalkLocale } from '../support/mock-admin-api';

/**
 * Walk case « 429 during the wait » (#1621 F1). Login is unauthenticated, so this spec sets the
 * language only and does not inject an admin session. The Admin API is mocked.
 */

const RATE_LIMIT_BODY = {
  type: 'https://ezkey.io/problems/admin/rate-limit-exceeded',
  title: 'Too Many Requests',
  status: 429,
  detail: 'Too many requests. Retry after the delay given in Retry-After.',
};

const copy = {
  en: 'Too many sign-in requests right now. Wait a few seconds, then select Try Again.',
  fr: 'Trop de demandes de connexion en ce moment. Patientez quelques secondes, puis sélectionnez Réessayer.',
} satisfies Record<WalkLocale, string>;

for (const locale of ['en', 'fr'] as const) {
  test(`429 during the wait (${locale.toUpperCase()})`, async ({ context, page }, testInfo) => {
    const shot = (name: string) =>
      page.screenshot({
        path: playwrightArtifactPath(testInfo, `walk-1621-429-${locale}-${name}.png`),
        fullPage: true,
      });

    await page.setViewportSize({ width: 1280, height: 900 });
    await context.addInitScript((lng) => {
      localStorage.setItem('ezkey-admin-ui-lang', lng);
    }, locale);

    const cancels: string[] = [];
    await mockAdminApi(page, [
      ({ path }) => (path === '/public/instance-info' ? { instanceName: 'Walk' } : undefined),
    ]);
    await page.route('**/api/v1/admin/auth/login', async (route) => {
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          authAttemptId: 42,
          expiresAt: new Date(Date.now() + 180_000).toISOString(),
          challengeCode: 42,
          waiterSecret: 'waiter-secret',
          success: false,
          status: 'pending',
        }),
      });
    });
    await page.route('**/api/v1/admin/auth/passwordless-wait', async (route) => {
      await route.fulfill({
        status: 429,
        contentType: 'application/problem+json',
        headers: { 'Retry-After': '3' },
        body: JSON.stringify(RATE_LIMIT_BODY),
      });
    });
    await page.route('**/api/v1/admin/auth/passwordless-cancel', async (route) => {
      cancels.push(route.request().postData() ?? '');
      await route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/login');
    await page.getByTestId('login-username-input').fill('admin.docker');
    await page.getByTestId('login-submit-button').click();

    const alert = page.getByRole('alert').filter({ hasText: copy[locale] });
    await expect(alert).toBeVisible();
    await expect(alert).not.toContainText('Retry-After');
    await expect(page.getByTestId('login-waiting-state')).toHaveCount(0);
    await expect.poll(() => cancels.length).toBeGreaterThan(0);
    expect(cancels.some((body) => body.includes('"authAttemptId":42'))).toBe(true);
    expect(cancels.some((body) => body.includes('waiter-secret'))).toBe(true);
    await shot('warning');
  });
}
