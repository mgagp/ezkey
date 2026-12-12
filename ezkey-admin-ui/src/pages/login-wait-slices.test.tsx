/** @vitest-environment jsdom */

import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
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
  authLogin: vi.fn(),
  authLogout: vi.fn(),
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
    // Stable references: the wait effect depends on `login`, a new function per render would restart it.
    login: mocks.authLogin,
    logout: mocks.authLogout,
  }),
}));

vi.mock('@/context/use-help', () => ({
  useHelp: () => ({ openHelp: vi.fn(), closeHelp: vi.fn() }),
}));

vi.mock('@/hooks/use-public-instance-info', () => ({
  usePublicInstanceInfo: () => ({ data: undefined }),
}));

function sliceTimeout(): ApiError {
  return new ApiError(
    408,
    {},
    'timeout',
    { type: `${EZKEY_PROBLEM_TYPE_BASE}/authentication/auth-timeout`, detail: 'timeout' },
  );
}

function renderLogin() {
  return render(
    <MemoryRouter>
      <LoginPage />
    </MemoryRouter>,
  );
}

describe('login wait slices (#784)', () => {
  let offsetMs = 0;
  const realNow = Date.now.bind(Date);

  beforeEach(async () => {
    offsetMs = 0;
    vi.spyOn(Date, 'now').mockImplementation(() => realNow() + offsetMs);
    mocks.login.mockReset();
    mocks.passwordlessWait.mockReset();
    mocks.passwordlessCancel.mockReset();
    mocks.passwordlessCancel.mockResolvedValue(undefined);
    await i18n.changeLanguage('en');
    mocks.login.mockResolvedValue({
      authAttemptId: 42,
      expiresAt: new Date(realNow() + 180_000).toISOString(),
      waiterSecret: 'waiter-secret',
      challengeCode: 42,
      success: false,
      status: 'pending',
    });
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
  });

  async function submit() {
    fireEvent.change(screen.getByTestId('login-username-input'), {
      target: { value: 'admin.docker' },
    });
    fireEvent.click(screen.getByTestId('login-submit-button'));
  }

  it('asks again when the server ends a slice before the attempt expires', async () => {
    mocks.passwordlessWait
      .mockImplementationOnce(async () => {
        offsetMs += 80_000; // the server held the call for a whole slice
        throw sliceTimeout();
      })
      .mockImplementationOnce(() => new Promise(() => {}));
    renderLogin();
    await submit();

    await waitFor(() => expect(mocks.passwordlessWait).toHaveBeenCalledTimes(2));
    expect(mocks.passwordlessCancel).not.toHaveBeenCalled();
  });

  it('does not loop on a 408 that comes back at once', async () => {
    mocks.passwordlessWait.mockRejectedValue(sliceTimeout());
    renderLogin();
    await submit();

    await waitFor(() => expect(mocks.passwordlessCancel).toHaveBeenCalled());
    expect(mocks.passwordlessWait).toHaveBeenCalledTimes(1);
  });
});
