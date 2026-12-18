/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Enrollment Detail owns the user-initiated pending pull (no background polling).
 */

import React from 'react';
import {AccessibilityInfo, Alert, Text} from 'react-native';
import renderer from 'react-test-renderer';
import {EnrollmentDetailScreen} from '../app/screens/EnrollmentDetail';
import {
  useDeleteEnrollment,
  useEnrollments,
  useMarkEnrollmentPendingChecked,
  useSetEnrollmentAutoSignIn,
} from '../app/hooks/useEnrollments';
import {EnrollmentScannerModal} from '../app/components/EnrollmentScannerModal';
import {cryptoService} from '../app/services/crypto';
import {claimPendingAttempt} from '../app/services/pendingAuth/claimPendingAttempt';
import {useEnrollmentStore} from '../app/state/enrollmentStore';
import {getByRole} from '../test-utils/a11yQueries';

jest.mock('../app/hooks/useEnrollments', () => ({
  useEnrollments: jest.fn(),
  useDeleteEnrollment: jest.fn(),
  useMarkEnrollmentPendingChecked: jest.fn(),
  useSetEnrollmentAutoSignIn: jest.fn(() => ({mutateAsync: jest.fn(), isPending: false})),
}));

jest.mock('../app/services/pendingAuth/claimPendingAttempt', () => ({
  claimPendingAttempt: jest.fn(),
}));

const mockUseEnrollments = jest.mocked(useEnrollments);
const mockUseDeleteEnrollment = jest.mocked(useDeleteEnrollment);
const mockUseMarkEnrollmentPendingChecked = jest.mocked(useMarkEnrollmentPendingChecked);
const mockClaimPendingAttempt = jest.mocked(claimPendingAttempt);
const mockUseSetEnrollmentAutoSignIn = jest.mocked(useSetEnrollmentAutoSignIn);

const enrollmentId = 'iaaaaaaaaaaaaaaaa_e1';

const healthyEnrollment = {
  id: enrollmentId,
  integrationId: '1',
  integrationName: 'Admin Console',
  tenantName: 'Tenant Red',
  enrollmentName: 'Pixel 7 Pro',
  installation: {
    id: 'https://auth.acme.example',
    authUrl: 'https://auth.acme.example',
    name: 'Acme EU',
    host: 'auth.acme.example',
  },
  enrollmentProofToken: 'token-1',
  enrollmentId: '1',
  integrationPublicKey: 'pubkey',
  createdAt: '2026-04-20T10:00:00.000Z',
  lastActivityAt: '2026-04-21T10:00:00.000Z',
};

const pendingAttempt = {
  authAttemptId: '42',
  authAttemptProofToken: 'attempt-token',
  authAttemptProofTokenSignedByIntegration: 'attempt-sig',
  challengeCode: 57,
  integrationName: 'Admin Console',
  tenantName: 'Tenant Red',
  createdAt: '2026-08-18T12:00:00.000Z',
};

function renderDetail() {
  const navigation = {
    navigate: jest.fn(),
    push: jest.fn(),
    setOptions: jest.fn(),
    popToTop: jest.fn(),
  };
  const route = {
    key: 'EnrollmentDetail-key',
    name: 'EnrollmentDetail' as const,
    params: {enrollmentId},
  };
  return {navigation, route};
}

const mountedTrees: renderer.ReactTestRenderer[] = [];

async function renderScreen(
  navigation: ReturnType<typeof renderDetail>['navigation'],
  route: ReturnType<typeof renderDetail>['route'],
): Promise<renderer.ReactTestRenderer> {
  let tree!: renderer.ReactTestRenderer;
  await renderer.act(async () => {
    tree = renderer.create(
      <EnrollmentDetailScreen navigation={navigation as never} route={route as never} />,
    );
  });
  mountedTrees.push(tree);
  return tree;
}

