// Demo Login — the sign-in flow: application user lookup, then Ezkey through the TypeScript SDK.

import { randomBytes } from 'node:crypto';
import { type BrowserLogin, EzkeyIntegrationClient, EzkeyIntegrationError } from 'ezkey-javascript-sdk';
import type { DemoLoginDb, User } from './db.ts';
import { log } from './log.ts';

/** What the browser is told when a sign-in cannot go on. Codes are stable; the UI translates them. */
export type LoginErrorCode =
  | 'invalid-request'
  | 'account-unavailable'
  | 'enrollment-unavailable'
  | 'enrollment-other-integration'
  | 'attempt-pending'
  | 'cooldown'
  | 'rate-limited'
  | 'not-configured'
  | 'configuration-error'
  | 'service-unavailable'
  | 'login-not-found'
  | 'unexpected';

export class LoginError extends Error {
  readonly code: LoginErrorCode;
  readonly httpStatus: number;

  constructor(code: LoginErrorCode, httpStatus: number, message?: string) {
    super(message ?? code);
    this.code = code;
    this.httpStatus = httpStatus;
  }
}

export interface LoginStarted {
  loginId: string;
  challengeCode: number;
  expiresAt: string;
  timeoutSeconds: number;
  /** The sign-in QR as a `data:image/svg+xml` URL, shown next to the code (the code stays). Never logged. */
  qrImage: string | null;
}

export type LoginOutcome =
  | { state: 'pending'; read: boolean }
  | { state: 'approved'; user: User; browser: BrowserLogin; consume: () => boolean }
  | { state: 'refused' }
  | { state: 'invalid' }
  | { state: 'expired' };

interface PendingLogin {
  browser: BrowserLogin;
  userId: number;
  username: string;
  authAttemptId: number;
  expiresAtMs: number;
  /** SHA-256 of the cookie nonce of the browser that started the login. */
  bindingHash: string;
}

/** Subset of the SDK client the flow uses (lets tests supply a fake). */
export type IntegrationClient = Pick<
  EzkeyIntegrationClient,
  'createAuthAttemptByUserIdentifier' | 'waitForAuthAttempt' | 'cancelAuthAttempt'
>;

const MAX_PENDING_LOGINS = 1000;
const WAIT_SLICE_SECONDS = 25;
const USERNAME_MAX = 128;

export class LoginFlow {
  private readonly pending = new Map<string, PendingLogin>();
  private readonly db: DemoLoginDb;
  private readonly ezkey: IntegrationClient | null;
  private readonly ttlSeconds: number;

  constructor(db: DemoLoginDb, ezkey: IntegrationClient | null, ttlSeconds: number) {
    this.db = db;
    this.ezkey = ezkey;
    this.ttlSeconds = ttlSeconds;
  }

  get configured(): boolean {
    return this.ezkey != null;
  }

  async start(rawUsername: unknown, beginBrowser: (username: string) => Promise<BrowserLogin>,
    bindingHash: string,
  ): Promise<LoginStarted> {
    const username = typeof rawUsername === 'string' ? rawUsername.trim() : '';
    if (!username || username.length > USERNAME_MAX) throw new LoginError('invalid-request', 400);

    // The application owns its users: a name it does not know never reaches Ezkey.
    const account = this.db.findLoginAccount(username);
    if (!account?.user.active) {
      log.info('login_refused_by_app', { reason: account ? 'user-inactive' : 'user-unknown' });
      throw new LoginError('account-unavailable', 403);
    }
    const { user, generation } = account;
    if (!this.ezkey) {
      log.error('login_not_configured', { hint: 'set EZKEY_INTEGRATION_KEY and EZKEY_SECRET_KEY' });
      throw new LoginError('not-configured', 503);
    }

    this.sweep();
    if (this.pending.size >= MAX_PENDING_LOGINS) throw new LoginError('rate-limited', 429);

    const browser = await beginBrowser(user.username);
    // A removal and recreation can reuse both the name and the SQLite row id.
    if (browser.username !== user.username || browser.generation !== generation) {
      throw new LoginError('account-unavailable', 403);
    }
    const knownBrowser = browser.knownBrowser;
    if (!bindingHash) throw new LoginError('invalid-request', 400);

    let created;
    try {
      created = await this.ezkey.createAuthAttemptByUserIdentifier(user.ezkeyUserIdentifier, {
        ttlSeconds: this.ttlSeconds,
        ...(knownBrowser ? { knownBrowser: true } : {}),
      });
    } catch (err) {
      throw mapEzkeyError(err, 'create', user.username);
    }

    // Every attempt carries a code (#1649). Without one the person cannot approve: withdraw and fail.
    const challengeCode = created.authAttemptChallenge;
    if (challengeCode == null) {
      log.warn('login_without_challenge', { user: user.username, authAttemptId: created.authAttemptId });
      await this.ezkey.cancelAuthAttempt(created.authAttemptId).catch(() => undefined);
      throw new LoginError('unexpected', 500);
    }

    const loginId = randomBytes(24).toString('base64url');
    const expiresAtMs = Date.parse(created.expiresAt);
    if (!Number.isFinite(expiresAtMs)) {
      await this.ezkey.cancelAuthAttempt(created.authAttemptId).catch(() => undefined);
      throw new LoginError('unexpected', 500);
    }
    this.pending.set(loginId, {
      userId: user.id,
      username: user.username,
      authAttemptId: created.authAttemptId,
      expiresAtMs,
      browser,
      bindingHash,
    });
    log.info('login_started', { user: user.username, authAttemptId: created.authAttemptId });
    return {
      loginId,
      challengeCode,
      expiresAt: new Date(expiresAtMs).toISOString(),
      timeoutSeconds: created.timeoutSeconds,
      qrImage: toImageUrl(created.authAttemptQrSvg),
    };
  }

