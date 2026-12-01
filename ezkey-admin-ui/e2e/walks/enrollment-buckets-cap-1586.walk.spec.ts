import { expect, test } from '@playwright/test';

import { playwrightArtifactPath } from '../support/artifact-path';
import { injectSession, mockAdminApi, type WalkLocale } from '../support/mock-admin-api';

/**
 * Walk Gate WALK-2026-11-30-enrollment-buckets-cap-1586 (PR #1586, block E): the enrollment status
 * buckets read at most 100 rows per status (Admin API maximum) and warn when a status holds more.
 * Record: product-docs/global/backlog/walk-gates/WALK-2026-11-30-enrollment-buckets-cap-1586.md.
 * Step names carry the checklist row number; captures land next to the test output.
 */

const API_MAX = 100;

const integrations = [
  { id: 1, code: 'portail-rh', name: 'Portail RH', integrationName: 'Portail RH', isSystemIntegration: false, active: true, tenantId: 1 },
];

function enrollment(status: string, n: number) {
  return {
    enrollmentId: n,
    enrollmentName: `${status.toLowerCase()}-${n}`,
    userIdentifier: `user${n}`,
    enrollmentStatus: status,
    enrollmentActive: true,
    operational: status === 'VERIFIED',
    integrationId: 1,
    integrationName: 'Portail RH',
    isSystemIntegration: false,
    tenantId: 1,
    tenantName: 'Garage du coin',
    createdAt: new Date(Date.UTC(2026, 10, 1) + n * 60_000).toISOString(),
    lastUsedAt: null,
    authAttemptChallengeRequired: false,
  };
}

/** Serves `total` rows for a status the way the Admin API does: at most `size` (≤ 100) per page. */
function statusPage(status: string, total: number, url: URL) {
  const size = Number(url.searchParams.get('size') ?? '20');
  const page = Number(url.searchParams.get('page') ?? '0');
  const served = Math.max(0, Math.min(size, API_MAX, total - page * size));
  const content = Array.from({ length: served }, (_, i) => enrollment(status, page * size + i + 1));
  return {
    content,
    page: { size, number: page, totalElements: total, totalPages: Math.ceil(total / size) },
  };
}

const copy = {
  en: {
    banner: `More rows exist than this view can show: it lists the ${API_MAX} most recent per status and may be incomplete. Filter by integration, or use the Status filter to page through every row.`,
  },
  fr: {
    banner: `Il existe plus de lignes que cette vue ne peut en afficher : elle montre les ${API_MAX} plus récentes par statut et peut être incomplète. Filtrez par intégration, ou utilisez le filtre Statut pour parcourir toutes les lignes.`,
  },
} satisfies Record<WalkLocale, { banner: string }>;

for (const locale of ['en', 'fr'] as const) {
  test(`walk #1586 enrollment buckets cap (${locale.toUpperCase()})`, async ({ context, page }, testInfo) => {
    const T = copy[locale];
    const shot = (name: string) =>
      page.screenshot({ path: playwrightArtifactPath(testInfo, `walk-1586-${locale}-${name}.png`), fullPage: true });
    const check = (row: number, label: string, body: () => Promise<void>) =>
      test.step(`#${row} ${label}`, body);

    const totals: Record<string, number> = {};
    const requestedSizes: number[] = [];

    await page.setViewportSize({ width: 1280, height: 900 });
    await injectSession(context, locale);
    await mockAdminApi(page, [
      ({ path }) => (/\/integrations\/?$/.test(path) ? { content: integrations, page: { size: 20, number: 0, totalElements: 1, totalPages: 1 } } : undefined),
      ({ path, url }) => {
        if (!/\/enrollments\/?$/.test(path)) return undefined;
        const status = url.searchParams.get('status') ?? '';
        requestedSizes.push(Number(url.searchParams.get('size') ?? '20'));
        return statusPage(status, totals[status] ?? 0, url);
      },
    ]);
    const banner = page.getByRole('alert').filter({ hasText: T.banner });

    const openBucket = async (bucket: string, counts: Record<string, number>) => {
      for (const key of Object.keys(totals)) delete totals[key];
      Object.assign(totals, counts);
      await page.goto(`/enrollments?bucket=${bucket}`);
      await page.waitForLoadState('networkidle');
    };

    await openBucket('invalid', { INVALID: 0 });
    await check(1, 'bucket with 0 rows: no banner', async () => {
      await expect.soft(banner).toHaveCount(0);
    });
    await shot('01-bucket-0');

    await openBucket('invalid', { INVALID: 100 });
    await check(2, 'bucket with exactly 100 rows: no banner', async () => {
      await expect.soft(page.getByText('invalid-1', { exact: true }).or(page.getByText('invalid-100', { exact: true })).first()).toBeVisible();
      await expect.soft(banner).toHaveCount(0);
    });
    await shot('02-bucket-100');

    await openBucket('invalid', { INVALID: 101 });
    await check(3, 'bucket with 101 rows: banner names 100', async () => {
      await expect.soft(banner).toHaveCount(1);
    });
    await shot('03-bucket-101');

    await openBucket('invalid', { INVALID: 650 });
    await check(4, 'bucket with more than 500 rows: banner, no error page', async () => {
      await expect.soft(banner).toHaveCount(1);
      await expect.soft(page.getByText('invalid-1', { exact: true }).or(page.getByText('invalid-100', { exact: true })).first()).toBeVisible();
    });
    await shot('04-bucket-650');

    await openBucket('inProgress', { CREATED: 40, BOUND: 101 });
    await check(5, 'combined bucket (CREATED 40 + BOUND 101): banner', async () => {
      await expect.soft(banner).toHaveCount(1);
    });
    await shot('05-combined-bucket');

    await openBucket('unavailable', { INVALID: 101, REVOKED: 0 });
    await check(7, 'unavailable bucket: same most-recent banner', async () => {
      await expect.soft(banner).toHaveCount(1);
    });

    await openBucket('revoked', { REVOKED: 101 });
    await check(8, 'revoked bucket: same most-recent banner', async () => {
      await expect.soft(banner).toHaveCount(1);
    });

    await check(6, 'network: no enrollment list request asks for more than 100 rows', async () => {
      expect.soft(requestedSizes.length).toBeGreaterThan(0);
      expect.soft(requestedSizes.filter((s) => s > API_MAX)).toEqual([]);
    });
  });
}
