/** @vitest-environment jsdom */

import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import i18n from 'i18next';
import { I18nextProvider, initReactI18next } from 'react-i18next';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import enEnrollments from '@/locales/en/enrollments.json';
import enErrors from '@/locales/en/errors.json';
import enReasonPresets from '@/locales/en/reasonPresets.json';
import { ApiError } from '@/lib/api-client';
import { canReenroll, reenrollInitialValues, type ReenrollSource } from '@/lib/enrollment-reenroll';
import { EnrollmentCreateDialog } from './enrollment-create-dialog';

const create1 = vi.fn();
const reenroll = vi.fn();
const search1 = vi.fn();
const toast = vi.hoisted(() => vi.fn());
const getById1 = vi.hoisted(() => vi.fn());
const integrationsState = vi.hoisted(() => ({
  list: [
    { id: 7, code: 'app', name: 'Portail RH', operational: true, isSystemIntegration: false },
  ] as Array<{
    id: number;
    code: string;
    name: string;
    operational: boolean;
    isSystemIntegration: boolean;
  }>,
}));

vi.mock('@/hooks/use-integrations', () => ({
  useIntegrations: () => ({
    list: integrationsState.list,
    lookup: new Map(integrationsState.list.map((item) => [item.id, item.name])),
    isLoading: false,
  }),
}));

vi.mock('@/generated/admin-api/integrations/integrations', () => ({
  getById1: (...args: unknown[]) => getById1(...args),
  getGetById1QueryKey: (id: number) => [`/api/v1/integrations/${id}`],
}));

vi.mock('@/context/use-toast', () => ({ useToast: () => ({ toast }) }));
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
  reenroll: (...args: unknown[]) => reenroll(...args),
  search1: (...args: unknown[]) => search1(...args),
  useCapability: () => ({ data: { available: false } }),
}));

const source: ReenrollSource = {
  enrollmentId: 41,
  enrollmentName: 'Ada phone',
  userIdentifier: 'ada',
  contactEmail: 'ada@example.com',
  contactPhoneNumber: '+15145550100',
  integrationId: 7,
};

function i18nInstance() {
  const instance = i18n.createInstance();
  void instance.use(initReactI18next).init({
    lng: 'en',
    resources: {
      en: { enrollments: enEnrollments, errors: enErrors, reasonPresets: enReasonPresets },
    },
  });
  return instance;
}

function renderDialog(
  mode: 'create' | 'reenroll' = 'reenroll',
  onClose: () => void = () => undefined,
) {
  const instance = i18nInstance();
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(wrap(instance, client, dialogElement(mode, source, onClose)));
}

function dialogElement(
  mode: 'create' | 'reenroll',
  dialogSource: ReenrollSource | null,
  onClose: () => void,
) {
  return (
    <EnrollmentCreateDialog
      open
      onClose={onClose}
      idPrefix={mode === 'create' ? 'enr' : 'reenroll'}
      mode={mode}
      source={mode === 'reenroll' ? dialogSource : null}
      initialIntegrationId="7"
    />
  );
}

function CurrentPath() {
  return <output data-testid="current-path">{useLocation().pathname}</output>;
}

function wrap(
  instance: ReturnType<typeof i18n.createInstance>,
  client: QueryClient,
  node: ReturnType<typeof dialogElement>,
) {
  return (
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={['/enrollments/41']}>
        <CurrentPath />
        <I18nextProvider i18n={instance}>{node}</I18nextProvider>
      </MemoryRouter>
    </QueryClientProvider>
  );
}