/** Opens the code panel, types the code read on the initiating screen and continues (#1651). */
async function submitCode(tree: renderer.ReactTestRenderer, code = '57') {
  const byId = (id: string) => tree.root.find(node => node.props.testID === id);
  await renderer.act(async () => {
    byId('ezkey.e2e.enrollmentDetail.checkPending').props.onPress();
  });
  await renderer.act(async () => {
    byId('ezkey.e2e.enrollmentDetail.codeInput').props.onChangeText(code);
  });
  await renderer.act(async () => {
    await byId('ezkey.e2e.enrollmentDetail.codeContinue').props.onPress();
  });
}

describe('EnrollmentDetailScreen', () => {
  afterEach(() => {
    renderer.act(() => {
      while (mountedTrees.length > 0) {
        mountedTrees.pop()?.unmount();
      }
      useEnrollmentStore.getState().clear();
    });
  });

  beforeEach(() => {
    jest.clearAllMocks();
    mockUseDeleteEnrollment.mockReturnValue({isPending: false, mutate: jest.fn()} as never);
    mockUseMarkEnrollmentPendingChecked.mockReturnValue({
      mutateAsync: jest.fn().mockResolvedValue(undefined),
    } as never);
    mockUseEnrollments.mockReturnValue({
      data: {enrollments: [healthyEnrollment], broken: [], collectionError: false},
      isLoading: false,
      refetch: jest.fn(),
    } as never);
  });

  it('places Continue above the code input, disabled until the code is well formed (#1730)', async () => {
    const {navigation, route} = renderDetail();
    const tree = await renderScreen(navigation, route);
    const byId = (id: string) => tree.root.find(node => node.props.testID === id);
    await renderer.act(async () => {
      byId('ezkey.e2e.enrollmentDetail.checkPending').props.onPress();
    });

    const order = tree.root
      .findAll(node => /enrollmentDetail\.code(Continue|Input|Cancel)$/.test(node.props.testID))
      .map(node => node.props.testID.split('.').pop());
    expect([...new Set(order)]).toEqual(['codeContinue', 'codeInput', 'codeCancel']);

    for (const [code, disabled] of [
      ['', true],
      ['4', true],
      ['04', true],
      ['42', false],
      ['123456', false],
    ] as const) {
      await renderer.act(async () => {
        byId('ezkey.e2e.enrollmentDetail.codeInput').props.onChangeText(code);
      });
      expect(byId('ezkey.e2e.enrollmentDetail.codeContinue').props.disabled).toBe(disabled);
    }
    expect(mockClaimPendingAttempt).not.toHaveBeenCalled();
    // Capped so that six digits stay visible at the largest text size.
    expect(byId('ezkey.e2e.enrollmentDetail.codeInput').props.maxFontSizeMultiplier).toBe(1.8);
  });

  it('shows Check pending for a healthy enrollment', async () => {
    const {navigation, route} = renderDetail();
    const tree = await renderScreen(navigation, route);

    expect(
      tree!.root.findAll(node => node.props.testID === 'ezkey.e2e.enrollmentDetail.checkPending')
        .length,
    ).toBeGreaterThan(0);
  });

  it('shows enrollment as hero and omits URL, created date, and host hint when branded', async () => {
    const {navigation, route} = renderDetail();
    const tree = await renderScreen(navigation, route);

    expect(
      tree!.root.find(node => node.props.testID === 'ezkey.e2e.enrollmentDetail.hero').props
        .children,
    ).toBe('Pixel 7 Pro');
    expect(
      tree!.root.findAll(node => node.props.testID === 'ezkey.e2e.enrollmentDetail.hostHint')
        .length,
    ).toBe(0);

    const textContent = tree!.root
      .findAllByType(Text)
      .map(node => node.props.children)
      .flat()
      .join(' ');
    expect(textContent).toContain('Admin Console');
    expect(textContent).toContain('Tenant Red');
    expect(textContent).toContain('Acme EU');
    expect(textContent).not.toContain('https://auth.acme.example');
    expect(textContent).not.toContain('Created');
  });

  it('shows a host hint when installation branding fell back to the host', async () => {
    mockUseEnrollments.mockReturnValue({
      data: {
        enrollments: [
          {
            ...healthyEnrollment,
            integrationName: 'auth-api.ezkey.online',
            tenantName: 'auth-api.ezkey.online',
            installation: {
              id: 'https://auth-api.ezkey.online',
              authUrl: 'https://auth-api.ezkey.online',
              name: 'auth-api.ezkey.online',
              host: 'auth-api.ezkey.online',
            },
          },
        ],
        broken: [],
        collectionError: false,
      },
      isLoading: false,
      refetch: jest.fn(),
    } as never);

    const {navigation, route} = renderDetail();
    const tree = await renderScreen(navigation, route);

    expect(
      tree!.root.findAll(node => node.props.testID === 'ezkey.e2e.enrollmentDetail.hostHint')
        .length,
    ).toBeGreaterThan(0);
    const textContent = tree!.root
      .findAllByType(Text)
      .map(node => node.props.children)
      .flat()
      .join(' ');
    expect(textContent).toContain('auth-api.ezkey.online');
    expect(textContent).not.toContain('https://auth-api.ezkey.online');
  });

  it('shows latest response as status, not the stored title', async () => {
    await renderer.act(async () => {
      useEnrollmentStore.getState().setRecentAuthResult(enrollmentId, {
        status: 'approved',
        title: 'Unicorn Farm',
        completedAt: '2026-09-15T12:00:00.000Z',
      });
    });

    const {navigation, route} = renderDetail();
    const tree = await renderScreen(navigation, route);

    expect(
      tree!.root.find(node => node.props.testID === 'ezkey.e2e.enrollmentDetail.recentActionStatus')
        .props.children,
    ).toBe('Approved');
    const textContent = tree!.root
      .findAllByType(Text)
      .map(node => node.props.children)
      .flat()
      .join(' ');
    expect(textContent).not.toContain('Unicorn Farm');
  });

  it('navigates to PendingAuth when claim returns an attempt', async () => {
    mockClaimPendingAttempt.mockResolvedValue({kind: 'attempt', attempt: pendingAttempt});
    const {navigation, route} = renderDetail();
    const tree = await renderScreen(navigation, route);

    await submitCode(tree!);

    expect(navigation.navigate).toHaveBeenCalledWith('PendingAuth', {
      enrollmentId,
      initialAttempt: pendingAttempt,
    });
    expect(mockClaimPendingAttempt).toHaveBeenCalledWith(
      expect.objectContaining({id: enrollmentId}),
      57,
      expect.anything(),
    );
  });

  it('stays on Detail with feedback when there is no pending attempt', async () => {
    mockClaimPendingAttempt.mockResolvedValue({kind: 'none'});
    const {navigation, route} = renderDetail();
    const tree = await renderScreen(navigation, route);

    await submitCode(tree!);

    expect(navigation.navigate).not.toHaveBeenCalled();
    const textContent = tree!.root
      .findAllByType(Text)
      .map(node => node.props.children)
      .flat()
      .join(' ');
    expect(textContent).toContain('No sign-in request matches this code. Check the code on the sign-in screen.');
  });

  it('exposes Check pending as a button and announces the no-pending feedback', async () => {
    const announce = jest.spyOn(AccessibilityInfo, 'announceForAccessibility');
    mockClaimPendingAttempt.mockResolvedValue({kind: 'none'});
    const {navigation, route} = renderDetail();
    const tree = await renderScreen(navigation, route);

    expect(getByRole(tree.root, 'button', 'Check pending')).toBeDefined();
    expect(announce).not.toHaveBeenCalled();

    await submitCode(tree);

    expect(announce).toHaveBeenCalledWith('No sign-in request matches this code. Check the code on the sign-in screen.');
    announce.mockRestore();
  });

  it('announces a new response result but not the one present on open', async () => {
    const announce = jest.spyOn(AccessibilityInfo, 'announceForAccessibility');
    renderer.act(() => {
      useEnrollmentStore.getState().setRecentAuthResult(enrollmentId, {
        status: 'approved',
        completedAt: '2026-11-02T10:00:00.000Z',
      } as never);
    });
    const {navigation, route} = renderDetail();
    await renderScreen(navigation, route);
    expect(announce).not.toHaveBeenCalled();

    await renderer.act(async () => {
      useEnrollmentStore.getState().setRecentAuthResult(enrollmentId, {
        status: 'rejected',
        completedAt: '2026-11-02T10:05:00.000Z',
      } as never);
    });

    expect(announce).toHaveBeenCalledWith('Rejected');
    announce.mockRestore();
  });

  it('shows and announces local copy for a failed response (#1685)', async () => {
    const announce = jest.spyOn(AccessibilityInfo, 'announceForAccessibility');
    const refused = 'The server refused this response. Start again from the sign-in screen.';
    const {navigation, route} = renderDetail();
    const tree = await renderScreen(navigation, route);

    await renderer.act(async () => {
      useEnrollmentStore.getState().setRecentAuthResult(enrollmentId, {
        status: 'failed',
        title: 'Unicorn Farm',
        completedAt: '2026-11-02T10:10:00.000Z',
      });
    });

    const textContent = tree.root
      .findAllByType(Text)
      .map(node => node.props.children)
      .flat()
      .join(' ');
    expect(textContent).toContain(refused);
    expect(announce).toHaveBeenCalledWith(`Failed. ${refused}`);
    announce.mockRestore();
  });

  it('stays on Detail with feedback when claim fails closed', async () => {
    mockClaimPendingAttempt.mockResolvedValue({
      kind: 'fail_closed',
      reason: 'invalid_pending_signature',
    });
    const {navigation, route} = renderDetail();
    const tree = await renderScreen(navigation, route);

    await submitCode(tree!);

    expect(navigation.navigate).not.toHaveBeenCalled();
    const textContent = tree!.root
      .findAllByType(Text)
      .map(node => node.props.children)
      .flat()
      .join(' ');
    expect(textContent).toContain('Invalid integration signature on pending response.');
  });

  it('does not offer Check pending for a broken enrollment', async () => {
    mockUseEnrollments.mockReturnValue({
      data: {
        enrollments: [],
        collectionError: false,
        broken: [
          {
            id: enrollmentId,
            reason: 'secret_rehydration_failed',
            metadata: healthyEnrollment,
          },
        ],
      },
      isLoading: false,
      refetch: jest.fn(),
    } as never);

    const {navigation, route} = renderDetail();
    const tree = await renderScreen(navigation, route);

    expect(
      tree!.root.findAll(node => node.props.testID === 'ezkey.e2e.enrollmentDetail.unusable').length,
    ).toBeGreaterThan(0);
    expect(
      tree!.root.findAll(node => node.props.testID === 'ezkey.e2e.enrollmentDetail.checkPending')
        .length,
    ).toBe(0);
    expect(mockClaimPendingAttempt).not.toHaveBeenCalled();
  });

  describe('enrollment no longer active on the server (PR #565 constat)', () => {
    const bindingFailed = Object.assign(new Error('Request failed with status code 400'), {
      response: {
        status: 400,
        data: {
          type: 'https://ezkey.io/problems/auth/auth-attempt-binding-failed',
          title: 'Bad Request',
          detail: 'Authentication request failed',
        },
      },
    });

    async function checkPendingWith(error: unknown) {
      mockClaimPendingAttempt.mockRejectedValue(error);
      const {navigation, route} = renderDetail();
      const tree = await renderScreen(navigation, route);
      await submitCode(tree);
      return {navigation, tree};
    }

    const byTestId = (tree: renderer.ReactTestRenderer, testID: string) =>
      tree.root.findAll(node => node.props.testID === testID);

    it('explains the enrollment is no longer active instead of a generic failure', async () => {
      const {tree} = await checkPendingWith(bindingFailed);

      expect(byTestId(tree, 'ezkey.e2e.enrollmentDetail.noLongerActive').length).toBeGreaterThan(0);
      const textContent = tree.root
        .findAllByType(Text)
        .map(node => node.props.children)
        .flat()
        .join(' ');
      expect(textContent).toContain('This enrollment is no longer active');
      expect(textContent).not.toContain('Request failed');
    });

    it('removes the local copy only after the person confirms', async () => {
      const mutateAsync = jest.fn().mockResolvedValue(undefined);
      mockUseDeleteEnrollment.mockReturnValue({isPending: false, mutateAsync} as never);
      const alert = jest.spyOn(Alert, 'alert').mockImplementation(() => undefined);
      const {navigation, tree} = await checkPendingWith(bindingFailed);

      const [remove] = byTestId(tree, 'ezkey.e2e.enrollmentDetail.removeNoLongerActive');
      await renderer.act(async () => {
        remove.props.onPress();
      });
      expect(mutateAsync).not.toHaveBeenCalled();

      const buttons = alert.mock.calls[0][2] as Array<{style?: string; onPress?: () => unknown}>;
      const destructive = buttons.find(button => button.style === 'destructive');
      await renderer.act(async () => {
        await destructive?.onPress?.();
      });

      expect(mutateAsync).toHaveBeenCalledWith(enrollmentId);
      expect(navigation.popToTop).toHaveBeenCalled();
      alert.mockRestore();
    });

    it('keeps the generic retryable message for a transport error', async () => {
      const {tree} = await checkPendingWith(new Error('Network Error'));

      expect(byTestId(tree, 'ezkey.e2e.enrollmentDetail.noLongerActive').length).toBe(0);
      expect(byTestId(tree, 'ezkey.e2e.enrollmentDetail.removeNoLongerActive').length).toBe(0);
    });
  });

  describe('QR sign-in (#1892)', () => {
    beforeEach(() => { jest.spyOn(cryptoService, 'getPublicKey').mockResolvedValue('device'); });
    const SELECTOR = 'q3JtU1b7x0V2m9aKd8s4Zw';
    const byIdIn = (tree: renderer.ReactTestRenderer) => (id: string) =>
      tree.root.find(node => node.props.testID === id);
    const setAutoSignIn = jest.fn().mockResolvedValue(undefined);

    beforeEach(() => {
      mockUseSetEnrollmentAutoSignIn.mockReturnValue({mutateAsync: setAutoSignIn} as never);
      jest.spyOn(cryptoService, 'canUseProtectedSigning').mockResolvedValue(true);
      jest.spyOn(cryptoService, 'authenticateSecurityPreferenceDowngrade').mockResolvedValue(true);
    });

    afterEach(() => jest.restoreAllMocks());

    it('keeps the explanation collapsed until the person opens it', async () => {
      const {navigation, route} = renderDetail();
      const tree = await renderScreen(navigation, route);
      const details = () =>
        tree.root.findAll(node => node.props.testID === 'ezkey.e2e.enrollmentDetail.autoSignInDetails');
      expect(details()).toHaveLength(0);

      await renderer.act(async () => {
        byIdIn(tree)('ezkey.e2e.enrollmentDetail.autoSignInDetailsToggle').props.onPress();
      });
      expect(details().length).toBeGreaterThan(0);
    });

    it('turning automatic sign-in on asks for local authentication first', async () => {
      const {navigation, route} = renderDetail();
      const tree = await renderScreen(navigation, route);
      const toggle = byIdIn(tree)('ezkey.e2e.enrollmentDetail.autoSignInSwitch');
      expect(toggle.props.value).toBe(false);

      await renderer.act(async () => {
        await toggle.props.onValueChange(true);
      });

      expect(cryptoService.authenticateSecurityPreferenceDowngrade).toHaveBeenCalledTimes(1);
      expect(setAutoSignIn).toHaveBeenCalledWith({id: enrollmentId, enabled: true});
    });

    it.each([true, false])('a confirmed absence of credentials still requires consent (%s)', async allow => {
      jest.mocked(cryptoService.canUseProtectedSigning).mockResolvedValue(false);
      jest.spyOn(cryptoService, 'hasNoDeviceCredential').mockResolvedValue(true);
      const prompt = jest.spyOn(Alert, 'alert').mockImplementation((_title, _body, buttons) => {
        buttons?.[allow ? 1 : 0].onPress?.();
      });
      const {navigation, route} = renderDetail();
      const tree = await renderScreen(navigation, route);
      await renderer.act(async () => {
        await byIdIn(tree)('ezkey.e2e.enrollmentDetail.autoSignInSwitch').props.onValueChange(true);
      });
      expect(prompt).toHaveBeenCalledTimes(1);
      expect(setAutoSignIn).toHaveBeenCalledTimes(allow ? 1 : 0);
    });

    it('a temporarily unavailable credential does not offer a bypass', async () => {
      jest.mocked(cryptoService.canUseProtectedSigning).mockResolvedValue(false);
      jest.spyOn(cryptoService, 'hasNoDeviceCredential').mockResolvedValue(false);
      const prompt = jest.spyOn(Alert, 'alert');
      const {navigation, route} = renderDetail();
      const tree = await renderScreen(navigation, route);
      await renderer.act(async () => {
        await byIdIn(tree)('ezkey.e2e.enrollmentDetail.autoSignInSwitch').props.onValueChange(true);
      });
      expect(prompt).not.toHaveBeenCalled();
      expect(setAutoSignIn).not.toHaveBeenCalled();
    });

    it('never selects B from A even on the same installation', async () => {
      const b = {...healthyEnrollment, id: 'b', enrollmentId: '2', autoSignInEnabled: true};
      mockUseEnrollments.mockReturnValue({
        data: {enrollments: [healthyEnrollment, b], broken: [], collectionError: false},
        isLoading: false, refetch: jest.fn(),
      } as never);
      jest.mocked(cryptoService.getPublicKey).mockImplementation(async id => id === b.id ? 'device' : 'other');
      const {navigation, route} = renderDetail();
      const tree = await renderScreen(navigation, route);
      const byId = byIdIn(tree);
      await renderer.act(async () => {byId('ezkey.e2e.enrollmentDetail.checkPending').props.onPress();});
      await renderer.act(async () => {await byId('ezkey.e2e.enrollmentDetail.scanInstead').props.onPress();});
      const scanner = tree.root.findByType(EnrollmentScannerModal);
      expect(scanner.props.title).toContain(healthyEnrollment.enrollmentName);
      await renderer.act(async () => {
        scanner.props.onScanned('EZKA2|IVnkSK9CSh0SW9y-4zSeVw|57|' + SELECTOR + '|https://auth.acme.example');
      });
      expect(cryptoService.getPublicKey).not.toHaveBeenCalledWith(b.id);
      expect(mockClaimPendingAttempt).not.toHaveBeenCalled();
      expect(navigation.push).not.toHaveBeenCalled();
      expect(JSON.stringify(tree.toJSON())).toContain('Scan from Home');
    });

    it('a cancelled confirmation leaves it off', async () => {
      jest
        .spyOn(cryptoService, 'authenticateSecurityPreferenceDowngrade')
        .mockRejectedValue({code: 'EZK_AUTH_CANCELLED'});
      const {navigation, route} = renderDetail();
      const tree = await renderScreen(navigation, route);

      await renderer.act(async () => {
        await byIdIn(tree)('ezkey.e2e.enrollmentDetail.autoSignInSwitch').props.onValueChange(true);
      });

      expect(setAutoSignIn).not.toHaveBeenCalled();
      expect(JSON.stringify(tree.toJSON())).toContain('Confirmation was canceled');
    });

    it('turning it off asks nothing', async () => {
      mockUseEnrollments.mockReturnValue({
        data: {
          enrollments: [{...healthyEnrollment, autoSignInEnabled: true}],
          broken: [],
          collectionError: false,
        },
        isLoading: false,
        refetch: jest.fn(),
      } as never);
      const {navigation, route} = renderDetail();
      const tree = await renderScreen(navigation, route);

      await renderer.act(async () => {
        await byIdIn(tree)('ezkey.e2e.enrollmentDetail.autoSignInSwitch').props.onValueChange(false);
      });

      expect(cryptoService.authenticateSecurityPreferenceDowngrade).not.toHaveBeenCalled();
      expect(setAutoSignIn).toHaveBeenCalledWith({id: enrollmentId, enabled: false});
    });

    it('L4: no automatic sign-in setting on an administrator enrollment', async () => {
      mockUseEnrollments.mockReturnValue({
        data: {
          enrollments: [{...healthyEnrollment, isSystemIntegration: true, adminType: 'TENANT_ADMIN'}],
          broken: [],
          collectionError: false,
        },
        isLoading: false,
        refetch: jest.fn(),
      } as never);
      const {navigation, route} = renderDetail();
      const tree = await renderScreen(navigation, route);

      expect(
        tree.root.findAll(node => node.props.testID === 'ezkey.e2e.enrollmentDetail.autoSignIn'),
      ).toHaveLength(0);
    });

    it('"Scan the QR instead" pulls with the selector and opens the pending screen', async () => {
      mockClaimPendingAttempt.mockResolvedValue({kind: 'attempt', attempt: pendingAttempt});
      const {navigation, route} = renderDetail();
      const tree = await renderScreen(navigation, route);
      const byId = byIdIn(tree);

      await renderer.act(async () => {
        byId('ezkey.e2e.enrollmentDetail.checkPending').props.onPress();
      });
      await renderer.act(async () => {
        await byId('ezkey.e2e.enrollmentDetail.scanInstead').props.onPress();
      });
      const scanner = tree.root.findByType(EnrollmentScannerModal);
      expect(scanner.props.visible).toBe(true);

      await renderer.act(async () => {
        scanner.props.onScanned(`EZKA2|IVnkSK9CSh0SW9y-4zSeVw|57|${SELECTOR}|https://auth.acme.example`);
        await new Promise(resolve => setTimeout(resolve, 0));
      });

      expect(mockClaimPendingAttempt).toHaveBeenCalledWith(
        expect.objectContaining({id: enrollmentId}),
        57,
        expect.objectContaining({selector: SELECTOR}),
      );
      expect(navigation.push).toHaveBeenCalledWith('PendingAuth', {
        enrollmentId,
        initialAttempt: {...pendingAttempt, scanConsent: false, scanProtected: false},
      });
    });

    it('a QR for a server this phone is not enrolled with makes no call', async () => {
      const {navigation, route} = renderDetail();
      const tree = await renderScreen(navigation, route);
      const byId = byIdIn(tree);
      await renderer.act(async () => {byId('ezkey.e2e.enrollmentDetail.checkPending').props.onPress();});
      await renderer.act(async () => {await byId('ezkey.e2e.enrollmentDetail.scanInstead').props.onPress();});
      const scanner = tree.root.findByType(EnrollmentScannerModal);

      await renderer.act(async () => {
        scanner.props.onScanned(`EZKA2|IVnkSK9CSh0SW9y-4zSeVw|57|${SELECTOR}|https://auth.other.example`);
        await new Promise(resolve => setTimeout(resolve, 0));
      });

      expect(mockClaimPendingAttempt).not.toHaveBeenCalled();
      expect(JSON.stringify(tree.toJSON())).toContain('No match for this account.');
    });
  });
});
