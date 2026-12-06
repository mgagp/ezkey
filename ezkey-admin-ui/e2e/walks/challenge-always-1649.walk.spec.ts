import { expect, test } from '@playwright/test';

import { playwrightArtifactPath } from '../support/artifact-path';
import { injectSession, mockAdminApi, type WalkLocale } from '../support/mock-admin-api';

/**
 * Walk case « the code is not an option » (#1649). No control or row offers to require a code, on
 * any enrollment screen; testing an authentication sends only the enrollment and shows the code.
 */

const enrollment = {
  enrollmentId: 10,
  enrollmentName: 'iPhone 15 de Marie',
  userIdentifier: 'mdupont',
  integrationId: 1,
  integrationName: 'Portail RH',
  isSystemIntegration: false,
  enrollmentStatus: 'VERIFIED',
  enrollmentActive: true,
  operational: true,
  tenantId: 1,
  tenantName: 'Garage du coin',
  createdAt: '2026-11-20T14:00:00Z',
  version: 0,
};

const copy = {
  en: {
    newEnrollment: 'New Enrollment',
    edit: 'Edit metadata',
    test: 'Test Authentication',
    launch: 'Launch Test',
    codeLabel: 'Challenge Code',
    option: /require challenge|request challenge/i,
  },
  fr: {
    newEnrollment: 'Nouvel enrôlement',
    edit: 'Modifier les métadonnées',
    test: "Tester l'authentification",
    launch: 'Lancer le test',
    codeLabel: 'Code défi',
    option: /exiger un (code )?défi|demander un code défi/i,
  },
} satisfies Record<WalkLocale, unknown>;

for (const locale of ['en', 'fr'] as const) {
  test(`walk #1649 no optional-code control (${locale.toUpperCase()})`, async (
    { context, page },
    testInfo,
  ) => {
    const T = copy[locale];
    const shot = (name: string) =>
      page.screenshot({
        path: playwrightArtifactPath(testInfo, `walk-1649-${locale}-${name}.png`),
        fullPage: true,
      });

    await page.setViewportSize({ width: 1280, height: 900 });
    await injectSession(context, locale);
    await mockAdminApi(page, [
      ({ path }) => (/\/enrollments\/10$/.test(path) ? enrollment : undefined),
    ]);
    const createBodies: string[] = [];
    await page.route('**/api/v1/auth-attempts', async (route) => {
      if (route.request().method() !== 'POST') return route.fallback();
      createBodies.push(route.request().postData() ?? '');
      await route.fulfill({
        status: 201,
        contentType: 'application/json',
        body: JSON.stringify({
          authAttemptId: 99,
          authAttemptChallenge: 7,
          timeoutSeconds: 180,
          expiresAt: new Date(Date.now() + 180_000).toISOString(),
        }),
      });
    });

    await page.goto('/enrollments');
    await page.getByRole('button', { name: T.newEnrollment }).first().click();
    await expect(page.getByRole('dialog')).toBeVisible();
    await expect(page.getByText(T.option)).toHaveCount(0);
    await shot('01-create');

    await page.goto('/enrollments/10');
    await page.getByRole('button', { name: T.edit }).click();
    await expect(page.getByRole('dialog')).toBeVisible();
    await expect(page.getByText(T.option)).toHaveCount(0);
    await shot('02-edit');

    await page.goto('/enrollments/10');
    await page.getByRole('button', { name: T.test }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByRole('checkbox')).toHaveCount(0);
    await shot('03-test-configure');
    await dialog.getByRole('button', { name: T.launch }).click();
    await expect(dialog).toContainText(T.codeLabel);
    await expect(dialog.getByText('07', { exact: true })).toBeVisible();
    expect(JSON.parse(createBodies[0])).toEqual({ enrollmentId: 10 });
    await shot('04-test-code');
  });
}
