import { expect, test } from '@playwright/test';

import { playwrightArtifactPath } from '../support/artifact-path';
import { injectSession, mockAdminApi, paged, type WalkLocale } from '../support/mock-admin-api';

/**
 * Walk Gate WALK-2026-12-18-qr-auto-accept-1892 (#1892, slice 4).
 * Mocked Admin API. The device-backed pass (Demo Login, phone) is a separate record.
 */

const base = {
  code: 'portail-rh',
  name: 'Portail RH',
  lifecycleStatus: 'ACTIVE',
  isSystemIntegration: false,
  operational: true,
  tenantId: 1,
  createdAt: '2026-12-01T12:00:00Z',
};
const integrations: Record<number, Record<string, unknown>> = {
  1: { ...base, id: 1, autoAcceptEnabled: false },
  2: { ...base, id: 2, code: 'ezkey-admin', name: 'Ezkey Admin MFA', isSystemIntegration: true, autoAcceptEnabled: false },
  3: { ...base, id: 3, code: 'archive', name: 'Archive', lifecycleStatus: 'RETIRED', autoAcceptEnabled: false },
  4: { ...base, id: 4, code: 'old-app', name: 'Old app', lifecycleStatus: 'RETIRED', autoAcceptEnabled: true },
};

function attempt(id: number, status: string, autoAccepted: boolean) {
  return {
    authAttemptId: id,
    authAttemptStatus: status,
    authAttemptChallenge: 42,
    enrollmentId: 10,
    enrollmentName: 'Ada phone',
    integrationId: 1,
    integrationName: 'Portail RH',
    tenantId: 1,
    tenantName: 'Acme',
    createdAt: '2026-12-18T12:00:00Z',
    expiresAt: '2026-12-18T12:05:00Z',
    autoAccepted,
  };
}

const copy = {
  en: {
    title: 'Automatic sign-in from known browsers',
    on: 'On',
    off: 'Off',
    turnOn: 'Turn on',
    turnOff: 'Turn off',
    confirmTitle: 'Turn on automatic sign-in?',
    cancel: 'Cancel',
    warning: /does not claim phishing resistance/,
    bounds: /30 days without use and 90 days from the first approval/,
    auto: 'Approved automatically',
    explicit: 'Accepted',
  },
  fr: {
    title: 'Connexion automatique depuis les navigateurs connus',
    on: 'Activée',
    off: 'Désactivée',
    turnOn: 'Activer',
    turnOff: 'Désactiver',
    confirmTitle: 'Activer la connexion automatique ?',
    cancel: 'Annuler',
    warning: /ne prétend pas qu'il résiste à l'hameçonnage/,
    bounds: /30 jours sans utilisation et 90 jours depuis la première approbation/,
    auto: 'Approuvé automatiquement',
    explicit: 'Accepté',
  },
} satisfies Record<WalkLocale, Record<string, string | RegExp>>;

