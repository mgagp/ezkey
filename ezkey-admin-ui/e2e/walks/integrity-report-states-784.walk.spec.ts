import { expect, test, type Page, type Route } from '@playwright/test';

import { playwrightArtifactPath } from '../support/artifact-path';
import { injectSession, mockAdminApi, type WalkLocale } from '../support/mock-admin-api';

/**
 * Interface gate for #784 PR 3b (mocked Admin API, no stack). One walk, four rows:
 *  1. a capped chain / entry report says "first N of M" on the Integrity screen;
 *  2. a report GET answering 404 shows the "report not kept" hint, with no Reload button and no toast;
 *  3. the AUDIT_INTEGRITY_RUPTURE alert detail shows the alert's own snapshot and a pointer to
 *     Integrity, and starts no verification;
 *  4. the reconcile dialog with a truncated snapshot (more than the 25-item cap) blocks the act:
 *     warning shown, submit disabled even with a valid justification.
 * Step names carry the gate row number.
 */

const HOUR = 3_600_000;
const JOBS = '/audit-logs/integrity/jobs';
const CAP = 25;

const copy = {
  en: {
    chainTruncated: `Showing the first ${CAP} items of each list. Full counts: 60 checkpoint violations, 31 undeclared gaps.`,
    entryTruncated: `Showing the first ${CAP} of 80 entry violations.`,
    notKept: 'The detailed report of this verification was not kept. Run a new verification to see it.',
    reverifyHeading: 'Re-verify this window',
    reverifyHint: 'Use « Investigate in Integrity » to re-verify this window there.',
    investigate: 'Investigate in Integrity',
    entryTruncatedInAlert: `Showing ${CAP} of 80 (truncated in alert snapshot)`,
    reconcileTruncated: 'cannot be reconciled from the screen',
  },
  fr: {
    chainTruncated: `Les ${CAP} premiers éléments de chaque liste sont affichés. Totaux : 60 violations de points de contrôle, 31 lacunes non déclarées.`,
    entryTruncated: `Les ${CAP} premières violations d'entrée sur 80 sont affichées.`,
    notKept:
      "Le rapport détaillé de cette vérification n'a pas été conservé. Lancez une nouvelle vérification pour l'afficher.",
    reverifyHeading: 'Re-vérifier cette période',
    reverifyHint: 'Utilisez « Investiguer dans Intégrité » pour re-vérifier cette période.',
    investigate: 'Investiguer dans Intégrité',
    entryTruncatedInAlert: `${CAP} sur 80 affichés (liste tronquée dans l'alerte)`,
    reconcileTruncated: "ne peut pas être réconciliée depuis l'écran",
  },
} satisfies Record<WalkLocale, Record<string, string>>;

/**
 * A finished verify job, ended 5 h ago so the Integrity page does not auto-run a new one. It carries
 * no chain verdict counters, so the page fetches the job's report on open (a job with counters skips that GET).
 */
function finishedJob(jobId: string, type: 'VERIFY_CHAIN_RANGE' | 'VERIFY_ENTRY_HMAC_RANGE') {
  const ended = Date.now() - 5 * HOUR;
  return {
    jobId,
    type,
    status: 'SUCCEEDED',
    trigger: 'MANUAL',
    startedAt: new Date(ended - 1000).toISOString(),
    finishedAt: new Date(ended).toISOString(),
    scopeFrom: new Date(ended - 24 * HOUR).toISOString(),
    scopeTo: new Date(ended).toISOString(),
  };
}

const violations = (count: number) =>
  Array.from({ length: count }, (_, i) => ({
    auditLogId: 1000 + i,
    eventType: 'USER_CREATED',
    createdAt: '2026-12-01T10:00:00Z',
    reason: 'HMAC mismatch',
    conciliationStatus: 'NONE',
  }));

