import { expect, test, type Locator, type Page } from '@playwright/test';

import { playwrightArtifactPath } from '../support/artifact-path';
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
const archiveIntegration = {
  id: 99,
  code: 'archive',
  name: 'Archive app',
  isSystemIntegration: false,
  operational: false,
  active: false,
  tenantId: 1,
};
const liveIntegration = {
  id: 98,
  code: 'live',
  name: 'Live app',
  isSystemIntegration: false,
  operational: true,
  active: true,
  tenantId: 1,
};

const copy = {
  en: {
    card: 'After revocation',
    button: 'Re-enroll',
    reminder: 'Check pending',
    replaces: '#10 · Ada phone',
    nameExtra: 'Change it if the person has a new device.',
    nameHelp: 'Device label shown on the phone.',
    notRevoked: 'Only a revoked enrollment can be re-enrolled. Refresh the page.',
    pending: 'A re-enrollment invitation is already pending for this enrollment.',
    nameTaken: 'An invitation with this name is already pending on this integration.',
    inactive: 'This integration is not active',
    nameRequired: 'Name is required',
    success: 'New enrollment Ada phone created. It replaces enrollment #10.',
    createTitle: 'New Enrollment',
    danger: 'Danger Zone',
    cancel: 'Cancel',
  },
  fr: {
    card: 'Après révocation',
    button: 'Ré-enrôler',
    reminder: 'Vérifier les demandes en attente',
    replaces: 'n° 10 · Ada phone',
    nameExtra: 'Changez-le si la personne a un nouvel appareil.',
    nameHelp: "Libellé de l'appareil, affiché sur le téléphone.",
    notRevoked: 'Seul un enrôlement révoqué peut être ré-enrôlé. Actualisez la page.',
    pending: 'Une invitation de ré-enrôlement est déjà en cours pour cet enrôlement.',
    nameTaken: 'Une invitation portant ce nom est déjà en cours sur cette intégration.',
    inactive: "Cette intégration n'est pas active",
    nameRequired: 'Le nom est obligatoire',
    success: "Nouvel enrôlement Ada phone créé : il remplace l'enrôlement n° 10.",
    createTitle: 'Nouvel enrôlement',
    danger: 'Zone de danger',
    cancel: 'Annuler',
  },
} satisfies Record<WalkLocale, Record<string, string>>;

function enrollment(
  id: number,
  status: string,
  extras: Record<string, unknown> = {},
) {
  return {
    enrollmentId: id,
    enrollmentName: 'Ada phone',
    enrollmentStatus: status,
    enrollmentActive: status === 'VERIFIED',
    userIdentifier: 'ada',
    contactEmail: 'ada@example.com',
    contactPhoneNumber: '+15145550100',
    integrationId: 1,
    integrationName: 'Portail RH',
    isSystemIntegration: false,
    operational: true,
    replacesEnrollmentId: null,
    tenantId: 1,
    createdAt: '2026-12-01T12:00:00Z',
    ...extras,
  };
}

function problem(type: string, detail: string, parameters?: Record<string, number>) {
  return {
    status: 409,
    type: `https://ezkey.io/problems/enrollment/${type}`,
    title: 'Conflict',
    detail,
    ...(parameters ? { parameters } : {}),
  };
}

