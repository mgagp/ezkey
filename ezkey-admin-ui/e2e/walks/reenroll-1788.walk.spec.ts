import { expect, test } from '@playwright/test';

import { injectSession, mockAdminApi, paged, type WalkLocale } from '../support/mock-admin-api';

/**
 * Walk Gate WALK-2026-12-10-reenroll-revoked-1788 (#1788).
 * Mocked Admin API. The Rootbeer Demo Device walk is a separate pass.
 */

const integration = {
  id: 1,
  code: 'portail-rh',
  name: 'Portail RH',
  isSystemIntegration: false,
  operational: true,
  active: true,
  tenantId: 1,
};
const systemIntegration = {
  id: 2,
  code: 'ezkey-admin',
  name: 'Ezkey Admin MFA',
  isSystemIntegration: true,
  operational: true,
  active: true,
  tenantId: 1,
};

const copy = {
  en: {
    card: 'After revocation',
    button: 'Re-enroll',
    reminder: 'Check pending',
    replaces: 'Replaces #10',
  },
  fr: {
    card: 'Après révocation',
    button: 'Ré-enrôler',
    reminder: 'Vérifier les demandes en attente',
    replaces: 'Remplace n° 10',
  },
} satisfies Record<WalkLocale, { card: string; button: string; reminder: string; replaces: string }>;

function enrollment(id: number, status: string, system = false, replaces: number | null = null) {
  return {
    enrollmentId: id,
    enrollmentName: system ? 'Admin phone' : 'Ada phone',
    enrollmentStatus: status,
    enrollmentActive: status === 'VERIFIED',
    userIdentifier: 'ada',
    contactEmail: 'ada@example.com',
    contactPhoneNumber: '+15145550100',
    integrationId: system ? 2 : 1,
    integrationName: system ? 'Ezkey Admin MFA' : 'Portail RH',
    isSystemIntegration: system,
    replacesEnrollmentId: replaces,
    tenantId: 1,
    createdAt: '2026-12-01T12:00:00Z',
  };
}

for (const locale of ['en', 'fr'] as const) {
  test(`walk #1788 re-enroll from a revoked record (${locale.toUpperCase()})`, async ({ context, page }) => {
    const T = copy[locale];
    const rows = [
      enrollment(10, 'REVOKED'),
      enrollment(11, 'REVOKED', true),
      enrollment(12, 'CREATED', false, 10),
      enrollment(13, 'VERIFIED'),
    ];
    await page.setViewportSize({ width: 1280, height: 900 });
    await injectSession(context, locale);
    await mockAdminApi(page, [
      ({ path }) => (/\/integrations\/?$/.test(path) ? paged([integration, systemIntegration]) : undefined),
      ({ path }) => {
        const match = path.match(/\/integrations\/(\d+)$/);
        if (!match) return undefined;
        return [integration, systemIntegration].find((row) => row.id === Number(match[1]));
      },
      ({ path }) => {
        const match = path.match(/\/enrollments\/(\d+)\/reenroll$/);
        if (!match) return undefined;
        return { enrollmentId: 90, enrollmentChallenge: 123456 };
      },
      ({ path }) => {
        const match = path.match(/\/enrollments\/(\d+)$/);
        return match ? rows.find((row) => row.enrollmentId === Number(match[1])) : undefined;
      },
      ({ path }) => (/\/enrollments\/?$/.test(path) ? paged(rows) : undefined),
    ]);

    await test.step('#1 revoked application record shows the card above the danger zone', async () => {
      await page.goto('/enrollments/10');
      const card = page.getByTestId('reenroll-card');
      await expect(card).toBeVisible();
      await expect(card).toContainText(T.card);
      await expect(card.getByRole('button', { name: T.button })).toBeVisible();
      const danger = page.getByText(locale === 'fr' ? 'Zone de danger' : 'Danger Zone').first();
      const cardBox = await card.boundingBox();
      const dangerBox = await danger.boundingBox();
      expect(cardBox && dangerBox && cardBox.y < dangerBox.y).toBeTruthy();
    });

    await test.step('#2 a verified record has no re-enroll card', async () => {
      await page.goto('/enrollments/13');
      await expect(page.getByTestId('reenroll-card')).toHaveCount(0);
    });

    await test.step('#3 a system enrollment has no re-enroll card', async () => {
      await page.goto('/enrollments/11');
      await expect(page.getByTestId('reenroll-card')).toHaveCount(0);
    });

    await test.step('#4 #5 dialog freezes identity and hides demo fill', async () => {
      await page.goto('/enrollments/10');
      await page.getByTestId('reenroll-card').getByRole('button', { name: T.button }).click();
      await expect(page.getByRole('heading', { name: T.button })).toBeVisible();
      await expect(page.getByTestId('reenroll-integration')).toContainText('Portail RH');
      await expect(page.locator('#reenroll-integration')).toHaveCount(0);
      await expect(page.getByText(/Fill demo|Remplir démo/i)).toHaveCount(0);
      await expect(page.locator('#reenroll-name')).toHaveValue('Ada phone');
      await expect(page.locator('#reenroll-custom-invite-expiry')).not.toBeChecked();
    });

    await test.step('#6 a short reason keeps submit disabled', async () => {
      const submit = page.getByRole('dialog').getByRole('button', { name: T.button });
      await expect(submit).toBeDisabled();
      await page.locator('#reenroll-reason').fill('short');
      await expect(submit).toBeDisabled();
      await page.locator('#reenroll-reason').fill('New phone after a loss');
      await expect(submit).toBeEnabled();
    });

    await test.step('#8 submit sends the source id and the reason, and no integration id', async () => {
      const requestPromise = page.waitForRequest((request) => request.url().includes('/enrollments/10/reenroll'));
      await page.getByRole('dialog').getByRole('button', { name: T.button }).click();
      const request = await requestPromise;
      const body = request.postDataJSON() as Record<string, unknown>;
      expect(body.reason).toBe('New phone after a loss');
      expect(body.name).toBe('Ada phone');
      expect(body).not.toHaveProperty('integrationId');
      expect(body).not.toHaveProperty('enrollmentProofToken');
      expect(body).not.toHaveProperty('expiresAt');
    });

    await test.step('#11 the new record reminds the person to remove the old enrollment', async () => {
      await page.goto('/enrollments/12');
      await expect(page.getByTestId('reenroll-reminder')).toContainText(T.reminder);
      await expect(page.getByText(T.replaces)).toBeVisible();
    });
  });
}
