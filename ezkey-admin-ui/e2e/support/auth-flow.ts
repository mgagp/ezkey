import { expect, type BrowserContext, type Page } from '@playwright/test';
import { testEnv } from './test-env';

const DEMO_DEVICE_PENDING_TIMEOUT_MS = 55_000;
/** Safety net when Auth API runs without `docker-test` (prod-like pending rate limit ~10/min). */
const DEMO_DEVICE_PENDING_INTERVAL_MS = 6_000;

/**
 * Auth URLs of the Demo Device enrollments to watch.
 *
 * The Demo Device is shared state: specs may bind more enrollments to it (#1271 does), and its
 * home list groups rows by tenant, so the first row is not necessarily `admin.docker`. Without a
 * pin we watch every row and stop on the one that receives the request.
 */
async function demoDeviceAuthUrls(demoPage: Page): Promise<string[]> {
  await demoPage.goto(`${testEnv.demoDeviceUrl}/phone/ezkey`);

  const links = testEnv.demoDeviceTestEnrollmentId
    ? demoPage.locator(
        `[data-testid="demo-device-enrollment-link"][data-enrollment-id="${testEnv.demoDeviceTestEnrollmentId}"]`,
      )
    : demoPage.getByTestId('demo-device-enrollment-link');

  await expect(links.first()).toBeVisible({ timeout: 30_000 });

  const hrefs = await links.evaluateAll((elements) =>
    elements.map((element) => element.getAttribute('href') ?? ''),
  );
  if (hrefs.some((href) => href.trim() === '')) {
    throw new Error('A Demo Device enrollment link is missing its href attribute.');
  }
  return hrefs.map((href) => new URL(href, testEnv.demoDeviceUrl).toString());
}

/** Types the code from the login screen on the Demo Device; its pull selects the attempt (#1651). */
async function typeCodeOnDemoDevice(demoPage: Page, code: string): Promise<void> {
  await demoPage.getByTestId('demo-device-code-input').fill(code);
  await demoPage.getByTestId('demo-device-auth-recheck').click();
}

async function openDemoDevicePendingRequest(demoPage: Page, code: string): Promise<void> {
  const authUrls = await demoDeviceAuthUrls(demoPage);
  const deadline = Date.now() + DEMO_DEVICE_PENDING_TIMEOUT_MS;

  while (Date.now() < deadline) {
    for (const authUrl of authUrls) {
      await demoPage.goto(authUrl);
      await typeCodeOnDemoDevice(demoPage, code);
      if (await demoPage.getByTestId('demo-device-auth-pending').isVisible().catch(() => false)) {
        return;
      }
    }
    await demoPage.waitForTimeout(DEMO_DEVICE_PENDING_INTERVAL_MS);
  }

  throw new Error(
    `The Demo Device never reached a pending authentication request on any of its ${authUrls.length} enrollment(s). Confirm clean-start completed and the demo-device is pre-seeded.`,
  );
}

/** Starts a sign-in and returns the code the login screen shows. */
export async function startPasswordlessLogin(
  adminPage: Page,
  username: string = testEnv.adminUsername,
): Promise<string> {
  await adminPage.goto('/login');
  await expect(adminPage.getByTestId('login-page')).toBeVisible();
  await adminPage.getByTestId('login-username-input').fill(username);

  await adminPage.getByTestId('login-submit-button').click();
  await expect(adminPage.getByTestId('login-waiting-state')).toBeVisible({ timeout: 20_000 });
  const code = adminPage.getByTestId('login-challenge-code');
  await expect(code).toHaveText(/^\d{2,6}$/);
  return (await code.innerText()).trim();
}

/** The pull already used the code; the card echoes it, and Approve sends it back (#1651). */
async function approveWithCode(demoPage: Page, code: string): Promise<void> {
  await expect(demoPage.getByTestId('demo-device-code-echo')).toContainText(code);
  await demoPage.getByTestId('demo-device-approve-button').click();
}

/**
 * Signs in through the login page as an administrator a spec just enrolled on the Demo Device,
 * approving on that enrollment. Use a fresh page: the session lives in the tab's sessionStorage.
 */
export async function loginAsEnrolledAdmin(
  adminPage: Page,
  context: BrowserContext,
  username: string,
  enrollmentId: number,
): Promise<void> {
  const code = await startPasswordlessLogin(adminPage, username);

  const demoPage = await context.newPage();
  await expect(async () => {
    await demoPage.goto(`${testEnv.demoDeviceUrl}/phone/ezkey/enrollments/${enrollmentId}/auth`);
    await typeCodeOnDemoDevice(demoPage, code);
    await expect(demoPage.getByTestId('demo-device-auth-pending')).toBeVisible({ timeout: 1_000 });
  }).toPass({ timeout: 30_000 });
  await approveWithCode(demoPage, code);
  await expect(demoPage.getByTestId('demo-device-result-success')).toBeVisible();
  await demoPage.close();

  await expect(adminPage).toHaveURL(/\/dashboard$/, { timeout: 60_000 });
  await expect(adminPage.getByTestId('app-shell')).toBeVisible();
}

export async function loginViaDemoDevice(
  adminPage: Page,
  context: BrowserContext,
  decision: 'approve' | 'deny',
): Promise<Page> {
  const code = await startPasswordlessLogin(adminPage, testEnv.adminUsername);

  const demoPage = await context.newPage();
  await openDemoDevicePendingRequest(demoPage, code);

  if (decision === 'approve') {
    await approveWithCode(demoPage, code);
    await expect(demoPage.getByTestId('demo-device-auth-result')).toBeVisible();
    await expect(demoPage.getByTestId('demo-device-result-success')).toBeVisible();
    await demoPage.getByTestId('demo-device-back-to-enrollments').click();
    await expect(demoPage).toHaveURL(/\/phone\/ezkey\/?$/);
    await expect(adminPage).toHaveURL(/\/dashboard$/, { timeout: 60_000 });
    await expect(adminPage.getByTestId('app-shell')).toBeVisible();
  } else {
    await demoPage.getByTestId('demo-device-deny-button').click();
    await expect(demoPage.getByTestId('demo-device-auth-result')).toBeVisible();
    await expect(demoPage.getByTestId('demo-device-result-denied')).toBeVisible();
    await demoPage.getByTestId('demo-device-back-to-enrollments').click();
    await expect(demoPage).toHaveURL(/\/phone\/ezkey\/?$/);
    await expect(adminPage.getByTestId('login-rejected-state')).toBeVisible({ timeout: 60_000 });
  }

  return demoPage;
}