describe('re-enroll dialog (#1788)', () => {
  afterEach(() => {
    cleanup();
    create1.mockReset();
    reenroll.mockReset();
    search1.mockReset().mockResolvedValue({ content: [] });
    toast.mockReset();
    getById1.mockReset();
    integrationsState.list = [
      { id: 7, code: 'app', name: 'Portail RH', operational: true, isSystemIntegration: false },
    ];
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
    const instance = i18nInstance();
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const view = render(wrap(instance, client, dialogElement('reenroll', source, () => undefined)));
    fireEvent.change(screen.getByLabelText(/Name/i), { target: { value: 'X' } });
    view.rerender(
      wrap(
        instance,
        client,
        dialogElement('reenroll', { ...source, enrollmentName: 'Other phone' }, () => undefined),
      ),
    );
    expect(screen.getByText(/Other phone/)).toBeTruthy();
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
    expect(reenroll).not.toHaveBeenCalled();
  });

  it('U7: a 409 keeps the dialog and fields; a 404 closes it', async () => {
    renderDialog('reenroll');
    fireEvent.change(screen.getByLabelText(/Reason/i), { target: { value: 'New phone after a loss' } });
    const problem = {
      status: 409,
      type: 'https://ezkey.io/problems/enrollment/reenroll-replacement-pending',
      parameters: { existingEnrollmentId: 88 },
    };
    reenroll.mockRejectedValueOnce(new ApiError(409, problem, 'conflict', problem));
    fireEvent.click(screen.getByRole('button', { name: 'Re-enroll' }));
    await waitFor(() => expect(reenroll).toHaveBeenCalled());
    const body = reenroll.mock.calls[0][1] as Record<string, unknown>;
    expect(body).not.toHaveProperty('integrationId');
    expect(body).toMatchObject({ name: 'Ada phone', reason: 'New phone after a loss' });
    expect(body).not.toHaveProperty('expiresAt');
    expect(screen.getByRole('button', { name: 'Re-enroll' })).toBeTruthy();
    expect((screen.getByLabelText(/Reason/i) as HTMLInputElement).value).toBe('New phone after a loss');
  });

  it('U7: a 404 closes the dialog, shows a toast and returns to the list', async () => {
    const onClose = vi.fn();
    renderDialog('reenroll', onClose);
    fireEvent.change(screen.getByLabelText(/Reason/i), { target: { value: 'New phone after a loss' } });
    const problem = { status: 404, type: 'https://ezkey.io/problems/admin/resource-not-found' };
    reenroll.mockRejectedValueOnce(new ApiError(404, problem, 'missing', problem));
    fireEvent.click(screen.getByRole('button', { name: 'Re-enroll' }));
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(toast).toHaveBeenCalledWith(expect.any(String), 'error');
    expect(screen.getByTestId('current-path').textContent).toBe('/enrollments');
  });

  it('warns about a shared User ID on a later page without blocking submission', async () => {
    search1
      .mockResolvedValueOnce({ content: [], page: { totalPages: 2 } })
      .mockResolvedValueOnce({
        content: [{ enrollmentId: 72, userIdentifier: 'ada', enrollmentActive: true }],
        page: { totalPages: 2 },
      });
    renderDialog('reenroll');
    expect(await screen.findByText(/already uses this User ID/i)).toBeTruthy();
    expect(search1).toHaveBeenNthCalledWith(2, expect.objectContaining({ page: 1 }), expect.anything());
    fireEvent.change(screen.getByLabelText(/Reason/i), { target: { value: 'New phone after a loss' } });
    expect(screen.getByRole('button', { name: 'Re-enroll' })).toHaveProperty('disabled', false);
  });

  it('disables submit while the re-enroll request is pending', async () => {
    reenroll.mockImplementation(() => new Promise(() => undefined));
    renderDialog('reenroll');
    fireEvent.change(screen.getByLabelText(/Reason/i), { target: { value: 'New phone after a loss' } });
    fireEvent.click(screen.getByRole('button', { name: 'Re-enroll' }));
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Re-enroll' })).toHaveProperty('disabled', true),
    );
  });

  it('loads a missing integration by id and does not use the enrollment operational flag', async () => {
    integrationsState.list = [];
    getById1.mockResolvedValue({
      id: 7,
      code: 'app',
      name: 'Live app',
      operational: true,
      isSystemIntegration: false,
    });
    renderDialog('reenroll');
    await waitFor(() =>
      expect(screen.getByTestId('reenroll-integration').textContent).toBe('Live app'),
    );
    expect(getById1).toHaveBeenCalledWith(7);
    expect(screen.queryByText(/not active/i)).toBeNull();
    fireEvent.change(screen.getByLabelText(/Reason/i), { target: { value: 'New phone after a loss' } });
    expect(screen.getByRole('button', { name: 'Re-enroll' })).toHaveProperty('disabled', false);
  });

  it('disables submit when the integration loaded by id is inactive', async () => {
    integrationsState.list = [];
    getById1.mockResolvedValue({
      id: 7,
      code: 'archive',
      name: 'Archive app',
      operational: false,
      isSystemIntegration: false,
    });
    renderDialog('reenroll');
    await waitFor(() => expect(screen.getByText(/not active/i)).toBeTruthy());
    fireEvent.change(screen.getByLabelText(/Reason/i), { target: { value: 'New phone after a loss' } });
    expect(screen.getByRole('button', { name: 'Re-enroll' })).toHaveProperty('disabled', true);
    expect(reenroll).not.toHaveBeenCalled();
  });

  it('fails closed when the integration cannot be loaded, without calling it inactive', async () => {
    integrationsState.list = [];
    getById1.mockRejectedValue(new Error('missing'));
    renderDialog('reenroll');
    await waitFor(() => expect(screen.getByTestId('reenroll-integration-unavailable')).toBeTruthy());
    expect(screen.queryByText(/not active/i)).toBeNull();
    fireEvent.change(screen.getByLabelText(/Reason/i), { target: { value: 'New phone after a loss' } });
    expect(screen.getByRole('button', { name: 'Re-enroll' })).toHaveProperty('disabled', true);
  });

  it('does not send a second re-enroll while the first is pending', async () => {
    reenroll.mockImplementation(() => new Promise(() => undefined));
    renderDialog('reenroll');
    fireEvent.change(screen.getByLabelText(/Reason/i), { target: { value: 'New phone after a loss' } });
    const form = screen.getByRole('dialog').querySelector('form');
    expect(form).toBeTruthy();
    fireEvent.submit(form!);
    await waitFor(() => expect(reenroll).toHaveBeenCalledTimes(1));
    fireEvent.submit(form!);
    expect(reenroll).toHaveBeenCalledTimes(1);
  });

  it('disables submit while the create request is pending', async () => {
    create1.mockImplementation(() => new Promise(() => undefined));
    renderDialog('create');
    fireEvent.change(screen.getByLabelText(/Name/i), { target: { value: 'Ada phone' } });
    fireEvent.click(screen.getByRole('button', { name: /create enrollment/i }));
    await waitFor(() =>
      expect(screen.getByRole('button', { name: /create enrollment/i })).toHaveProperty('disabled', true),
    );
  });
});
