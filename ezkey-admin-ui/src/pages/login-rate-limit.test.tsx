/** @vitest-environment jsdom */

import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import i18n from 'i18next';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter } from 'react-router-dom';
import '@/i18n';
import { ApiError } from '@/lib/api-client';
import { EZKEY_PROBLEM_TYPE_BASE } from '@/lib/api-error-i18n';
import LoginPage from '@/pages/login';

const mocks = vi.hoisted(() => ({
  login: vi.fn(),
  passwordlessWait: vi.fn(),
  passwordlessCancel: vi.fn(),
}));

vi.mock('@/generated/admin-api/admin-authentication/admin-authentication', () => ({
  login: mocks.login,
  passwordlessWait: mocks.passwordlessWait,
  passwordlessCancel: mocks.passwordlessCancel,
}));

vi.mock('@/context/use-auth', () => ({
  useAuth: () => ({
    session: null,
    isAuthenticated: false,
    isSessionChecking: false,
    login: vi.fn(),
    logout: vi.fn(),
  }),
}));

vi.mock('@/context/use-help', () => ({
  useHelp: () => ({ openHelp: vi.fn(), closeHelp: vi.fn() }),
}));

vi.mock('@/hooks/use-public-instance-info', () => ({
  usePublicInstanceInfo: () => ({ data: undefined }),
}));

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

function pendingLogin() {
  return {
    authAttemptId: 42,
    expiresAt: new Date(Date.now() + 180_000).toISOString(),
    waiterSecret: 'waiter-secret',
    challengeCode: null,
    success: false,
    status: 'pending',
  };
}

function renderLogin() {
  return render(
    <MemoryRouter>
      <LoginPage />
    </MemoryRouter>,
  );
}

async function submitUsername() {
  fireEvent.change(screen.getByTestId('login-username-input'), {
    target: { value: 'admin.docker' },
  });
  fireEvent.click(screen.getByTestId('login-submit-button'));
}

describe('login 429 warning (#1621)', () => {
  beforeEach(async () => {
    mocks.login.mockReset();
    mocks.passwordlessWait.mockReset();
    mocks.passwordlessCancel.mockReset();
    mocks.passwordlessCancel.mockResolvedValue(undefined);
    await i18n.changeLanguage('en');
  });

  afterEach(async () => {
    cleanup();
    await i18n.changeLanguage('en');
  });

  it('shows the warning on a login 429 and does not cancel an attempt that was never created', async () => {
    mocks.login.mockRejectedValue(rateLimitError());
    renderLogin();
    await submitUsername();

    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toContain(
      'Too many sign-in requests right now. Wait a few seconds, then select Try Again.',
    );
    expect(alert.className).toContain('border-warning');
    expect(alert.textContent).not.toContain('Retry-After');
    expect(alert.textContent).not.toContain('Authentication Error');
    expect(mocks.passwordlessCancel).not.toHaveBeenCalled();
    expect(mocks.passwordlessWait).not.toHaveBeenCalled();
  });

  it('ends the wait on a 429, shows the warning, and cancels the pending attempt', async () => {
    mocks.login.mockResolvedValue(pendingLogin());
    mocks.passwordlessWait.mockRejectedValue(rateLimitError());
    renderLogin();
    await submitUsername();

    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toContain(
      'Too many sign-in requests right now. Wait a few seconds, then select Try Again.',
    );
    expect(alert.className).toContain('border-warning');
    expect(screen.queryByTestId('login-waiting-state')).toBeNull();
    expect(mocks.passwordlessCancel).toHaveBeenCalledWith(
      { authAttemptId: 42, waiterSecret: 'waiter-secret' },
      { requireAuth: false },
    );

    fireEvent.click(screen.getByRole('button', { name: 'Try Again' }));
    expect(screen.getByTestId('login-form')).toBeTruthy();
  });

  it('shows the French warning during the wait', async () => {
    await i18n.changeLanguage('fr');
    mocks.login.mockResolvedValue(pendingLogin());
    mocks.passwordlessWait.mockRejectedValue(rateLimitError());
    renderLogin();
    await submitUsername();

    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toContain(
      'Trop de demandes de connexion en ce moment. Patientez quelques secondes, puis sélectionnez Réessayer.',
    );
    expect(alert.textContent).not.toContain('Retry-After');
    expect(alert.textContent).not.toContain("Erreur d'authentification");
    expect(mocks.passwordlessCancel).toHaveBeenCalled();
  });
});