  /** Long-polls Ezkey for at most WAIT_SLICE_SECONDS; the browser calls again while pending. */
  async wait(loginId: string, bindingHash: string | null): Promise<LoginOutcome> {
    const login = this.pending.get(loginId);
    if (!login || login.bindingHash !== bindingHash || !this.ezkey) throw new LoginError('login-not-found', 404);

    const remaining = Math.ceil((login.expiresAtMs - Date.now()) / 1000);
    if (remaining <= 0) {
      this.pending.delete(loginId);
      return { state: 'expired' };
    }
    const slice = Math.min(WAIT_SLICE_SECONDS, remaining);
    let result;
    try {
      result = await this.ezkey.waitForAuthAttempt(login.authAttemptId, { timeoutSeconds: slice, pollingSeconds: 1 });
    } catch (err) {
      this.pending.delete(loginId);
      throw mapEzkeyError(err, 'wait', login.username);
    }

    // Only one waiter may consume the approval. Cancellation also invalidates an in-flight wait.
    if (this.pending.get(loginId) !== login) throw new LoginError('login-not-found', 404);
    if (Date.now() >= login.expiresAtMs) {
      this.pending.delete(loginId);
      log.info('login_expired', { user: login.username, authAttemptId: login.authAttemptId, by: 'app-clock' });
      return { state: 'expired' };
    }
    switch (result.status) {
      case 'ACCEPTED': {
        const user = this.db.findUserById(login.userId);
        if (!user || !user.active) {
          this.pending.delete(loginId);
          // Deactivated or removed while the user was approving: the application still decides.
          log.info('login_refused_by_app', { reason: 'user-changed-during-login', user: login.username });
          throw new LoginError('account-unavailable', 403);
        }
        // A cancellation may still arrive while Web Crypto prepares the browser check.
        // Only the final synchronous transaction may consume this pending login.
        const consume = () => {
          if (this.pending.get(loginId) !== login) throw new LoginError('login-not-found', 404);
          this.pending.delete(loginId);
          // Ezkey preserves ACCEPTED after expiry. Check the deadline inside the write lock,
          // after all waits and cookie hashing, before touching trust or issuing a session.
          return Date.now() < login.expiresAtMs;
        };
        return { state: 'approved', user, browser: login.browser, consume };
      }
      case 'REJECTED':
        this.pending.delete(loginId);
        log.info('login_rejected', { user: login.username, authAttemptId: login.authAttemptId });
        return { state: 'refused' };
      case 'INVALID':
        this.pending.delete(loginId);
        log.info('login_invalid', { user: login.username, authAttemptId: login.authAttemptId });
        return { state: 'invalid' };
      case 'EXPIRED':
        this.pending.delete(loginId);
        log.info('login_expired', { user: login.username, authAttemptId: login.authAttemptId });
        return { state: 'expired' };
      default:
        return { state: 'pending', read: result.status === 'READ' };
    }
  }

  async cancel(loginId: string, bindingHash: string | null): Promise<void> {
    const login = this.pending.get(loginId);
    if (!login || login.bindingHash !== bindingHash || !this.ezkey) throw new LoginError('login-not-found', 404);
    this.pending.delete(loginId);
    try {
      await this.ezkey.cancelAuthAttempt(login.authAttemptId);
      log.info('login_cancelled', { user: login.username, authAttemptId: login.authAttemptId });
    } catch (err) {
      // Already final (409) or gone: nothing left to cancel. Keep it observable.
      const status = err instanceof EzkeyIntegrationError ? err.status : -1;
      log.warn('login_cancel_failed', { user: login.username, authAttemptId: login.authAttemptId, status });
    }
  }

  private sweep(): void {
    const cutoff = Date.now() - 60_000;
    for (const [id, login] of this.pending) {
      if (login.expiresAtMs < cutoff) this.pending.delete(id);
    }
  }
}

const MAX_QR_SVG_CHARS = 64 * 1024;

/** The SVG comes from the Ezkey server we call with our API key; shown as an <img>, so it cannot run script. */
function toImageUrl(svg: string | null | undefined): string | null {
  if (typeof svg !== 'string' || svg.length === 0 || svg.length > MAX_QR_SVG_CHARS || !svg.includes('<svg')) return null;
  return `data:image/svg+xml;base64,${Buffer.from(svg, 'utf8').toString('base64')}`;
}

/** Turns an SDK error into what the browser may see; the precise cause goes to the log. */
export function mapEzkeyError(err: unknown, step: 'create' | 'wait', username: string): LoginError {
  if (!(err instanceof EzkeyIntegrationError)) {
    log.error('ezkey_call_failed', { step, user: username, error: (err as Error)?.message ?? String(err) });
    return new LoginError('unexpected', 500);
  }
  const type = err.problemType ?? '';
  log.warn('ezkey_call_refused', { step, user: username, status: err.status, problemType: type || null, detail: err.detail });

  if (err.status === 0) return new LoginError('service-unavailable', 503);
  if (err.status === 401) return new LoginError('configuration-error', 503);
  if (err.status === 429) return new LoginError('rate-limited', 429);
  if (err.status === 403) return new LoginError('enrollment-other-integration', 403);
  if (err.status === 409) {
    return type.includes('cooldown') || type.includes('suspended')
      ? new LoginError('cooldown', 409)
      : new LoginError('attempt-pending', 409);
  }
  if (err.status === 400 || err.status === 404 || err.status === 422) {
    return new LoginError('enrollment-unavailable', 409);
  }
  if (err.status >= 500) return new LoginError('service-unavailable', 503);
  return new LoginError('unexpected', 500);
}