for (const locale of ['en', 'fr'] as const) {
  test(`walk #1892 automatic sign-in setting and label (${locale.toUpperCase()})`, async ({ context, page }, testInfo) => {
    const T = copy[locale];
    const shot = (name: string) =>
      page.screenshot({ path: playwrightArtifactPath(testInfo, `walk-1892-${locale}-${name}.png`), fullPage: true });
    const posts: unknown[] = [];
    integrations[1] = { ...base, id: 1, autoAcceptEnabled: false };

    await page.setViewportSize({ width: 1280, height: 900 });
    await injectSession(context, locale);
    await mockAdminApi(page, [
      ({ path }) => {
        const m = path.match(/\/integrations\/(\d+)$/);
        return m ? integrations[Number(m[1])] : undefined;
      },
      ({ path }) => (/\/auth-attempts\/?$/.test(path)
        ? paged([attempt(1, 'ACCEPTED', true), attempt(2, 'ACCEPTED', false), attempt(3, 'REJECTED', false)])
        : undefined),
    ]);
    await page.route('**/api/v1/integrations/1/auto-accept', async (route) => {
      const body = route.request().postDataJSON() as { enabled: boolean };
      posts.push(body);
      integrations[1] = { ...integrations[1], autoAcceptEnabled: body.enabled };
      await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(integrations[1]) });
    });

    await test.step('#1 application integration: card, Off by default, Turn on', async () => {
      await page.goto('/integrations/1');
      const card = page.getByTestId('auto-accept-card');
      await expect(card).toContainText(T.title);
      await expect(page.getByTestId('auto-accept-state')).toHaveText(T.off);
      await expect(card.getByRole('button', { name: T.turnOn })).toBeVisible();
      await expect(card).toContainText(T.bounds);
      await shot('card-off');
    });

    await test.step('#2 Turn on asks first, states the residual risk, Cancel changes nothing', async () => {
      await page.getByTestId('auto-accept-card').getByRole('button', { name: T.turnOn }).click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: T.confirmTitle })).toBeVisible();
      await expect(dialog).toContainText(T.warning);
      await shot('confirm');
      await dialog.getByRole('button', { name: T.cancel }).click();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(page.getByTestId('auto-accept-state')).toHaveText(T.off);
      expect(posts).toHaveLength(0);
    });

    await test.step('#3 confirming sends one request and shows On', async () => {
      await page.getByTestId('auto-accept-card').getByRole('button', { name: T.turnOn }).click();
      await page.getByRole('dialog').getByRole('button', { name: T.turnOn }).click();
      await expect(page.getByTestId('auto-accept-state')).toHaveText(T.on);
      expect(posts).toEqual([{ enabled: true }]);
      await shot('card-on');
    });

    await test.step('#4 Turn off is immediate: no dialog, one request, Off', async () => {
      await page.getByTestId('auto-accept-card').getByRole('button', { name: T.turnOff }).click();
      await expect(page.getByTestId('auto-accept-state')).toHaveText(T.off);
      await expect(page.getByRole('dialog')).toHaveCount(0);
      expect(posts).toEqual([{ enabled: true }, { enabled: false }]);
    });

    await test.step('#5 the system integration and a retired one have no card', async () => {
      for (const id of [2, 3]) {
        await page.goto(`/integrations/${id}`);
        await expect(page.getByTestId('app-main').getByText(id === 2 ? 'ezkey-admin' : 'archive').first()).toBeVisible();
        await expect(page.getByTestId('auto-accept-card')).toHaveCount(0);
      }
    });

    await test.step('#5b a retired integration whose flag is still on keeps the card, with Turn off only', async () => {
      await page.goto('/integrations/4');
      const card = page.getByTestId('auto-accept-card');
      await expect(card).toBeVisible();
      await expect(card.getByRole('button', { name: T.turnOff })).toBeVisible();
      await expect(card.getByRole('button', { name: T.turnOn, exact: true })).toHaveCount(0);
    });

    await test.step('#6 attempt list and detail tell automatic from explicit approval', async () => {
      await page.goto('/auth-attempts');
      const rows = page.locator('tbody tr');
      await expect(rows.nth(0)).toContainText(T.auto);
      await expect(rows.nth(1)).toContainText(T.explicit);
      await expect(rows.nth(1)).not.toContainText(T.auto);
      await shot('attempts');
      await rows.nth(0).locator('td').first().click();
      await expect(page.getByRole('dialog')).toContainText(T.auto);
    });

    await test.step('#7 no horizontal scroll at 1024x768; no equal-exposure claim', async () => {
      await page.setViewportSize({ width: 1024, height: 768 });
      await page.goto('/integrations/1');
      await expect(page.getByTestId('auto-accept-card')).toBeVisible();
      const overflow = await page.evaluate(
        () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
      );
      expect(overflow).toBeLessThanOrEqual(0);
      const text = (await page.getByTestId('auto-accept-card').textContent()) ?? '';
      expect(text).not.toMatch(/phishing-resistant|as safe as|aussi sûr|résistant à l'hameçonnage/i);
      await shot('card-1024');
    });
  });
}
