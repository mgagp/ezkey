import { expect, type Locator, test } from '@playwright/test';

import enAdmins from '../../src/locales/en/admins.json' with { type: 'json' };
import enCommon from '../../src/locales/en/common.json' with { type: 'json' };
import enKeys from '../../src/locales/en/encryption-keys.json' with { type: 'json' };
import enTenants from '../../src/locales/en/tenants.json' with { type: 'json' };
import frAdmins from '../../src/locales/fr/admins.json' with { type: 'json' };
import frCommon from '../../src/locales/fr/common.json' with { type: 'json' };
import frKeys from '../../src/locales/fr/encryption-keys.json' with { type: 'json' };
import frTenants from '../../src/locales/fr/tenants.json' with { type: 'json' };
import { injectSession, mockAdminApi, paged } from '../support/mock-admin-api';

/**
 * Library walk: what a person would see break when a shipped npm library regresses. It is the proof
 * behind the npm merge lane (product-docs/global/hygiene/dependabot/README.md § Merge lanes) and has
 * no Walk Gate record. The other walks already fail on broken forms, mutations, cache invalidation,
 * interpolation, language detection and navigation; this one covers what they let through.
 *
 * Expected copy comes from the locale files, so a copy edit never breaks this walk.
 */

const copy = {
  en: { admins: enAdmins, common: enCommon, keys: enKeys, tenants: enTenants },
  fr: { admins: frAdmins, common: frCommon, keys: frKeys, tenants: frTenants },
};

const tenant = (tenantId: number, tenantName: string) => ({
  tenantId,
  tenantName,
  active: true,
  isSystemTenant: false,
  createdAt: '2026-11-20T14:00:00Z',
});

/** Resolves an i18next template the way the app should: `{{name}}` replaced, nothing else. */
const fill = (template: string, values: Record<string, string | number>) =>
  template.replace(/\{\{(\w+)\}\}/g, (_, key: string) => String(values[key]));

/** Size of what the icon really draws: 0 when the component renders nothing or an empty `<svg>`. */
const drawnSize = (svg: Locator) =>
  svg.evaluate((el) => {
    const box = (el as SVGSVGElement).getBBox();
    return Math.min(box.width, box.height);
  });

