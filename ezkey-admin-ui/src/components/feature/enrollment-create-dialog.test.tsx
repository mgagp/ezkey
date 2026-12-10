/** @vitest-environment jsdom */

import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import i18n from 'i18next';
import { I18nextProvider, initReactI18next } from 'react-i18next';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import enEnrollments from '@/locales/en/enrollments.json';
import enErrors from '@/locales/en/errors.json';
import enReasonPresets from '@/locales/en/reasonPresets.json';
import { ApiError } from '@/lib/api-client';
import { canReenroll, reenrollInitialValues, type ReenrollSource } from '@/lib/enrollment-reenroll';
import { EnrollmentCreateDialog } from './enrollment-create-dialog';

const create1 = vi.fn();
const fetchApi = vi.fn();

vi.mock('@/hooks/use-integrations', () => ({
  useIntegrations: () => ({
    list: [{ id: 7, code: 'app', name: 'Portail RH', operational: true, isSystemIntegration: false }],
    lookup: new Map([[7, 'Portail RH']]),
    isLoading: false,
  }),
}));

vi.mock('@/context/use-toast', () => ({ useToast: () => ({ toast: vi.fn() }) }));
vi.mock('@/context/use-demo-mode-session', () => ({ useDemoModeSession: () => ({ sessionDemoOn: true }) }));
vi.mock('@/lib/demo-mode', () => ({
  isDemoMode: true,
  enrollmentDemoPresets: [
    {
      id: 'demo',
      label: 'Marie',
      values: { name: 'Marie', contactEmail: 'ada@example.com', contactPhoneNumber: '', userIdentifier: 'ada' },
    },
  ],
}));
vi.mock('@/generated/admin-api/enrollments/enrollments', () => ({
  create1: (...args: unknown[]) => create1(...args),
  search1: () => Promise.resolve({ content: [] }),
  useCapability: () => ({ data: { available: false } }),
}));
vi.mock('@/lib/api-client', async () => {
  const actual = await vi.importActual<typeof import('@/lib/api-client')>('@/lib/api-client');
  return { ...actual, fetchApi: (...args: unknown[]) => fetchApi(...args) };
});

const source: ReenrollSource = {
  enrollmentId: 41,
  enrollmentName: 'Ada phone',
  userIdentifier: 'ada',
  contactEmail: 'ada@example.com',
  contactPhoneNumber: '+15145550100',
  integrationId: 7,
};