/** Alert 7: rupture with a capped (25 of 80) entry snapshot. */
const RUPTURE_ALERT = {
  alertId: 7,
  alertType: 'AUDIT_INTEGRITY_RUPTURE',
  severity: 'CRITICAL',
  status: 'OPEN',
  dedupeKey: 'rupture-7',
  occurrenceCount: 1,
  createdAt: '2026-12-01T12:00:00Z',
  lastSeenAt: '2026-12-01T12:00:00Z',
  payload: JSON.stringify({
    windowStart: '2026-12-01T00:00:00Z',
    windowEnd: '2026-12-01T12:00:00Z',
    failBoundary: '2026-12-01T09:00:00Z',
    resumeBoundary: '2026-12-01T11:00:00Z',
    chainStatus: 'CHAIN_INTEGRITY_VIOLATION_DETECTED',
    entryHmacViolationCount: 80,
    entryViolations: { items: violations(CAP), truncated: true, totalCount: 80, returnedCount: CAP },
    chainViolations: { items: [], truncated: false, totalCount: 0, returnedCount: 0 },
  }),
};

test.use({ timezoneId: 'America/Toronto' });

async function openIntegrityWith(
  page: Page,
  context: Parameters<typeof injectSession>[0],
  locale: WalkLocale,
  job: Record<string, unknown>,
  reportRoute: (route: Route) => Promise<void>,
) {
  await page.setViewportSize({ width: 1280, height: 900 });
  await injectSession(context, locale);
  const api = await mockAdminApi(page, [
    ({ path }) => (path === `${JOBS}/current` || path === `${JOBS}/last-verdict` ? job : undefined),
  ]);
  await page.route(`**/api/v1${JOBS}/${job.jobId}/report`, reportRoute);
  await page.goto('/integrity');
  return api;
}

