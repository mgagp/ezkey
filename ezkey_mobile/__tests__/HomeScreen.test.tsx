/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Home screen smoke: list Maestro ids, wizard/detail navigation, MOB-015 unusable banner.
 * Pull-model: this screen must not call claimPendingAttempt (asserted via absent mock).
 */

import React from 'react';
import {cryptoService} from '../app/services/crypto';
import {Alert, Text} from 'react-native';
import renderer from 'react-test-renderer';
import {useNavigation} from '@react-navigation/native';
import {HomeScreen} from '../app/screens/Home';
import {
  useDeleteEnrollment,
  useEnrollments,
  useRefreshInstallationMetadata,
} from '../app/hooks/useEnrollments';
import {useEnrollmentStore} from '../app/state/enrollmentStore';
import {EnrollmentScannerModal} from '../app/components/EnrollmentScannerModal';
import {claimPendingAttempt} from '../app/services/pendingAuth/claimPendingAttempt';

jest.mock('../app/hooks/useEnrollments', () => ({
  useEnrollments: jest.fn(),
  useDeleteEnrollment: jest.fn(),
  useRefreshInstallationMetadata: jest.fn(),
  useSetEnrollmentAutoSignIn: jest.fn(() => ({mutateAsync: jest.fn(), isPending: false})),
  useMarkEnrollmentPendingChecked: jest.fn(() => ({mutateAsync: jest.fn()})),
}));

jest.mock('../app/services/pendingAuth/claimPendingAttempt', () => ({
  claimPendingAttempt: jest.fn(),
}));

jest.mock('@react-navigation/native', () => ({
  useNavigation: jest.fn(),
}));

jest.mock('react-native-safe-area-context', () => ({
  useSafeAreaInsets: () => ({top: 0, bottom: 0, left: 0, right: 0}),
}));

jest.mock('../app/services/play/playUpdate', () => ({
  checkFlexiblePlayUpdate: jest.fn().mockResolvedValue({available: false}),
  getDismissedPlayUpdateVersionCode: jest.fn(),
  setDismissedPlayUpdateVersionCode: jest.fn(),
  startFlexiblePlayUpdate: jest.fn(),
}));

const mockUseEnrollments = jest.mocked(useEnrollments);
const mockUseDeleteEnrollment = jest.mocked(useDeleteEnrollment);
const mockUseRefreshInstallationMetadata = jest.mocked(useRefreshInstallationMetadata);
const mockUseNavigation = jest.mocked(useNavigation);
const mockNavigate = jest.fn();
const mockPush = jest.fn();

const healthyEnrollment = {
  id: 'iaaaaaaaaaaaaaaaa_e1',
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
  createdAt: '2026-04-20T10:00:00.000Z',
  lastActivityAt: '2026-04-21T10:00:00.000Z',
};