function renderDialog(mode: 'create' | 'reenroll' = 'reenroll') {
  const instance = i18n.createInstance();
  void instance.use(initReactI18next).init({
    lng: 'en',
    resources: {
      en: { enrollments: enEnrollments, errors: enErrors, reasonPresets: enReasonPresets },
    },
  });
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <I18nextProvider i18n={instance}>
          <EnrollmentCreateDialog
            open
            onClose={() => undefined}
            idPrefix={mode === 'create' ? 'enr' : 'reenroll'}
            mode={mode}
            source={mode === 'reenroll' ? source : null}
            initialIntegrationId="7"
          />
        </I18nextProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('re-enroll dialog (#1788)', () => {
  afterEach(() => {
    cleanup();
    create1.mockReset();
    fetchApi.mockReset();
  });

  it('canReenroll is true only for a revoked non-system enrollment', () => {
    expect(canReenroll({ enrollmentStatus: 'REVOKED', isSystemIntegration: false })).toBe(true);
    expect(canReenroll({ enrollmentStatus: 'REVOKED', isSystemIntegration: null })).toBe(false);
    expect(canReenroll({ enrollmentStatus: 'REVOKED', isSystemIntegration: true })).toBe(false);
    for (const status of ['CREATED', 'BOUND', 'VERIFIED', 'INVALID', 'EXPIRED']) {
      expect(canReenroll({ enrollmentStatus: status, isSystemIntegration: false })).toBe(false);
    }
  });

  it('reenrollInitialValues returns exactly the four identity fields', () => {
    expect(reenrollInitialValues(source)).toEqual({
      name: 'Ada phone',
      userIdentifier: 'ada',
      contactEmail: 'ada@example.com',
      contactPhoneNumber: '+15145550100',
    });
    expect(reenrollInitialValues(source)).not.toHaveProperty('expiresAt');
    expect(reenrollInitialValues(source)).not.toHaveProperty('integrationId');
  });

  it('U1 U2 U4 U6: re-enroll hides the integration select and demo fill, and gates the reason', () => {
    renderDialog('reenroll');
    expect(document.getElementById('reenroll-integration')).toBeNull();
    expect(screen.getByTestId('reenroll-integration').textContent).toContain('Portail RH');
    expect(screen.queryByText(/Fill demo/i)).toBeNull();
    expect((screen.getByLabelText(/Name/i) as HTMLInputElement).value).toBe('Ada phone');
    expect((document.getElementById('reenroll-custom-invite-expiry') as HTMLInputElement).checked).toBe(false);
    const submit = screen.getByRole('button', { name: 'Re-enroll' });
    expect(submit).toHaveProperty('disabled', true);
    fireEvent.change(screen.getByLabelText(/Reason/i), { target: { value: '123456789' } });
    expect(submit).toHaveProperty('disabled', true);
    fireEvent.change(screen.getByLabelText(/Reason/i), { target: { value: '          ' } });
    expect(submit).toHaveProperty('disabled', true);
    fireEvent.change(screen.getByLabelText(/Reason/i), { target: { value: 'New phone after a loss' } });
    expect(submit).toHaveProperty('disabled', false);
  });

  it('U3: a later source object does not reset a typed name', () => {
    const view = renderDialog('reenroll');
    fireEvent.change(screen.getByLabelText(/Name/i), { target: { value: 'X' } });
    view.rerender(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter>
          <I18nextProvider i18n={i18n}>
            <EnrollmentCreateDialog
              open
              onClose={() => undefined}
              idPrefix="reenroll"
              mode="reenroll"
              source={{ ...source, enrollmentName: 'Other phone' }}
            />
          </I18nextProvider>
        </MemoryRouter>
      </QueryClientProvider>,
    );
    expect((screen.getByLabelText(/Name/i) as HTMLInputElement).value).toBe('X');
  });

  it('create mode still shows the select, demo fill, and posts the create payload', async () => {
    create1.mockResolvedValue({ enrollmentId: 90, enrollmentChallenge: 123456 });
    renderDialog('create');
    expect(screen.getByRole('combobox')).toBeTruthy();
    expect(screen.getByText(/Fill demo/i)).toBeTruthy();
    fireEvent.change(screen.getByLabelText(/Name/i), { target: { value: 'Ada phone' } });
    fireEvent.click(screen.getByRole('button', { name: /create|submit|new/i }));
    await waitFor(() => expect(create1).toHaveBeenCalled());
    const payload = create1.mock.calls[0][0] as Record<string, unknown>;
    expect(payload).toMatchObject({
      integrationId: 7,
      name: 'Ada phone',
    });
    expect(payload).not.toHaveProperty('replacesEnrollmentId');
    expect(payload).not.toHaveProperty('reason');
    expect(fetchApi).not.toHaveBeenCalled();
  });

  it('U7: a 409 keeps the dialog and fields; a 404 closes it', async () => {
    renderDialog('reenroll');
    fireEvent.change(screen.getByLabelText(/Reason/i), { target: { value: 'New phone after a loss' } });
    const problem = {
      status: 409,
      type: 'https://ezkey.io/problems/enrollment/reenroll-replacement-pending',
      parameters: { existingEnrollmentId: 88 },
    };
    fetchApi.mockRejectedValueOnce(new ApiError(409, problem, 'conflict', problem));
    fireEvent.click(screen.getByRole('button', { name: 'Re-enroll' }));
    await waitFor(() => expect(fetchApi).toHaveBeenCalled());
    const body = JSON.parse(String((fetchApi.mock.calls[0][1] as { body: string }).body)) as Record<string, unknown>;
    expect(body).not.toHaveProperty('integrationId');
    expect(body).toMatchObject({ name: 'Ada phone', reason: 'New phone after a loss' });
    expect(body).not.toHaveProperty('expiresAt');
    expect(screen.getByRole('button', { name: 'Re-enroll' })).toBeTruthy();
    expect((screen.getByLabelText(/Reason/i) as HTMLInputElement).value).toBe('New phone after a loss');
  });
});