for (const locale of ['en', 'fr'] as const) {
  const T = copy[locale];

  test(`shipped libraries: tenants list and form (${locale.toUpperCase()})`, async ({ context, page }) => {
    const created: { tenantName?: string }[] = [];
    let releasePage2 = () => {};
    const page2Released = new Promise<void>((resolve) => {
      releasePage2 = resolve;
    });

    await page.setViewportSize({ width: 1280, height: 900 });
    await injectSession(context, locale);
    await mockAdminApi(page, []);
    await page.route('**/api/v1/tenants?**', async (route) => {
      const number = Number(new URL(route.request().url()).searchParams.get('page'));
      if (number === 1) await page2Released;
      const content =
        number === 1
          ? [tenant(21, 'Second page tenant')]
          : [...created.map((c, i) => tenant(90 + i, c.tenantName ?? '')), tenant(1, 'Garage du coin')];
      await route.fulfill({
        json: { content, page: { size: 20, number, totalElements: 21, totalPages: 2 } },
      });
    });
    await page.route('**/api/v1/tenants', async (route) => {
      if (route.request().method() !== 'POST') return route.fallback();
      created.push(route.request().postDataJSON());
      await route.fulfill({ status: 201, json: tenant(90, created[0].tenantName ?? '') });
    });

    await page.goto('/tenants');
    await expect(page.getByRole('cell', { name: 'Garage du coin' })).toBeVisible();
    const refresh = page.getByRole('button', { name: T.tenants.list.refresh, exact: true });
    const create = page.getByRole('button', { name: T.tenants.list.createTenant, exact: true });

    await test.step('lucide-react: sidebar, button and icon-only controls draw an icon', async () => {
      const nav = page.getByTestId('app-sidebar').locator('nav a');
      expect(await nav.count()).toBeGreaterThan(5);
      for (const link of await nav.all()) {
        expect(await drawnSize(link.locator('svg').first())).toBeGreaterThan(5);
      }
      for (const button of [refresh, create, page.getByTestId('app-help-button')]) {
        expect(await drawnSize(button.locator('svg'))).toBeGreaterThan(5);
      }
    });

    await test.step('clsx and tailwind-merge: variant classes apply, a local class wins over the base', async () => {
      // Variant and size come after the first argument of cn(): lost if clsx stops joining.
      await expect(create).toHaveCSS('border-top-width', '2px');
      await expect(create).toHaveCSS('padding-left', '12px');
      const background = (el: Locator) => el.evaluate((node) => getComputedStyle(node).backgroundColor);
      expect(await background(create)).not.toBe(await background(refresh));
      // Base gap-2 (8px) and local gap-1.5 (6px) conflict: only tailwind-merge drops the base one.
      await expect(refresh).toHaveCSS('column-gap', '6px');
    });

    await test.step('react-query: the previous page stays on screen while the next one loads', async () => {
      const requested = page.waitForRequest((r) => /\/tenants\?.*page=1/.test(r.url()));
      await page.getByRole('button', { name: T.common.pagination.next, exact: true }).first().click();
      await requested;
      await expect(page.getByRole('cell', { name: 'Garage du coin' })).toBeVisible();
      releasePage2();
      await expect(page.getByRole('cell', { name: 'Second page tenant' })).toBeVisible();
      await page.getByRole('button', { name: T.common.pagination.prev, exact: true }).first().click();
      await expect(page.getByRole('cell', { name: 'Garage du coin' })).toBeVisible();
    });

    await test.step('zod and react-hook-form: errors block the request, a fixed form sends it once', async () => {
      await create.click();
      const dialog = page.getByRole('dialog');
      const submit = dialog.getByRole('button', { name: T.tenants.create.submit, exact: true });
      await dialog.locator('#t-name').fill('ab');
      await dialog.locator('#t-orgdomain').fill('not a domain');
      await submit.click();
      await expect(dialog.getByText(fill(T.tenants.validation.minChars, { n: 3 }), { exact: true })).toBeVisible();
      await expect(dialog.getByText(T.tenants.validation.validDomain, { exact: true })).toBeVisible();
      expect(created).toHaveLength(0);

      await dialog.locator('#t-name').fill('Boulangerie Léa');
      await dialog.locator('#t-orgdomain').fill('lea.example');
      await dialog.locator('#t-country').selectOption('CA');
      await submit.click();
      await expect(
        page.getByText(fill(T.tenants.create.toastSuccess, { name: 'Boulangerie Léa' }), { exact: true }),
      ).toBeVisible();
      await expect(dialog).toHaveCount(0);
      expect(created).toEqual([
        { tenantName: 'Boulangerie Léa', organizationDomain: 'lea.example', countryCode: 'CA' },
      ]);
      await expect(page.getByRole('cell', { name: 'Boulangerie Léa' })).toBeVisible();

      await create.click();
      await expect(dialog.locator('#t-name')).toHaveValue('');
    });
  });

  test(`shipped libraries: filters, plurals and rich text (${locale.toUpperCase()})`, async ({ context, page }) => {
    const minutesAgo = (minutes: number) => new Date(Date.now() - minutes * 60_000 - 5_000).toISOString();
    const admin = (adminId: number, username: string, lastLoginAt: string) => ({
      adminId,
      username,
      lastLoginAt,
      adminType: 'GLOBAL_ADMIN',
      active: true,
      lifecycleStatus: 'ACTIVE',
      createdAt: '2026-11-20T14:00:00Z',
    });

    await page.setViewportSize({ width: 1280, height: 900 });
    await injectSession(context, locale);
    await mockAdminApi(page, [
      ({ path }) => (/\/tenants\/?$/.test(path) ? paged([tenant(1, 'Garage du coin')]) : undefined),
      ({ path }) =>
        /\/admins\/?$/.test(path)
          ? paged([admin(1, 'one.minute', minutesAgo(1)), admin(2, 'some.minutes', minutesAgo(12))])
          : undefined,
    ]);

    await test.step('react-router: a filter is written to the URL and read back after a reload', async () => {
      await page.goto('/enrollments');
      const status = page.locator('select').filter({ has: page.locator('option[value="VERIFIED"]') });
      await status.selectOption('VERIFIED');
      await expect(page).toHaveURL(/[?&]status=VERIFIED/);
      await page.reload();
      await expect(status).toHaveValue('VERIFIED');
    });

    await test.step('i18next: singular and plural forms', async () => {
      await page.goto('/admins');
      await expect(page.getByRole('row').filter({ hasText: 'one.minute' })).toContainText(
        `(${T.common.date.minutesAgo_one})`,
      );
      await expect(page.getByRole('row').filter({ hasText: 'some.minutes' })).toContainText(
        `(${fill(T.common.date.minutesAgo_other, { count: 12 })})`,
      );
    });

    await test.step('react-hook-form: a watched field unlocks the submit button', async () => {
      await page.getByTestId('admins-new-admin').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByRole('radio', { name: T.admins.create.typeTenant }).check();
      const submit = dialog.getByRole('button', { name: T.admins.create.submit, exact: true });
      await expect(submit).toBeDisabled();
      await dialog.locator('#adm-tenant').selectOption('1');
      await expect(submit).toBeEnabled();
    });

    await test.step('react-i18next: rich text renders its tags as elements', async () => {
      await page.goto('/encryption-keys');
      const title = T.keys.list.sectionHelpTitle;
      await page.getByRole('button', { name: fill(T.common.help.ariaLabel, { title }), exact: true }).first().click();
      const help = page.getByRole('dialog', { name: title, exact: true });
      const source = T.keys.list.help.sectionContent;
      await expect(help).toContainText(source.replace(/<\/?strong>/g, ''));
      await expect(help.locator('strong')).toHaveCount(source.split('<strong>').length - 1);
    });
  });

  test(`shipped libraries: enrollment QR (${locale.toUpperCase()})`, async ({ context, page }) => {
    await context.addInitScript((lng) => localStorage.setItem('ezkey-admin-ui-lang', lng), locale);
    await mockAdminApi(page, [
      ({ path }) => (/\/public\/instance-info$/.test(path) ? { instanceName: 'Walk' } : undefined),
      ({ path, method }) =>
        method === 'POST' && /\/admin\/auth\/activate$/.test(path)
          ? {
              success: true,
              username: 'claire.tremblay',
              enrollmentId: 30,
              enrollmentProofToken: 'ezkey_proof_walk',
              enrollmentChallenge: 731205,
              enrollmentCode: '{"enrollmentProofToken":"ezkey_proof_walk","authUrl":"https://auth.garage.example"}',
            }
          : undefined,
    ]);
    await page.goto('/login');
    await page.getByTestId('login-activation-link').click();
    await page.locator('input[name="activationCode"]').fill('ezkey_activation_walk');
    await page.getByTestId('login-activation-form').locator('button[type="submit"]').click();

    await test.step('qrcode: the image is a QR symbol, not a blank or broken picture', async () => {
      // Shape only. Nothing here decodes it, so this does not prove that a phone reads the payload.
      const image = page.getByTestId('login-activation-success').locator('img[src^="data:image/png"]');
      await expect(image).toBeVisible();
      const symbol = await image.evaluate(async (el) => {
        const img = el as HTMLImageElement;
        await img.decode();
        const canvas = document.createElement('canvas');
        canvas.width = img.naturalWidth;
        canvas.height = img.naturalHeight;
        const ctx = canvas.getContext('2d')!;
        ctx.drawImage(img, 0, 0);
        const { data } = ctx.getImageData(0, 0, canvas.width, canvas.height);
        let dark = 0;
        for (let i = 0; i < data.length; i += 4) if (data[i] < 128) dark += 1;
        return { width: img.naturalWidth, darkShare: dark / (data.length / 4) };
      });
      expect(symbol.width).toBeGreaterThan(200);
      expect(symbol.darkShare).toBeGreaterThan(0.25);
      expect(symbol.darkShare).toBeLessThan(0.6);
    });
  });
}