for (const locale of ['en', 'fr'] as const) {
  test(`walk #1788 re-enroll from a revoked record (${locale.toUpperCase()})`, async ({ context, page }, testInfo) => {
    const T = copy[locale];
    const shot = (name: string) =>
      page.screenshot({
        path: playwrightArtifactPath(testInfo, `walk-1788-${locale}-${name}.png`),
        fullPage: true,
      });
    const rows = [
      enrollment(10, 'REVOKED'),
      enrollment(11, 'REVOKED', { enrollmentName: 'Admin phone', integrationId: 2, integrationName: 'Ezkey Admin MFA', isSystemIntegration: true }),
      enrollment(12, 'CREATED', { replacesEnrollmentId: 10 }),
      enrollment(13, 'VERIFIED'),
      enrollment(15, 'REVOKED', { contactEmail: null, contactPhoneNumber: null, userIdentifier: null }),
      enrollment(16, 'REVOKED', { integrationId: 99, integrationName: 'Archive app', operational: false }),
      enrollment(17, 'REVOKED', { integrationId: 98, integrationName: 'Live app', operational: false }),
      enrollment(20, 'CREATED'),
      enrollment(21, 'BOUND'),
      enrollment(22, 'EXPIRED'),
      enrollment(23, 'INVALID'),
      enrollment(30, 'REVOKED'),
      enrollment(31, 'REVOKED'),
      enrollment(32, 'REVOKED'),
      enrollment(90, 'CREATED', { enrollmentName: 'Ada phone', replacesEnrollmentId: 10 }),
    ];
    let reenrollPosts = 0;

    await page.setViewportSize({ width: 1280, height: 900 });
    await injectSession(context, locale);
    await mockAdminApi(page, [
      ({ path }) => (/\/integrations\/?$/.test(path) ? paged([integration, systemIntegration]) : undefined),
      ({ path }) => {
        const match = path.match(/\/integrations\/(\d+)$/);
        if (!match) return undefined;
        return [integration, systemIntegration, archiveIntegration, liveIntegration].find(
          (row) => row.id === Number(match[1]),
        );
      },
      ({ path }) => {
        const match = path.match(/\/enrollments\/(\d+)$/);
        return match ? rows.find((row) => row.enrollmentId === Number(match[1])) : undefined;
      },
      ({ path }) => (/\/enrollments\/?$/.test(path) ? paged(rows) : undefined),
    ]);
    await page.route('**/api/v1/enrollments/*/reenroll/shared-user-id', route =>
      route.fulfill({
        contentType: 'application/json',
        body: JSON.stringify(route.request().postDataJSON().userIdentifier === 'ada-two'),
      }),
    );
    await page.route('**/api/v1/enrollments/*/reenroll', async (route) => {
      const path = new URL(route.request().url()).pathname;
      const fulfill = (status: number, body: unknown) =>
        route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) });
      if (path.endsWith('/enrollments/30/reenroll')) {
        await fulfill(409, problem('reenroll-pending-name-conflict', 'pending twin', { existingEnrollmentId: 88 }));
        return;
      }
      if (path.endsWith('/enrollments/31/reenroll')) {
        await fulfill(
          409,
          problem('reenroll-source-not-revoked', 'Only a revoked enrollment can be re-enrolled. Current status: CREATED'),
        );
        return;
      }
      if (path.endsWith('/enrollments/32/reenroll')) {
        await fulfill(409, problem('reenroll-replacement-pending', 'already pending', { existingEnrollmentId: 12 }));
        return;
      }
      if (path.endsWith('/enrollments/10/reenroll')) {
        reenrollPosts += 1;
        await new Promise((resolve) => setTimeout(resolve, 800));
        await fulfill(201, { enrollmentId: 90, enrollmentChallenge: 123456 });
        return;
      }
      await route.fallback();
    });

    await test.step('#1 revoked application record shows the card above the danger zone', async () => {
      await page.goto('/enrollments/10');
      const card = page.getByTestId('reenroll-card');
      await expect(card).toBeVisible();
      await expect(card).toContainText(T.card);
      await expect(card.getByRole('button', { name: T.button })).toBeVisible();
      const danger = page.getByText(T.danger).first();
      const cardBox = await card.boundingBox();
      const dangerBox = await danger.boundingBox();
      expect(cardBox && dangerBox && cardBox.y < dangerBox.y).toBeTruthy();
    });

    await test.step('#2 no card on CREATED, BOUND, VERIFIED, EXPIRED or INVALID', async () => {
      for (const id of [13, 20, 21, 22, 23]) {
        await page.goto(`/enrollments/${id}`);
        await expect(page.getByTestId('reenroll-card')).toHaveCount(0);
      }
    });

    await test.step('#3 a system enrollment has no re-enroll card', async () => {
      await page.goto('/enrollments/11');
      await expect(page.getByTestId('reenroll-card')).toHaveCount(0);
    });

    await test.step('#4 #5 dialog shows the record integration, name help, and frozen identity', async () => {
      await page.goto('/enrollments/10');
      await page.getByTestId('reenroll-card').getByRole('button', { name: T.button }).click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: T.button })).toBeVisible();
      await expect(page.getByTestId('reenroll-integration')).toContainText('Portail RH');
      await expect(page.locator('#reenroll-integration')).toHaveCount(0);
      await expect(page.getByText(/Fill demo|Remplir démo/i)).toHaveCount(0);
      await expect(page.locator('#reenroll-name')).toHaveValue('Ada phone');
      await expect(page.locator('#reenroll-uid')).toHaveValue('ada');
      await expect(page.locator('#reenroll-email')).toHaveValue('ada@example.com');
      await expect(page.locator('#reenroll-phone')).toHaveValue('+15145550100');
      await expect(page.locator('#reenroll-custom-invite-expiry')).not.toBeChecked();
      await expect(dialog.getByTestId('enrollment-name-help')).toHaveText(T.nameHelp);
      await expect(dialog.getByTestId('enrollment-name-extra')).toHaveText(T.nameExtra);
      const nameBeforeExtra = await page.locator('#reenroll-name').evaluate(
        (name, extra) => !!extra && !!(name.compareDocumentPosition(extra) & Node.DOCUMENT_POSITION_FOLLOWING),
        await dialog.getByTestId('enrollment-name-extra').elementHandle(),
      );
      const extraBeforeUid = await dialog.getByTestId('enrollment-name-extra').evaluate(
        (extra, uid) => !!uid && !!(extra.compareDocumentPosition(uid) & Node.DOCUMENT_POSITION_FOLLOWING),
        await page.locator('#reenroll-uid').elementHandle(),
      );
      expect(nameBeforeExtra).toBe(true);
      expect(extraBeforeUid).toBe(true);
      const reasonBox = await page.locator('#reenroll-reason').boundingBox();
      const deadlineBox = await page.locator('#reenroll-custom-invite-expiry').boundingBox();
      expect(reasonBox && deadlineBox && reasonBox.y < deadlineBox.y).toBeTruthy();
      await shot('dialog-1280');
    });

    await test.step('#6 a short reason keeps submit disabled', async () => {
      const submit = page.getByRole('dialog').getByRole('button', { name: T.button });
      await expect(submit).toBeDisabled();
      await page.locator('#reenroll-reason').fill('short');
      await expect(submit).toBeDisabled();
      await page.locator('#reenroll-reason').fill('New phone after a loss');
      await expect(submit).toBeEnabled();
    });

    await test.step('#7 a cleared name errors, and the fields refuse overflow', async () => {
      await expect(page.locator('#reenroll-name')).toHaveAttribute('maxlength', '64');
      await expect(page.locator('#reenroll-uid')).toHaveAttribute('maxlength', '255');
      await page.locator('#reenroll-name').fill('');
      await page.getByRole('dialog').getByRole('button', { name: T.button }).click();
      await expect(page.getByText(T.nameRequired)).toBeVisible();
      await page.locator('#reenroll-name').fill('Ada phone');
    });

    await test.step('#15 typing a name survives a same-user lookup', async () => {
      await page.locator('#reenroll-name').fill('Typed phone');
      await page.locator('#reenroll-uid').fill('ada-two');
      await expect(page.locator('#reenroll-name')).toHaveValue('Typed phone');
      await page.locator('#reenroll-name').fill('Ada phone');
      await page.locator('#reenroll-uid').fill('ada');
    });

    await test.step('#8 #9 Enter submits once, then the new record opens', async () => {
      const submit = page.getByRole('dialog').getByRole('button', { name: T.button });
      await page.locator('#reenroll-name').press('Enter');
      await expect(submit).toBeDisabled();
      await page.locator('#reenroll-name').press('Enter');
      await expect(page.getByText(T.success)).toBeVisible();
      await expect(page).toHaveURL(/\/enrollments\/90$/);
      expect(reenrollPosts).toBe(1);
    });

    await test.step('#10 #11 the new record shows the source name and the phone reminder', async () => {
      await page.goto('/enrollments/12');
      await expect(page.getByTestId('reenroll-reminder')).toContainText(T.reminder);
      await expect(page.getByRole('link', { name: T.replaces })).toBeVisible();
      await shot('replaces-row');
    });

    await test.step('#12 a name conflict keeps the dialog and the reason', async () => {
      await openReenroll(page, 30, T.button);
      await page.locator('#reenroll-reason').fill('New phone after a loss');
      await page.getByRole('dialog').getByRole('button', { name: T.button }).click();
      await expect(page.getByText(T.nameTaken)).toBeVisible();
      await expect(page.locator('#reenroll-reason')).toHaveValue('New phone after a loss');
      await page.keyboard.press('Escape');
    });

    await test.step('#13 not-revoked and a live replacement use the curated messages', async () => {
      await openReenroll(page, 31, T.button);
      await page.locator('#reenroll-reason').fill('New phone after a loss');
      await page.getByRole('dialog').getByRole('button', { name: T.button }).click();
      await expect(page.getByText(T.notRevoked)).toBeVisible();
      await expect(page.getByText(/Current status/)).toHaveCount(0);
      await page.keyboard.press('Escape');
      await openReenroll(page, 32, T.button);
      await page.locator('#reenroll-reason').fill('New phone after a loss');
      await page.getByRole('dialog').getByRole('button', { name: T.button }).click();
      await expect(page.getByText(T.pending)).toBeVisible();
      await page.keyboard.press('Escape');
    });

    await test.step('#14 a missing integration is loaded by id: active stays open, inactive blocks', async () => {
      await openReenroll(page, 17, T.button);
      await expect(page.getByTestId('reenroll-integration')).toContainText('Live app');
      await expect(page.getByText(T.inactive)).toHaveCount(0);
      await page.locator('#reenroll-reason').fill('New phone after a loss');
      await expect(page.getByRole('dialog').getByRole('button', { name: T.button })).toBeEnabled();
      await page.keyboard.press('Escape');
      await openReenroll(page, 16, T.button);
      await expect(page.getByTestId('reenroll-integration')).toContainText('Archive app');
      await expect(page.getByText(T.inactive)).toBeVisible();
      await page.locator('#reenroll-reason').fill('New phone after a loss');
      await expect(page.getByRole('dialog').getByRole('button', { name: T.button })).toBeDisabled();
      await page.keyboard.press('Escape');
    });

    await test.step('#16 a record with no contact opens empty fields and no error', async () => {
      await openReenroll(page, 15, T.button);
      const dialog = page.getByRole('dialog');
      await expect(dialog.locator('#reenroll-email')).toHaveValue('');
      await expect(dialog.locator('#reenroll-phone')).toHaveValue('');
      await expect(dialog).not.toContainText(/invalid email|e-mail.*pas valide|numéro international/i);
      await page.keyboard.press('Escape');
    });

    await test.step('#17 list create stays blank, with the select and demo fill', async () => {
      await page.goto('/enrollments');
      // Fill demo is a session toggle (Ctrl+click the brand). Re-enroll hides it even then.
      await page
        .getByTitle(locale === 'fr' ? 'Ctrl+clic pour basculer le mode démo' : 'Ctrl+click to toggle demo mode')
        .click({ modifiers: ['Control'] });
      await expect(page.getByTestId('app-header').getByText(locale === 'fr' ? 'Démo' : 'Demo')).toBeVisible();
      await page.getByRole('button', { name: /new enrollment|nouvel enrôlement/i }).click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: T.createTitle })).toBeVisible();
      await expect(dialog.locator('select')).toBeVisible();
      await expect(dialog.getByText(/Fill demo|Remplir démo/i)).toBeVisible();
      await expect(dialog.locator('#enr-name')).toHaveValue('');
      await page.keyboard.press('Escape');
    });

    await test.step('#18 1280 and 1024 keep the card, the reason, and the actions on screen', async () => {
      for (const [width, height] of [[1280, 900], [1024, 768]] as const) {
        await page.setViewportSize({ width, height });
        await page.goto('/enrollments/10');
        const card = page.getByTestId('reenroll-card');
        await expect(card).toBeVisible();
        const danger = page.getByText(T.danger).first();
        const cardBox = await card.boundingBox();
        const dangerBox = await danger.boundingBox();
        expect(cardBox && dangerBox && cardBox.y < dangerBox.y).toBeTruthy();
        const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
        expect(overflow).toBeLessThanOrEqual(1);
        await card.getByRole('button', { name: T.button }).click();
        const dialog = page.getByRole('dialog');
        const reason = dialog.locator('#reenroll-reason');
        const deadline = dialog.locator('#reenroll-custom-invite-expiry');
        const cancel = dialog.getByRole('button', { name: T.cancel });
        const submit = dialog.getByRole('button', { name: T.button });
        await expectFullyInViewport(page, reason);
        await expectFullyInViewport(page, cancel);
        await expectFullyInViewport(page, submit);
        expect((await dialog.getByTestId('dialog-footer').boundingBox())?.height).toBeLessThan(130);
        const reasonBox = await reason.boundingBox();
        const deadlineBox = await deadline.boundingBox();
        expect(reasonBox && deadlineBox && reasonBox.y < deadlineBox.y).toBeTruthy();
        await shot(width === 1280 ? 'dialog-1280' : 'dialog-1024');
        await page.keyboard.press('Escape');
      }
    });

    await test.step('#19 the record does not show a proof token or the word carte', async () => {
      await page.goto('/enrollments/12');
      await expect(page.locator('body')).not.toContainText('enrollmentProofToken');
      await expect(page.getByTestId('reenroll-reminder')).not.toContainText(/\bcarte\b/i);
    });
  });
}

async function expectFullyInViewport(page: Page, locator: Locator) {
  const box = await locator.boundingBox();
  const viewport = page.viewportSize();
  expect(box).toBeTruthy();
  expect(viewport).toBeTruthy();
  expect(box!.y).toBeGreaterThanOrEqual(0);
  expect(box!.y + box!.height).toBeLessThanOrEqual(viewport!.height + 1);
}

async function openReenroll(page: Page, id: number, button: string) {
  await page.goto(`/enrollments/${id}`);
  await page.getByTestId('reenroll-card').getByRole('button', { name: button }).click();
  await expect(page.getByRole('dialog')).toBeVisible();
}