for (const locale of ['en', 'fr'] as const) {
  test(`walk #784 integrity report states (${locale.toUpperCase()})`, async ({ context, page }, testInfo) => {
    const T = copy[locale];
    const shot = (name: string) =>
      page.screenshot({ path: playwrightArtifactPath(testInfo, `walk-784-${locale}-${name}.png`), fullPage: true });
    const check = (row: number, label: string, body: () => Promise<void>) => test.step(`#${row} ${label}`, body);
    // Toasts render as role="alert"; the inline hint is the only other alert on this screen.
    const alerts = () => page.locator('[role="alert"]');

    await check(1, 'a capped chain report says "first N of M" on Integrity', async () => {
      await openIntegrityWith(page, context, locale, finishedJob('job-chain', 'VERIFY_CHAIN_RANGE'), async (route) =>
        route.fulfill({
          status: 200,
          contentType: 'application/json',
          body: JSON.stringify({
            jobId: 'job-chain',
            report: {
              chainReport: {
                totalCheckpoints: 100,
                validCheckpoints: 40,
                invalidCheckpoints: 60,
                archivedCheckpoints: 0,
                intact: false,
                status: 'CHAIN_INTEGRITY_VIOLATION_DETECTED',
              },
              chainViolationsTotal: 60,
              undeclaredGapsTotal: 31,
              cap: CAP,
              truncated: true,
            },
          }),
        }),
      );
      await page.getByTestId('integrity-mode-verify').click();
      const line = page.getByTestId('integrity-chain-report-truncated');
      await expect(line).toBeVisible();
      await expect(line).toHaveText(T.chainTruncated);
      await shot('01-chain-truncated');
    });

    await check(1, 'a capped entry report says "first N of M" on Integrity', async () => {
      await page.unrouteAll({ behavior: 'ignoreErrors' });
      await openIntegrityWith(
        page,
        context,
        locale,
        finishedJob('job-entry', 'VERIFY_ENTRY_HMAC_RANGE'),
        async (route) =>
          route.fulfill({
            status: 200,
            contentType: 'application/json',
            body: JSON.stringify({
              jobId: 'job-entry',
              report: {
                entryReport: {
                  totalEntries: 500,
                  validEntries: 420,
                  invalidEntries: 80,
                  unsignedEntries: 0,
                  intact: false,
                  entryViolations: { items: violations(CAP), truncated: true, totalCount: 80, returnedCount: CAP },
                },
                cap: CAP,
                truncated: true,
              },
            }),
          }),
      );
      await page.getByTestId('integrity-mode-verify').click();
      const line = page.getByTestId('integrity-entry-report-truncated');
      await expect(line).toBeVisible();
      await expect(line).toHaveText(T.entryTruncated);
      await shot('02-entry-truncated');
    });

    await check(2, 'a 404 report shows the "not kept" hint: no Reload button, no toast', async () => {
      await page.unrouteAll({ behavior: 'ignoreErrors' });
      let reportGets = 0;
      await openIntegrityWith(page, context, locale, finishedJob('job-old', 'VERIFY_CHAIN_RANGE'), async (route) => {
        reportGets += 1;
        await route.fulfill({
          status: 404,
          contentType: 'application/problem+json',
          body: JSON.stringify({ type: 'about:blank', title: 'Not Found', status: 404 }),
        });
      });
      const hint = page.getByTestId('integrity-report-hydrate-failed');
      await expect(hint).toBeVisible();
      await expect(hint).toContainText(T.notKept);
      await expect(page.getByTestId('integrity-report-reload')).toHaveCount(0);
      await expect(page.getByTestId('integrity-chain-report-truncated')).toHaveCount(0);
      await expect(alerts(), 'only the inline hint, no toast').toHaveCount(1);
      // Terminal: no retry loop. The dev server's Strict Mode may double the first GET; it never grows.
      const afterHint = reportGets;
      await page.waitForTimeout(1500);
      expect(reportGets, 'no retry after the 404').toBe(afterHint);
      expect(reportGets).toBeLessThanOrEqual(2);
      await shot('03-not-kept');
    });

    await check(3, 'rupture alert detail: snapshot + pointer to Integrity, no verification', async () => {
      await page.unrouteAll({ behavior: 'ignoreErrors' });
      await injectSession(context, locale);
      const writes: string[] = [];
      const jobCalls: string[] = [];
      page.on('request', (req) => {
        const path = new URL(req.url()).pathname;
        if (!path.startsWith('/api/v1/')) return;
        if (req.method() !== 'GET') writes.push(`${req.method()} ${path}`);
        if (path.includes('/integrity/') || path.includes('verify')) jobCalls.push(`${req.method()} ${path}`);
      });
      await mockAdminApi(page, [({ path }) => (path === '/alerts/7' ? RUPTURE_ALERT : undefined)]);
      await page.goto('/alerts/7');

      const block = page.getByTestId('alert-reverify-in-integrity');
      await expect(block).toBeVisible();
      await expect(block).toContainText(T.reverifyHeading);
      await expect(block).toContainText(T.reverifyHint);
      // The alert's own snapshot is listed (first and last of the 25), with its truncation note.
      await expect(page.getByText('#1000 — HMAC mismatch')).toBeVisible();
      await expect(page.getByText(`#${1000 + CAP - 1} — HMAC mismatch`)).toBeVisible();
      await expect(page.getByText(T.entryTruncatedInAlert)).toBeVisible();
      const investigate = page.getByRole('link', { name: T.investigate });
      await expect(investigate).toBeVisible();
      await expect(investigate).toHaveAttribute('href', /^\/integrity\?.*source=integrity-alert/);
      // Opening the alert starts nothing: no write, and no Integrity job or verify call at all.
      await page.waitForLoadState('networkidle');
      expect(writes, 'no write request').toEqual([]);
      expect(jobCalls, 'no integrity job / verify request').toEqual([]);
      await shot('04-alert-detail');
    });

    await check(4, 'reconcile dialog with a truncated snapshot: blocked, warning shown', async () => {
      await page.unrouteAll({ behavior: 'ignoreErrors' });
      await mockAdminApi(page, [
        ({ path }) => (path === '/alerts/7' ? RUPTURE_ALERT : undefined),
        ({ path }) =>
          path === `${JOBS}/current` || path === `${JOBS}/last-verdict`
            ? finishedJob('job-x', 'VERIFY_CHAIN_RANGE')
            : undefined,
      ]);
      const reconcilePosts: string[] = [];
      page.on('request', (req) => {
        if (req.method() === 'POST' && req.url().includes('reconcile')) reconcilePosts.push(req.url());
      });
      await page.goto('/integrity?action=reconcile&alertId=7');

      const dialog = page.getByRole('dialog');
      await expect(dialog).toBeVisible();
      const warning = page.getByTestId('integrity-reconcile-truncated');
      await expect(warning).toBeVisible();
      await expect(warning).toContainText(T.reconcileTruncated);
      const submit = dialog.locator('button[type="submit"]');
      await dialog.locator('#integrity-reconcile-just').fill('Investigated, long enough justification');
      await expect(submit).toBeDisabled();
      await submit.click({ force: true });
      expect(reconcilePosts, 'no reconcile request is sent').toEqual([]);
      await shot('05-reconcile-blocked');
    });
  });
}
