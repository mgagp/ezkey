import { expect, test } from '@playwright/test';

import { playwrightArtifactPath } from '../support/artifact-path';
import { injectSession, mockAdminApi, paged, type WalkLocale } from '../support/mock-admin-api';

/**
 * Interface gate for #1581 (PR 1794): the operator alert AUDIT_WRITE_FAILED, end to end on the
 * Admin UI. One test.step per gate row; the Admin API is mocked (ezkey-admin-ui/AGENTS.md § Walk
 * Gate walks). The backend half (raise, touch, resolve, reopen on PostgreSQL) is proven by
 * AuditWriteFailedAlertPostgresTest in ezkey-core, and the raise (revoked INSERT grant, login 200, one open alert) is
 * proven by the Postgres test AuditWriteFailedAlertPostgresTest.
 *
 *  #1 the open alert is in the list under its own label, with a one-line summary
 *  #2 selecting it opens the detail with "What happened" (event, cause, count) and no raw JSON
 *  #3 the detail says what to do: logs, cause by SQLSTATE, verify, resolve; it links to the audit log
 *  #4 resolving with a note posts the note and the alert closes (status, who, reason)
 *  #5 the resolve form is gone once closed, and the list under the Open filter no longer has it
 */

const ALERT_ID = 77;
const NOTE = 'Grants restored; 12 entries lost between 14:02 and 14:20.';

const copy = {
  en: {
    type: 'Audit entry not recorded',
    summary: 'ADMIN_LOGIN not recorded · PSQLException · 3 lost since the previous report',
    whatHappened: 'What happened',
    meaning: 'its audit entry was not stored',
    stepLogs: 'Audit entry lost (fail-open)',
    stepCause: '42501',
    openAuditLog: 'Open the audit log',
    resolve: 'Mark as resolved',
    manualHeading: 'Manual resolution',
    resolved: 'Resolved',
  },
  fr: {
    type: "Entrée d'audit non enregistrée",
    summary: 'ADMIN_LOGIN non enregistré · PSQLException · 3 perdue(s) depuis le signalement précédent',
    whatHappened: "Ce qui s'est passé",
    meaning: "son entrée d'audit n'a pas été enregistrée",
    stepLogs: 'Audit entry lost (fail-open)',
    stepCause: '42501',
    openAuditLog: "Ouvrir le journal d'audit",
    resolve: 'Marquer comme résolue',
    manualHeading: 'Résolution manuelle',
    resolved: 'Résolue',
  },
} satisfies Record<WalkLocale, Record<string, string>>;

for (const locale of ['en', 'fr'] as const) {
  test(`walk #1581 audit write failed alert (${locale.toUpperCase()})`, async ({ context, page }, testInfo) => {
    const T = copy[locale];
    const shot = (name: string) =>
      page.screenshot({ path: playwrightArtifactPath(testInfo, `walk-1581-${locale}-${name}.png`), fullPage: true });
    const check = (row: number, label: string, body: () => Promise<void>) => test.step(`#${row} ${label}`, body);

    await page.setViewportSize({ width: 1280, height: 1100 });
    await injectSession(context, locale);

    const now = new Date().toISOString();
    const alert: Record<string, unknown> = {
      alertId: ALERT_ID,
      alertType: 'AUDIT_WRITE_FAILED',
      severity: 'WARNING',
      status: 'OPEN',
      dedupeKey: 'AUDIT_WRITE_FAILED',
      payload: JSON.stringify({ eventType: 'ADMIN_LOGIN', error: 'PSQLException', absorbed: 3 }),
      occurrenceCount: 1,
      createdAt: now,
      lastSeenAt: now,
    };
    const resolveBodies: string[] = [];

    await mockAdminApi(page, [
      ({ method, path, url }) => {
        if (method !== 'GET') return undefined;
        if (path === `/alerts/${ALERT_ID}`) return alert;
        if (path === '/alerts') {
          const wantsOpen = url.searchParams.get('status') === 'OPEN';
          return paged(wantsOpen && alert.status !== 'OPEN' ? [] : [alert]);
        }
        return undefined;
      },
    ]);
    // Registered after the generic mock, so it answers first.
    await page.route(`**/api/v1/alerts/${ALERT_ID}/resolve`, async (route) => {
      resolveBodies.push(route.request().postData() ?? '');
      Object.assign(alert, {
        status: 'RESOLVED',
        resolvedAt: new Date().toISOString(),
        resolvedByAdminId: 1,
        resolutionReason: 'MANUAL',
      });
      await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(alert) });
    });

    await check(1, 'the open alert is in the list with its label and summary', async () => {
      await page.goto('/alerts');
      const row = page.getByRole('row').filter({ hasText: T.type });
      await expect.soft(row).toBeVisible();
      await expect.soft(row).toContainText(T.summary);
      await shot('1-list');
    });

    await check(2, 'the detail says what happened, without raw JSON', async () => {
      await page.getByRole('row').filter({ hasText: T.type }).click();
      await expect(page).toHaveURL(new RegExp(`/alerts/${ALERT_ID}$`));
      const view = page.getByTestId('audit-write-failed-view');
      await expect.soft(page.getByText(T.whatHappened, { exact: true })).toBeVisible();
      await expect.soft(view).toContainText('ADMIN_LOGIN');
      await expect.soft(view).toContainText('PSQLException');
      await expect.soft(view).toContainText(T.meaning);
      expect.soft(await page.locator('pre').count()).toBe(0);
      await shot('2-detail');
    });

    await check(3, 'the detail gives the corrective steps and a link to the audit log', async () => {
      const view = page.getByTestId('audit-write-failed-view');
      await expect.soft(view.getByRole('listitem')).toHaveCount(4);
      await expect.soft(view).toContainText(T.stepLogs);
      await expect.soft(view).toContainText(T.stepCause);
      await expect.soft(view.getByRole('link', { name: T.openAuditLog })).toHaveAttribute('href', '/audit-logs');
    });

    await check(4, 'resolving with a note posts the note and closes the alert', async () => {
      await expect.soft(page.getByText(T.manualHeading, { exact: true })).toBeVisible();
      await page.getByRole('textbox').fill(NOTE);
      await page.getByRole('button', { name: T.resolve }).click();
      await expect.poll(() => resolveBodies.length).toBe(1);
      expect.soft(JSON.parse(resolveBodies[0])).toEqual({ note: NOTE });
      await expect.soft(page.getByText(T.resolved, { exact: true }).first()).toBeVisible();
      await expect.soft(page.getByText('#1', { exact: true })).toBeVisible();
      await shot('4-resolved');
    });

    await check(5, 'no resolve form once closed; the Open list no longer has it', async () => {
      await expect.soft(page.getByRole('button', { name: T.resolve })).toHaveCount(0);
      await expect.soft(page.getByText(T.manualHeading, { exact: true })).toHaveCount(0);
      await page.goto('/alerts');
      await page.getByRole('combobox').first().selectOption('OPEN');
      await expect.soft(page.getByRole('row').filter({ hasText: T.type })).toHaveCount(0);
      await shot('5-open-list');
    });
  });
}
