import type { TFunction } from 'i18next';
import { ApiError } from '@/lib/api-client';
import { EZKEY_PROBLEM_TYPE_BASE } from '@/lib/api-error-i18n';

const RATE_LIMIT_TYPE = `${EZKEY_PROBLEM_TYPE_BASE}/admin/rate-limit-exceeded`;

/**
 * True when login or passwordless-wait was refused with {@code admin/rate-limit-exceeded}.
 *
 * @param error caught API error
 * @returns whether the login page should show the sign-in rate-limit warning
 */
export function isLoginRateLimitError(error: unknown): boolean {
  return error instanceof ApiError && error.problemDetail?.type === RATE_LIMIT_TYPE;
}

/**
 * Warning sentence for a sign-in 429 (#1621).
 *
 * The sentence tells the operator to select Try Again, so the flow ends on the warning.
 * Retrying passwordless-wait while the countdown lasts would keep that screen up and
 * contradict the sentence. The page cancels the pending attempt when the wait goes to error.
 *
 * @param t login-namespace translator
 * @returns localized warning, with no HTTP header name
 */
export function loginRateLimitMessage(t: TFunction): string {
  return t('states.error.rateLimit', { ns: 'login' });
}