describe('HomeScreen', () => {
  beforeEach(() => {
    jest.clearAllMocks();
    useEnrollmentStore.getState().clear();
    mockUseNavigation.mockReturnValue({navigate: mockNavigate, push: mockPush} as never);
    mockUseDeleteEnrollment.mockReturnValue({isPending: false, mutate: jest.fn()} as never);
    mockUseRefreshInstallationMetadata.mockReturnValue({
      isPending: false,
      mutate: jest.fn(),
    } as never);
    mockUseEnrollments.mockReturnValue({
      data: {enrollments: [], broken: [], collectionError: false},
      isLoading: false,
      refetch: jest.fn(),
    } as never);
  });

  it('renders grouped list Maestro ids for a healthy enrollment', async () => {
    mockUseEnrollments.mockReturnValue({
      data: {enrollments: [healthyEnrollment], broken: [], collectionError: false},
      isLoading: false,
      refetch: jest.fn(),
    } as never);

    let tree: renderer.ReactTestRenderer;
    await renderer.act(async () => {
      tree = renderer.create(<HomeScreen />);
    });

    expect(
      tree!.root.findAll(node => node.props.testID === 'ezkey.e2e.home.root').length,
    ).toBeGreaterThan(0);
    expect(
      tree!.root.findAll(
        node =>
          node.props.testID ===
          `ezkey.e2e.home.enrollment.${healthyEnrollment.enrollmentId}`,
      ).length,
    ).toBeGreaterThan(0);
    const textContent = tree!.root
      .findAllByType(Text)
      .map(node => node.props.children)
      .flat()
      .join(' ');
    expect(textContent).toContain('Tenant');
    expect(textContent).toContain('Tenant Red');
  });

  it('shows the added date only on cards that would otherwise look identical', async () => {
    const recreated = {
      ...healthyEnrollment,
      id: 'iaaaaaaaaaaaaaaaa_e2',
      enrollmentId: '2',
      enrollmentProofToken: 'token-2',
      createdAt: '2026-04-22T10:00:00.000Z',
    };
    const other = {
      ...healthyEnrollment,
      id: 'iaaaaaaaaaaaaaaaa_e3',
      enrollmentId: '3',
      enrollmentName: 'Galaxy S30',
    };
    mockUseEnrollments.mockReturnValue({
      data: {enrollments: [healthyEnrollment, recreated, other], broken: [], collectionError: false},
      isLoading: false,
      refetch: jest.fn(),
    } as never);

    let tree: renderer.ReactTestRenderer;
    await renderer.act(async () => {
      tree = renderer.create(<HomeScreen />);
    });

    const addedAt = (serverId: string) =>
      tree!.root.findAll(
        node => node.props.testID === `ezkey.e2e.home.enrollment.${serverId}.addedAt`,
      );
    expect(addedAt('1').length).toBeGreaterThan(0);
    expect(addedAt('2').length).toBeGreaterThan(0);
    expect(addedAt('3').length).toBe(0);
  });

  it('navigates to EnrollmentDetail and records the selected enrollment', async () => {
    mockUseEnrollments.mockReturnValue({
      data: {enrollments: [healthyEnrollment], broken: [], collectionError: false},
      isLoading: false,
      refetch: jest.fn(),
    } as never);

    let tree: renderer.ReactTestRenderer;
    await renderer.act(async () => {
      tree = renderer.create(<HomeScreen />);
    });

    const row = tree!.root.find(
      node =>
        node.props.testID === `ezkey.e2e.home.enrollment.${healthyEnrollment.enrollmentId}`,
    );

    await renderer.act(async () => {
      row.props.onPress();
    });

    expect(useEnrollmentStore.getState().selectedId).toBe(healthyEnrollment.id);
    expect(mockNavigate).toHaveBeenCalledWith('EnrollmentDetail', {
      enrollmentId: healthyEnrollment.id,
    });
  });

  it('opens the enrollment wizard from the add FAB', async () => {
    let tree: renderer.ReactTestRenderer;
    await renderer.act(async () => {
      tree = renderer.create(<HomeScreen />);
    });

    const fab = tree!.root.find(node => node.props.testID === 'ezkey.e2e.home.fabAddEnrollment');

    await renderer.act(async () => {
      fab.props.onPress();
    });

    expect(mockNavigate).toHaveBeenCalledWith('EnrollmentWizard');
  });

  it('shows the unusable-local banner when the collection is corrupt', async () => {
    mockUseEnrollments.mockReturnValue({
      data: {enrollments: [], broken: [], collectionError: true},
      isLoading: false,
      refetch: jest.fn(),
    } as never);

    let tree: renderer.ReactTestRenderer;
    await renderer.act(async () => {
      tree = renderer.create(<HomeScreen />);
    });

    expect(
      tree!.root.findAll(node => node.props.testID === 'ezkey.e2e.home.unusableLocalData').length,
    ).toBeGreaterThan(0);
    const textContent = tree!.root
      .findAllByType(Text)
      .map(node => node.props.children)
      .flat()
      .join(' ');
    expect(textContent).toContain('Saved enrollment data is unusable');
  });

  it('shows the unusable-local banner when every row is broken', async () => {
    mockUseEnrollments.mockReturnValue({
      data: {
        enrollments: [],
        collectionError: false,
        broken: [
          {
            id: healthyEnrollment.id,
            reason: 'secret_rehydration_failed',
            metadata: healthyEnrollment,
          },
        ],
      },
      isLoading: false,
      refetch: jest.fn(),
    } as never);

    let tree: renderer.ReactTestRenderer;
    await renderer.act(async () => {
      tree = renderer.create(<HomeScreen />);
    });

    expect(
      tree!.root.findAll(node => node.props.testID === 'ezkey.e2e.home.unusableLocalData').length,
    ).toBeGreaterThan(0);
  });
  it('does not re-trigger a failed installation refresh while enrollment data is unchanged (#1436)', async () => {
    const mutate = jest.fn();
    const enrollmentsResult = (enrollments: unknown[]) =>
      ({
        data: {enrollments, broken: [], collectionError: false},
        isLoading: false,
        refetch: jest.fn(),
      }) as never;
    const render = async (isPending: boolean, enrollments: unknown[]) => {
      mockUseRefreshInstallationMetadata.mockReturnValue({isPending, mutate} as never);
      mockUseEnrollments.mockReturnValue(enrollmentsResult(enrollments));
      await renderer.act(async () => {
        tree.update(<HomeScreen />);
      });
    };

    let tree!: renderer.ReactTestRenderer;
    mockUseRefreshInstallationMetadata.mockReturnValue({isPending: false, mutate} as never);
    mockUseEnrollments.mockReturnValue(enrollmentsResult([healthyEnrollment]));
    await renderer.act(async () => {
      tree = renderer.create(<HomeScreen />);
    });
    expect(mutate).toHaveBeenCalledTimes(1);

    // The refresh fails (no verified instance-info): isPending flips true then false, and a refetch
    // hands back a new array with unchanged content. None of this may start a new attempt.
    await render(true, [healthyEnrollment]);
    await render(false, [healthyEnrollment]);
    await render(true, [{...healthyEnrollment}]);
    await render(false, [{...healthyEnrollment}]);
    expect(mutate).toHaveBeenCalledTimes(1);

    // A change of the enrollment set allows exactly one new attempt.
    const grown = [
      healthyEnrollment,
      {...healthyEnrollment, id: 'iaaaaaaaaaaaaaaaa_e9', enrollmentId: '9'},
    ];
    await render(false, grown);
    await render(true, grown);
    await render(false, grown);
    expect(mutate).toHaveBeenCalledTimes(2);
  });

  describe('Scan to sign in (#1892)', () => {
    beforeEach(() => { jest.spyOn(cryptoService, 'getPublicKey').mockResolvedValue('device'); });
    const SELECTOR = 'q3JtU1b7x0V2m9aKd8s4Zw';

    const qr = 'EZKA2|IVnkSK9CSh0SW9y-4zSeVw|57|' + SELECTOR + '|https://auth.acme.example';
    const setupScanner = async (account = healthyEnrollment) => {
      mockUseEnrollments.mockReturnValue({
        data: {enrollments: [account], broken: [], collectionError: false},
        isLoading: false, refetch: jest.fn(),
      } as never);
      let tree!: renderer.ReactTestRenderer;
      await renderer.act(async () => {
        tree = renderer.create(<HomeScreen />);
      });
      return tree;
    };
    const open = async (tree: renderer.ReactTestRenderer) => {
      await renderer.act(async () => {
        await tree.root.find(node => node.props.testID === 'ezkey.e2e.home.scanToSignIn').props.onPress();
      });
      return tree.root.findByType(EnrollmentScannerModal).props;
    };

    it('hides scan when only administrators are enrolled', async () => {
      const admin = {...healthyEnrollment, isSystemIntegration: true};
      const tree = await setupScanner(admin);
      expect(tree.root.findAll(node => node.props.testID === 'ezkey.e2e.home.scanToSignIn')).toHaveLength(0);
    });

    it('shows the mode cue outside the button and explains risk without opening the camera (#1910)', async () => {
      const alert = jest.spyOn(Alert, 'alert').mockImplementation(() => undefined);
      const tree = await setupScanner();
      const cue = tree.root.find(node => node.props.testID === 'ezkey.e2e.home.scanMode');
      expect(JSON.stringify(cue.props.children)).toContain('review the request');
      const button = tree.root.find(node => node.props.testID === 'ezkey.e2e.home.scanToSignIn');
      expect(button.props.accessibilityLabel).toContain('review the request');
      const info = tree.root.find(node => node.props.testID === 'ezkey.e2e.home.scanToSignInInfo');
      await renderer.act(async () => { info.props.onPress(); });
      expect(alert).toHaveBeenCalledWith('Before you scan', expect.stringContaining('approves right away'), expect.any(Array));
      expect(tree.root.findByType(EnrollmentScannerModal).props.visible).toBe(false);
      alert.mockRestore();
    });

    it('rejects multiple codes, stale callbacks and duplicate frames', async () => {
      const tree = await setupScanner();
      const first = await open(tree);
      expect(first.title).toContain('review the request');
      await renderer.act(async () => {
        first.onAmbiguous();
        first.onScanned(qr);
      });
      expect(JSON.stringify(tree.toJSON())).toContain('just one QR');
      const second = await open(tree);
      await renderer.act(async () => {
        first.onScanned(qr);
        first.onAmbiguous();
      });
      expect(claimPendingAttempt).not.toHaveBeenCalled();
      jest.mocked(claimPendingAttempt).mockResolvedValue({kind: 'none'});
      await renderer.act(async () => {
        second.onScanned(qr);
        second.onScanned(qr);
      });
      expect(claimPendingAttempt).toHaveBeenCalledTimes(1);
    });

    it('does not follow a late pending response after leaving the screen', async () => {
      const tree = await setupScanner();
      const scanner = await open(tree);
      let complete!: () => void;
      jest.mocked(claimPendingAttempt).mockImplementation(() => new Promise(resolve => {
        complete = () => resolve({kind: 'attempt', attempt: {autoAcceptEligible: true} as never});
      }));
      await renderer.act(async () => { scanner.onScanned(qr); });
      expect(claimPendingAttempt).toHaveBeenCalledTimes(1);
      await renderer.act(async () => { tree.unmount(); });
      await renderer.act(async () => { complete(); });
      expect(mockPush).not.toHaveBeenCalled();
    });

    it('retains the review promised before a later cache update', async () => {
      const tree = await setupScanner();
      await open(tree);
      mockUseEnrollments.mockReturnValue({
        data: {enrollments: [{...healthyEnrollment, autoSignInEnabled: true}], broken: [], collectionError: false},
        isLoading: false, refetch: jest.fn(),
      } as never);
      await renderer.act(async () => { tree.update(<HomeScreen />); });
      const scanner = tree.root.findByType(EnrollmentScannerModal).props;
      expect(scanner.title).toContain('review the request');
      jest.mocked(claimPendingAttempt).mockResolvedValue({kind: 'attempt', attempt: {autoAcceptEligible: true} as never});
      await renderer.act(async () => { scanner.onScanned(qr); });
      expect(mockPush).toHaveBeenLastCalledWith('PendingAuth', expect.objectContaining({
        initialAttempt: expect.objectContaining({scanConsent: false}),
      }));
    });

    it('is absent without an enrollment', async () => {
      let tree: renderer.ReactTestRenderer;
      await renderer.act(async () => {
        tree = renderer.create(<HomeScreen />);
      });
      expect(
        tree!.root.findAll(node => node.props.testID === 'ezkey.e2e.home.scanToSignIn'),
      ).toHaveLength(0);
    });

    it('opens the scanner and stacks Detail under the pending screen for a scanned attempt', async () => {
      const attempt = {
        authAttemptId: '42',
        authAttemptProofToken: 'tok',
        authAttemptProofTokenSignedByIntegration: 'sig',
        integrationName: 'Admin Console',
        createdAt: '2026-01-01T00:00:00.000Z',
        challengeCode: 57,
        autoAcceptEligible: true,
      };
      jest.mocked(claimPendingAttempt).mockResolvedValue({kind: 'attempt', attempt});
      mockUseEnrollments.mockReturnValue({
        data: {
          enrollments: [{...healthyEnrollment, integrationPublicKey: 'pk'}],
          broken: [],
          collectionError: false,
        },
        isLoading: false,
        refetch: jest.fn(),
      } as never);

      let tree: renderer.ReactTestRenderer;
      await renderer.act(async () => {
        tree = renderer.create(<HomeScreen />);
      });
      await renderer.act(async () => {
        await tree!.root
          .find(node => node.props.testID === 'ezkey.e2e.home.scanToSignIn')
          .props.onPress();
      });
      const scanner = tree!.root.findByType(EnrollmentScannerModal);
      expect(scanner.props.visible).toBe(true);

      await renderer.act(async () => {
        scanner.props.onScanned(`EZKA2|IVnkSK9CSh0SW9y-4zSeVw|57|${SELECTOR}|https://auth.acme.example`);
        await new Promise(resolve => setTimeout(resolve, 0));
      });

      expect(mockPush).toHaveBeenNthCalledWith(1, 'EnrollmentDetail', {
        enrollmentId: healthyEnrollment.id,
      });
      expect(mockPush).toHaveBeenNthCalledWith(2, 'PendingAuth', {
        enrollmentId: healthyEnrollment.id,
        initialAttempt: {...attempt, scanConsent: false, scanProtected: false},
      });
    });

    it('refuses a malformed sign-in QR without a call', async () => {
      mockUseEnrollments.mockReturnValue({
        data: {enrollments: [healthyEnrollment], broken: [], collectionError: false},
        isLoading: false,
        refetch: jest.fn(),
      } as never);
      let tree: renderer.ReactTestRenderer;
      await renderer.act(async () => {
        tree = renderer.create(<HomeScreen />);
      });
      await renderer.act(async () => {
        await tree!.root.find(node => node.props.testID === 'ezkey.e2e.home.scanToSignIn').props.onPress();
      });
      await renderer.act(async () => {
        tree!.root.findByType(EnrollmentScannerModal).props.onScanned('EZKA1|1|57');
        await new Promise(resolve => setTimeout(resolve, 0));
      });
      expect(claimPendingAttempt).not.toHaveBeenCalled();
      expect(JSON.stringify(tree!.toJSON())).toContain('Enter the code');
    });
  });
});
