import { describe, expect, it } from 'vitest';
import i18n from 'i18next';
import '@/i18n';
import { ApiError } from './api-client';
import { EZKEY_PROBLEM_TYPE_BASE } from './api-error-i18n';
import { isLoginRateLimitError, loginRateLimitMessage } from './login-rate-limit-message';

const DETAIL = 'Too many requests. Retry after the delay given in Retry-After.';

function rateLimitError(): ApiError {
  return new ApiError(
    429,
    {},
    DETAIL,
    {
      type: `${EZKEY_PROBLEM_TYPE_BASE}/admin/rate-limit-exceeded`,
      detail: DETAIL,
    },
    3,
  );
}

describe('login rate-limit warning (#1621)', () => {
  it('recognizes only the admin rate-limit problem type', () => {
    expect(isLoginRateLimitError(rateLimitError())).toBe(true);
    expect(isLoginRateLimitError(new Error(DETAIL))).toBe(false);
    expect(
      isLoginRateLimitError(
        new ApiError(429, {}, DETAIL, {
          type: `${EZKEY_PROBLEM_TYPE_BASE}/domain/auth-attempt-creation-cooldown`,
          detail: DETAIL,
        }),
      ),
    ).toBe(false);
  });

  it.each([
    ['en', 'Too many sign-in requests right now. Wait a few seconds, then select Try Again.'],
    ['fr', 'Trop de demandes de connexion en ce moment. Patientez quelques secondes, puis sélectionnez Réessayer.'],
  ])('uses the %s sentence and never names Retry-After', async (lang, expected) => {
    await i18n.changeLanguage(lang);
    const message = loginRateLimitMessage(i18n.t.bind(i18n));
    expect(message).toBe(expected);
    expect(message).not.toContain('Retry-After');
  });
});
