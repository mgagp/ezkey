/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: EnrollmentDetailScreen
 * Description: Displays enrollment metadata and routes to pending auth. Optimized for the primary action: Check pending.
 * Delete enrollment moved to Danger Zone (Manage screen).
 * @since 2025
 */

import React, {useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {
  ActivityIndicator,
  Alert,
  Button,
  Keyboard,
  Platform,
  Pressable,
  ScrollView,
  Switch,
  Text,
  TextInput,
  TouchableOpacity,
  View,
} from 'react-native';
import {NativeStackScreenProps} from '@react-navigation/native-stack';
import {useTranslation} from 'react-i18next';
import {useSafeAreaInsets} from 'react-native-safe-area-context';
import {formatDateTime} from '../../utils/formatDateTime';
import {
  useDeleteEnrollment,
  useEnrollments,
  useMarkEnrollmentPendingChecked,
  useSetEnrollmentAutoSignIn,
} from '../../hooks/useEnrollments';
import {requiresProtectedApproval} from '../../services/security/approvalRequirement';
import {securityPreferenceStorage} from '../../services/storage/securityPreferenceStorage';
import {isScanCandidate} from '../../services/pendingAuth/scanSignIn';
import {useScanSignIn} from '../../hooks/useScanSignIn';
import {EnrollmentScannerModal} from '../../components/EnrollmentScannerModal';
import {cryptoService} from '../../services/crypto';
import type {PendingAttempt} from '../../services/pendingAuth/types';
import type {StoredEnrollment} from '../../services/storage/enrollmentStorage';
import {RootStackParamList} from '../../navigation/types';
import {
  isAuthAttemptBindingFailed,
  outdatedSideFromError,
  userFacingAuthApiError,
} from '../../services/api/authApiProblem';
import {useEnrollmentStore} from '../../state/enrollmentStore';
import {claimPendingAttempt} from '../../services/pendingAuth/claimPendingAttempt';
import {useAccessibilityAnnouncement} from '../../hooks/useAccessibilityAnnouncement';
import {createThemedStyles} from '../../theme';
import {
  buildEnrollmentIdentityDisplay,
  identityDisplayCopy,
} from '../../utils/enrollmentDisplay';

type Props = NativeStackScreenProps<RootStackParamList, 'EnrollmentDetail'>;

/**
 * Screen that surfaces enrollment metadata, owns pending checks, and shows the latest verified local response summary.
 * Primary action: Check pending. Delete moved to Danger Zone.
 *
 * @since 2025
 */
export const EnrollmentDetailScreen: React.FC<Props> = ({route, navigation}) => {
  const styles = useStyles();
  const {t, i18n} = useTranslation();
  const insets = useSafeAreaInsets();
  const {enrollmentId} = route.params;
  const {data, isLoading} = useEnrollments();
  const deleteEnrollment = useDeleteEnrollment();
  const markEnrollmentPendingChecked = useMarkEnrollmentPendingChecked();
  const selectedId = useEnrollmentStore(store => store.selectedId);
  const recentAuthResult = useEnrollmentStore(store =>
    enrollmentId ? store.recentAuthResults[enrollmentId] : undefined,
  );
  const targetId = enrollmentId ?? selectedId;
  const [isCheckingPending, setIsCheckingPending] = useState(false);
  // Code entry before the pull (#1651): the code the person reads on the initiating screen selects
  // the attempt. Kept in component state only, then in navigation params; never stored.
  const [isEnteringCode, setIsEnteringCode] = useState(false);
  const [autoSignInDetailsOpen, setAutoSignInDetailsOpen] = useState(false);
  const [codeInput, setCodeInput] = useState('');
  const scrollRef = useRef<React.ComponentRef<typeof ScrollView>>(null);
  const layout = useRef({
    viewport: 0,
    content: 0,
    panelTop: 0,
    continueTop: 0,
    inputTop: 0,
    inputHeight: 0,
    covered: 0,
  });
  // Android only: bottom space to add so the screen can scroll above the keyboard.
  const [androidCover, setAndroidCover] = useState(0);
  const codeReady = /^[1-9][0-9]{1,5}$/.test(codeInput);
  const [inlineFeedback, setInlineFeedback] = useState<string | undefined>();
  // Set when the last pending check got auth-attempt-binding-failed: the server no longer accepts
  // this local enrollment. Session-only (not persisted): the next successful check clears it.
  const [noLongerActive, setNoLongerActive] = useState(false);
  const recentResultStatusLabel = recentAuthResult
    ? recentAuthResult.status === 'approved'
      ? recentAuthResult.automatic
        ? t('enrollmentDetail.recentActionApprovedAutomatically')
        : t('enrollmentDetail.recentActionApproved')
      : recentAuthResult.status === 'rejected'
        ? t('enrollmentDetail.recentActionRejected')
        : t('enrollmentDetail.recentActionFailed')
    : undefined;
  // Local copy, never the signed English server message; translated at render (#1685).
  const recentResultMessage =
    recentAuthResult?.status === 'failed' ? t('pendingAuth.respondRefused') : undefined;

  useAccessibilityAnnouncement(
    recentResultMessage
      ? `${recentResultStatusLabel}. ${recentResultMessage}`
      : recentResultStatusLabel,
    recentAuthResult?.completedAt,
  );
  useAccessibilityAnnouncement(inlineFeedback);
  useAccessibilityAnnouncement(
    noLongerActive ? t('enrollmentDetail.noLongerActiveTitle') : undefined,
  );

  const enrollment = useMemo(() => {
    if (!targetId || !data) {
      return undefined;
    }
    return data.enrollments.find(item => item.id === targetId);
  }, [data, targetId]);

  const brokenEnrollment = useMemo(() => {
    if (!targetId || !data) {
      return undefined;
    }
    return data.broken.find(item => item.id === targetId);
  }, [data, targetId]);

  const identitySource = enrollment ?? brokenEnrollment?.metadata;
  const identity = useMemo(
    () =>
      identitySource
        ? buildEnrollmentIdentityDisplay(
            identitySource,
            t('enrollmentDetail.installationFallback'),
            identityDisplayCopy(t),
          )
        : undefined,
    [identitySource, t],
  );

  useEffect(() => {
    if (identity?.navTitle) {
      navigation.setOptions({title: identity.navTitle});
    }
  }, [identity, navigation]);

  // Brings the code panel above the keyboard, Continue first. With large text Continue and the
  // input do not both fit: the input wins, so the typed digits stay visible.
  const scrollToCode = useCallback(() => {
    const {viewport, content, panelTop, continueTop, inputTop, inputHeight, covered} =
      layout.current;
    // On Android the covered height is already part of the content, as bottom padding.
    const end = content - viewport + (Platform.OS === 'ios' ? covered : 0);
    const continueAtTop = panelTop + continueTop - 12;
    const inputAtBottom = panelTop + inputTop + inputHeight + 12 - (viewport - covered);
    const y = Math.max(0, Math.min(end, Math.max(continueAtTop, inputAtBottom)));
    scrollRef.current?.scrollTo({y, animated: true});
  }, []);

  useEffect(() => {
    if (!isEnteringCode) {
      return undefined;
    }
    const metrics = layout.current;
    const shown = Keyboard.addListener('keyboardDidShow', event => {
      if (Platform.OS === 'ios') {
        layout.current.covered = event.endCoordinates.height;
        scrollToCode();
        return;
      }
      // Edge-to-edge: the window is not resized despite adjustResize. Measure the overlap rather
      // than trust the keyboard height: it is zero if the window did resize, and it includes the
      // navigation bar, which the reported height does not.
      scrollRef.current?.getNativeScrollRef()?.measureInWindow((_x, top, _width, height) => {
        layout.current.covered = Math.max(0, top + height - event.endCoordinates.screenY);
        setAndroidCover(layout.current.covered);
        scrollToCode();
      });
    });
    const hidden = Keyboard.addListener('keyboardDidHide', () => {
      layout.current.covered = 0;
      setAndroidCover(0);
    });
    return () => {
      shown.remove();
      hidden.remove();
      metrics.covered = 0;
      setAndroidCover(0);
    };
  }, [isEnteringCode, scrollToCode]);

  const extractErrorMessage = useCallback(
    (error: unknown) => {
      const outdatedSide = outdatedSideFromError(error);
      if (outdatedSide) {
        return t(`protocol.${outdatedSide}`);
      }
      const fallback =
        error instanceof Error ? t('pendingAuth.requestFailed') : t('pendingAuth.unexpectedError');
      return userFacingAuthApiError(error, fallback);
    },
    [t],
  );

  const handleOpenCodeEntry = useCallback(() => {
    setInlineFeedback(undefined);
    setNoLongerActive(false);
    setIsEnteringCode(true);
  }, []);

  const handleCancelCodeEntry = useCallback(() => {
    setIsEnteringCode(false);
    setCodeInput('');
    setInlineFeedback(undefined);
  }, []);

  // "Scan the QR instead" (#1892): same scan path as Home; limit the scan to this account.
  const handleScannedAttempt = useCallback(
    (scanned: StoredEnrollment, attempt: PendingAttempt) => {
      setIsEnteringCode(false);
      setCodeInput('');
      navigation.push('PendingAuth', {enrollmentId: scanned.id, initialAttempt: attempt});
    },
    [navigation],
  );
  const scanSignIn = useScanSignIn(handleScannedAttempt, enrollment ? [enrollment] : [], navigation, true);
  useAccessibilityAnnouncement(scanSignIn.feedback);
  const autoSignInExplanation = [
    t('enrollmentDetail.autoSignInBody'),
    scanSignIn.deviceConfirmation || enrollment?.approvalPolicy === 'required'
      ? t('scanSignIn.protected')
      : t('scanSignIn.immediate'),
    t('enrollmentDetail.autoSignInReenable'),
  ].join(' ');

  // Automatic sign-in opt-in (#1892, L3): only the person turns it on, after local authentication
  // (the rule for lowering the security preference); turning it off asks nothing.
  const setEnrollmentAutoSignIn = useSetEnrollmentAutoSignIn();
  const [autoSignInBusy, setAutoSignInBusy] = useState(false);
  const [autoSignInError, setAutoSignInError] = useState<string | undefined>();
  useAccessibilityAnnouncement(autoSignInError);

  const handleToggleAutoSignIn = useCallback(
    async (next: boolean) => {
      if (!enrollment || autoSignInBusy) {
        return;
      }
      setAutoSignInBusy(true);
      setAutoSignInError(undefined);
      try {
        if (next) {
          if (await cryptoService.canUseProtectedSigning()) {
            if (!(await cryptoService.authenticateSecurityPreferenceDowngrade())) {
              setAutoSignInError(t('enrollmentDetail.autoSignInChangeUnavailable'));
              return;
            }
          } else {
            const required = requiresProtectedApproval({
              securityPreference: await securityPreferenceStorage.getSecurityLevel(),
              enrollmentApprovalPolicy: enrollment.approvalPolicy,
            });
            if (required || !(await cryptoService.hasNoDeviceCredential())) {
              setAutoSignInError(t('enrollmentDetail.autoSignInChangeUnavailable'));
              return;
            }
            const consent = await new Promise<boolean>(resolve =>
              Alert.alert(t('enrollmentDetail.autoSignInTitle'), t('scanSignIn.noLock'), [
                {text: t('scanSignIn.cancel'), onPress: () => resolve(false)},
                {text: t('scanSignIn.enable'), onPress: () => resolve(true)},
              ]),
            );
            if (!consent) {
              return;
            }
          }
          if (navigation.isFocused?.() === false) {
            return;
          }
        }
        await setEnrollmentAutoSignIn.mutateAsync({id: enrollment.id, enabled: next});
      } catch (error) {
        const nativeCode =
          typeof error === 'object' && error != null && 'code' in error ? error.code : undefined;
        setAutoSignInError(
          nativeCode === 'EZK_AUTH_CANCELLED'
            ? t('enrollmentDetail.autoSignInChangeCancelled')
            : nativeCode === 'EZK_AUTH_UNAVAILABLE'
              ? t('enrollmentDetail.autoSignInChangeUnavailable')
              : t('enrollmentDetail.autoSignInChangeFailed'),
        );
      } finally {
        setAutoSignInBusy(false);
      }
    },
    [autoSignInBusy, enrollment, navigation, setEnrollmentAutoSignIn, t],
  );

  const handleCheckPending = useCallback(async (code: number) => {
    if (!enrollment || isCheckingPending) {
      return;
    }

    setInlineFeedback(undefined);
    setNoLongerActive(false);
    setIsCheckingPending(true);
    try {
      const checkedAt = new Date().toISOString();
      try {
        await markEnrollmentPendingChecked.mutateAsync({
          id: enrollment.id,
          checkedAt,
        });
      } catch (storageError) {
        console.warn('[EnrollmentDetail] Failed to persist last verification timestamp:', storageError);
      }

      const result = await claimPendingAttempt(enrollment, code, {checkedAt});

      if (result.kind === 'none') {
        setInlineFeedback(t('pendingAuth.noMatch'));
        return;
      }

      if (result.kind === 'fail_closed') {
        setInlineFeedback(
          result.reason === 'missing_integration_public_key'
            ? t('pendingAuth.missingPendingPublicKey')
            : result.reason === 'malformed_pending_response'
              ? t('pendingAuth.malformedPendingResponse')
              : t('pendingAuth.invalidPendingSignature'),
        );
        return;
      }

      setIsEnteringCode(false);
      setCodeInput('');
      navigation.navigate('PendingAuth', {
        enrollmentId,
        initialAttempt: result.attempt,
      });
    } catch (error) {
      if (isAuthAttemptBindingFailed(error)) {
        setNoLongerActive(true);
      } else {
        setInlineFeedback(extractErrorMessage(error));
      }
    } finally {
      setIsCheckingPending(false);
    }
  }, [
    enrollment,
    enrollmentId,
    extractErrorMessage,
    isCheckingPending,
    markEnrollmentPendingChecked,
    navigation,
    t,
  ]);

  if (isLoading) {
    return (
      <View
        style={styles.loadingContainer}
        testID="ezkey.e2e.enrollmentDetail.loading"
        collapsable={false}
        accessibilityLabel={t('enrollmentDetail.loading')}>
        <ActivityIndicator accessibilityLabel={t('common.loading')} />
      </View>
    );
  }

  if (!enrollment && brokenEnrollment) {
    // Fail-open visibility, fail-closed auth: the enrollment stays identifiable but no
    // pending/respond action is offered (MOB-015 locked UI contract).
    const metadata = brokenEnrollment.metadata;
    const handleRemove = () => {
      Alert.alert(
        t('home.brokenRemoveConfirmTitle'),
        t('home.brokenRemoveConfirmMessage', {name: metadata.integrationName}),
        [
          {text: t('home.brokenRemoveCancel'), style: 'cancel'},
          {
            text: t('home.brokenRowRemove'),
            style: 'destructive',
            onPress: async () => {
              try {
                await deleteEnrollment.mutateAsync(metadata.id);
                navigation.popToTop();
              } catch (error) {
                console.warn('[EnrollmentDetail] Failed to remove unusable enrollment:', error);
              }
            },
          },
        ],
      );
    };

    return (
      <View style={styles.container} testID="ezkey.e2e.enrollmentDetail.unusable">
        <View style={styles.identityZone}>
          <Text style={styles.integrationName}>{identity?.heroTitle ?? metadata.integrationName}</Text>
          {identity?.purposeLabel ? (
            <Text style={styles.deviceLine}>{identity.purposeLabel}</Text>
          ) : null}
          {identity?.roleLabel ? (
            <Text style={styles.deviceLine}>{identity.roleLabel}</Text>
          ) : null}
          {identity?.tenantLabel ? (
            <Text style={styles.tenantLine}>{identity.tenantLabel}</Text>
          ) : null}
          {identity?.tenantDescription ? (
            <Text style={styles.tenantDescriptionLine}>{identity.tenantDescription}</Text>
          ) : null}
          {identity?.installationContext ? (
            <Text style={styles.installationLine}>{identity.installationContext}</Text>
          ) : null}
        </View>

        <View style={styles.unusableBanner}>
          <Text style={styles.unusableTitle}>{t('enrollmentDetail.unusableTitle')}</Text>
          <Text style={styles.unusableBody}>{t('enrollmentDetail.unusableBody')}</Text>
        </View>

        <TouchableOpacity
          testID="ezkey.e2e.enrollmentDetail.removeUnusable"
          style={styles.removeButton}
          onPress={handleRemove}
          disabled={deleteEnrollment.isPending}
          accessibilityRole="button"
          accessibilityLabel={t('enrollmentDetail.removeEnrollment')}>
          <Text style={styles.removeLabel}>{t('enrollmentDetail.removeEnrollment')}</Text>
        </TouchableOpacity>

        <Button title={t('enrollmentDetail.backToHome')} onPress={() => navigation.popToTop()} />
      </View>
    );
  }

  if (!enrollment) {
    return (
      <View style={styles.missingContainer}>
        <Text style={styles.missingText}>{t('enrollmentDetail.missing')}</Text>
        <Button title={t('enrollmentDetail.backToHome')} onPress={() => navigation.popToTop()} />
      </View>
    );
  }

  const lastStr = formatDateTime(enrollment.lastActivityAt, i18n.language);
  const resolvedIdentity =
    identity ??
    buildEnrollmentIdentityDisplay(
      enrollment,
      t('enrollmentDetail.installationFallback'),
      identityDisplayCopy(t),
    );
  const recentResultTimeStr = recentAuthResult
    ? formatDateTime(recentAuthResult.completedAt, i18n.language)
    : undefined;
  const recentResultBadgeStyle = recentAuthResult
    ? recentAuthResult.status === 'approved'
      ? styles.recentActionBadgeApproved
      : recentAuthResult.status === 'rejected'
        ? styles.recentActionBadgeRejected
        : styles.recentActionBadgeFailed
    : undefined;

  return (
    <ScrollView
      ref={scrollRef}
      onLayout={event => {
        layout.current.viewport = event.nativeEvent.layout.height;
      }}
      onContentSizeChange={(_width, height) => {
        layout.current.content = height;
        // Android clamps a scroll to the current content: scroll again once the padding is in.
        if (Platform.OS === 'android' && layout.current.covered > 0) {
          scrollToCode();
        }
      }}
      style={styles.scroll}
      contentContainerStyle={[
        styles.scrollContent,
        {paddingBottom: Math.max(insets.bottom, androidCover) + 20},
      ]}
      automaticallyAdjustKeyboardInsets
      keyboardShouldPersistTaps="handled"
      testID="ezkey.e2e.enrollmentDetail.screen">
      <View style={styles.identityZone}>
        <Text style={styles.integrationName} testID="ezkey.e2e.enrollmentDetail.hero">
          {resolvedIdentity.heroTitle}
        </Text>
        {resolvedIdentity.purposeLabel ? (
          <Text style={styles.deviceLine}>{resolvedIdentity.purposeLabel}</Text>
        ) : null}
        {resolvedIdentity.roleLabel ? (
          <Text style={styles.deviceLine}>{resolvedIdentity.roleLabel}</Text>
        ) : null}
        {resolvedIdentity.tenantLabel ? (
          <Text style={styles.tenantLine}>{resolvedIdentity.tenantLabel}</Text>
        ) : null}
        {resolvedIdentity.tenantDescription ? (
          <Text style={styles.tenantDescriptionLine}>{resolvedIdentity.tenantDescription}</Text>
        ) : null}
        {resolvedIdentity.installationContext ? (
          <Text style={styles.installationLine}>{resolvedIdentity.installationContext}</Text>
        ) : null}
      </View>

      <View style={styles.metaZone}>
        <Text style={styles.metaLine}>
          {t('enrollmentDetail.lastVerificationAt', {value: lastStr})}
        </Text>
      </View>

      {resolvedIdentity.showHostHint && resolvedIdentity.host ? (
        <View style={styles.serverZone} testID="ezkey.e2e.enrollmentDetail.hostHint">
          <Text style={styles.serverLabel}>{t('enrollmentDetail.server')}</Text>
          <Text style={styles.serverValue}>{resolvedIdentity.host}</Text>
        </View>
      ) : null}

      {inlineFeedback ? (
        <View style={styles.feedbackBanner}>
          <Text style={styles.feedbackText}>{inlineFeedback}</Text>
        </View>
      ) : null}

      {scanSignIn.feedback ? (
        <View style={styles.feedbackBanner} testID="ezkey.e2e.enrollmentDetail.scanFeedback">
          <Text style={styles.feedbackText}>{scanSignIn.feedback}</Text>
        </View>
      ) : null}

      {noLongerActive ? (
        <>
          <View style={styles.unusableBanner} testID="ezkey.e2e.enrollmentDetail.noLongerActive">
            <Text style={styles.unusableTitle}>{t('enrollmentDetail.noLongerActiveTitle')}</Text>
            <Text style={styles.unusableBody}>{t('enrollmentDetail.noLongerActiveBody')}</Text>
          </View>
          <TouchableOpacity
            testID="ezkey.e2e.enrollmentDetail.removeNoLongerActive"
            style={styles.removeButton}
            onPress={() =>
              // Pull-only posture: the server cannot wipe the phone, so removal stays the
              // person's decision, confirmed like the unusable-data path (MOB-015).
              Alert.alert(
                t('home.brokenRemoveConfirmTitle'),
                t('home.brokenRemoveConfirmMessage', {
                  name: resolvedIdentity.accountLabel ?? resolvedIdentity.heroTitle,
                }),
                [
                  {text: t('home.brokenRemoveCancel'), style: 'cancel'},
                  {
                    text: t('home.brokenRowRemove'),
                    style: 'destructive',
                    onPress: async () => {
                      try {
                        await deleteEnrollment.mutateAsync(enrollment.id);
                        navigation.popToTop();
                      } catch (error) {
                        console.warn('[EnrollmentDetail] Failed to remove inactive enrollment:', error);
                      }
                    },
                  },
                ],
              )
            }
            disabled={deleteEnrollment.isPending}
            accessibilityRole="button"
            accessibilityLabel={t('enrollmentDetail.removeEnrollment')}>
            <Text style={styles.removeLabel}>{t('enrollmentDetail.removeEnrollment')}</Text>
          </TouchableOpacity>
        </>
      ) : null}

      {isEnteringCode ? (
        <View
          style={styles.codePanel}
          onLayout={event => {
            layout.current.panelTop = event.nativeEvent.layout.y;
          }}
          testID="ezkey.e2e.enrollmentDetail.codePanel">
          <Text style={styles.codeTitle}>{t('enrollmentDetail.enterCodeTitle')}</Text>
          {/* Above the input (#1730): stays in view when the keyboard covers the lower screen. */}
          <TouchableOpacity
            testID="ezkey.e2e.enrollmentDetail.codeContinue"
            onLayout={event => {
              layout.current.continueTop = event.nativeEvent.layout.y;
            }}
            style={[
              styles.primaryButton,
              !codeReady || isCheckingPending || scanSignIn.isWorking ? styles.disabledButton : undefined,
            ]}
            onPress={() => handleCheckPending(Number(codeInput))}
            disabled={!codeReady || isCheckingPending || scanSignIn.isWorking}
            accessibilityRole="button"
            accessibilityState={{disabled: !codeReady || isCheckingPending || scanSignIn.isWorking, busy: isCheckingPending}}>
            <Text style={styles.primaryLabel}>
              {isCheckingPending
                ? t('enrollmentDetail.checkingPending')
                : t('enrollmentDetail.enterCodeContinue')}
            </Text>
          </TouchableOpacity>
          <TextInput
            testID="ezkey.e2e.enrollmentDetail.codeInput"
            onLayout={event => {
              layout.current.inputTop = event.nativeEvent.layout.y;
              layout.current.inputHeight = event.nativeEvent.layout.height;
            }}
            style={styles.codeInput}
            // Six digits must fit the narrowest iPhone: uncapped, the largest text hid the first two.
            maxFontSizeMultiplier={1.8}
            value={codeInput}
            onChangeText={text => {
              setInlineFeedback(undefined);
              setCodeInput(text.replace(/[^0-9]/g, '').slice(0, 6));
            }}
            keyboardType="number-pad"
            maxLength={6}
            autoFocus
            editable={!isCheckingPending && !scanSignIn.isWorking}
            accessibilityLabel={t('enrollmentDetail.enterCodeInput')}
            accessibilityHint={t('enrollmentDetail.enterCodeHint')}
          />
          <Text style={styles.codeHint}>{t('enrollmentDetail.enterCodeHint')}</Text>
          {isScanCandidate(enrollment) ? (
            <>
              <TouchableOpacity
                testID="ezkey.e2e.enrollmentDetail.scanInstead"
                style={[
                  styles.outlineButton,
                  isCheckingPending || scanSignIn.isWorking || autoSignInBusy ? styles.disabledButton : undefined,
                ]}
                onPress={() => {
                  setInlineFeedback(undefined);
                  scanSignIn.openScanner();
                }}
                disabled={isCheckingPending || scanSignIn.isWorking || autoSignInBusy}
                accessibilityRole="button"
                accessibilityHint={scanSignIn.mode}
                accessibilityState={{
                  disabled: isCheckingPending || scanSignIn.isWorking || autoSignInBusy,
                  busy: scanSignIn.isWorking,
                }}>
                <Text style={styles.outlineLabel}>
                  {scanSignIn.isWorking ? t('scanSignIn.working') : t('enrollmentDetail.scanInstead')}
                </Text>
              </TouchableOpacity>
              <Text style={styles.codeHint}>{scanSignIn.mode}</Text>
            </>
          ) : null}
          <TouchableOpacity
            testID="ezkey.e2e.enrollmentDetail.codeCancel"
            style={[styles.cancelButton, isCheckingPending || scanSignIn.isWorking ? styles.disabledButton : undefined]}
            onPress={handleCancelCodeEntry}
            disabled={isCheckingPending || scanSignIn.isWorking}
            accessibilityRole="button">
            <Text style={styles.cancelLabel}>{t('enrollmentDetail.enterCodeCancel')}</Text>
          </TouchableOpacity>
        </View>
      ) : (
        <TouchableOpacity
          testID="ezkey.e2e.enrollmentDetail.checkPending"
          style={styles.primaryButton}
          onPress={handleOpenCodeEntry}
          accessibilityRole="button">
          <Text style={styles.primaryLabel}>{t('enrollmentDetail.checkPending')}</Text>
        </TouchableOpacity>
      )}

      {recentAuthResult && !isEnteringCode ? (
        <View style={styles.recentActionCard}>
          <Text style={styles.recentActionEyebrow}>{t('enrollmentDetail.recentActionLabel')}</Text>
          <Text
            style={[styles.recentActionTitleLine, recentResultBadgeStyle]}
            testID="ezkey.e2e.enrollmentDetail.recentActionStatus">
            {recentResultStatusLabel}
          </Text>
          {recentResultMessage ? (
            <Text style={styles.recentActionMessage}>{recentResultMessage}</Text>
          ) : null}
          {recentResultTimeStr ? (
            <Text style={styles.recentActionMeta}>
              {t('enrollmentDetail.recentActionAt', {value: recentResultTimeStr})}
            </Text>
          ) : null}
        </View>
      ) : null}

      {/* L4: never offered on an administrator (system-integration) enrollment. */}
      {!enrollment.isSystemIntegration && enrollment.adminType == null && !isEnteringCode ? (
        <View style={styles.autoSignInCard} testID="ezkey.e2e.enrollmentDetail.autoSignIn">
          <View style={styles.autoSignInRow}>
            <Text style={styles.autoSignInTitle}>{t('enrollmentDetail.autoSignInTitle')}</Text>
            <Switch
              testID="ezkey.e2e.enrollmentDetail.autoSignInSwitch"
              value={enrollment.autoSignInEnabled === true}
              onValueChange={handleToggleAutoSignIn}
              disabled={autoSignInBusy}
              accessibilityLabel={t('enrollmentDetail.autoSignInTitle')}
              accessibilityHint={autoSignInExplanation}
            />
          </View>
          <Pressable
            testID="ezkey.e2e.enrollmentDetail.autoSignInDetailsToggle"
            onPress={() => setAutoSignInDetailsOpen(open => !open)}
            accessibilityRole="button"
            accessibilityState={{expanded: autoSignInDetailsOpen}}
            style={styles.autoSignInDetailsToggle}>
            <Text style={styles.autoSignInDetailsLabel}>
              {autoSignInDetailsOpen ? t('enrollmentDetail.autoSignInHideDetails') : t('enrollmentDetail.autoSignInShowDetails')}
            </Text>
          </Pressable>
          {autoSignInDetailsOpen ? (
            <Text testID="ezkey.e2e.enrollmentDetail.autoSignInDetails" style={styles.autoSignInBody}>
              {autoSignInExplanation}
            </Text>
          ) : null}
          {autoSignInError ? (
            <Text style={styles.autoSignInError}>{autoSignInError}</Text>
          ) : null}
        </View>
      ) : null}

      <EnrollmentScannerModal
        key={scanSignIn.sessionId}
        visible={scanSignIn.scannerVisible}
        onDismiss={scanSignIn.closeScanner}
        onScanned={scanSignIn.handleScanned}
        onAmbiguous={scanSignIn.handleAmbiguous}
        title={[enrollment.enrollmentName, scanSignIn.mode].filter(Boolean).join(' · ')}
        cancelLabel={t('scanSignIn.cancel')}
        debugPaste={
          scanSignIn.debugPasteAvailable
            ? {
                placeholder: t('scanSignIn.debugPastePlaceholder'),
                actionLabel: t('scanSignIn.debugPasteAction'),
              }
            : undefined
        }
      />
    </ScrollView>
  );
};

const useStyles = createThemedStyles(colors => ({
  autoSignInCard: {
    backgroundColor: colors.surface,
    borderRadius: 12,
    padding: 16,
    borderWidth: 1,
    borderColor: colors.border,
    gap: 8,
  },
  autoSignInRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 12,
  },
  autoSignInTitle: {
    flex: 1,
    fontSize: 15,
    fontWeight: '600',
    color: colors.textPrimary,
  },
  autoSignInDetailsToggle: {
    alignSelf: 'flex-start',
    minHeight: 44,
    justifyContent: 'center',
  },
  autoSignInDetailsLabel: {
    fontSize: 14,
    fontWeight: '600',
    color: colors.primaryLight,
  },
  autoSignInBody: {
    fontSize: 13,
    color: colors.textSecondary,
    lineHeight: 18,
  },
  autoSignInError: {
    fontSize: 13,
    color: colors.textPrimary,
    lineHeight: 18,
  },
  container: {
    flex: 1,
    padding: 20,
    gap: 16,
    backgroundColor: colors.background,
  },
  scroll: {
    flex: 1,
    backgroundColor: colors.background,
  },
  scrollContent: {
    padding: 20,
    gap: 16,
  },
  identityZone: {
    backgroundColor: colors.surface,
    borderRadius: 12,
    padding: 16,
    borderWidth: 1,
    borderColor: colors.border,
  },
  installationLine: {
    fontSize: 14,
    fontWeight: '600',
    color: colors.textBody,
  },
  integrationName: {
    fontSize: 18,
    fontWeight: '600',
    color: colors.textPrimary,
  },
  tenantLine: {
    fontSize: 14,
    color: colors.textMuted,
    marginTop: 6,
  },
  tenantDescriptionLine: {
    fontSize: 13,
    color: colors.textSubtle,
    marginTop: 4,
    lineHeight: 18,
  },
  deviceLine: {
    fontSize: 13,
    color: colors.textSecondary,
    marginTop: 6,
  },
  metaZone: {
    paddingHorizontal: 4,
    gap: 4,
  },
  metaLine: {
    fontSize: 12,
    color: colors.textMuted,
    lineHeight: 18,
  },
  serverZone: {
    backgroundColor: colors.surfaceMuted,
    borderRadius: 8,
    padding: 12,
    borderWidth: 1,
    borderColor: colors.borderStrong,
  },
  serverLabel: {
    fontSize: 10,
    fontWeight: '600',
    color: colors.primaryMuted,
    textTransform: 'uppercase',
    letterSpacing: 0.5,
    marginBottom: 4,
  },
  serverValue: {
    fontSize: 12,
    color: colors.primaryLight,
  },
  feedbackBanner: {
    backgroundColor: colors.primaryTint,
    borderLeftWidth: 4,
    borderLeftColor: colors.primaryLight,
    borderRadius: 8,
    paddingVertical: 12,
    paddingHorizontal: 16,
  },
  feedbackText: {
    fontSize: 14,
    color: colors.textAccent,
    lineHeight: 20,
  },
  primaryButton: {
    backgroundColor: colors.primary,
    borderRadius: 12,
    paddingVertical: 16,
    alignItems: 'center',
    marginTop: 8,
  },
  disabledButton: {
    opacity: 0.7,
  },
  codePanel: {
    backgroundColor: colors.surface,
    borderRadius: 12,
    padding: 16,
    borderWidth: 1,
    borderColor: colors.borderCard,
    gap: 12,
  },
  codeTitle: {
    fontSize: 16,
    fontWeight: '600',
    color: colors.textPrimary,
  },
  codeInput: {
    borderWidth: 2,
    borderColor: colors.borderFocus,
    borderRadius: 10,
    paddingVertical: 12,
    paddingHorizontal: 16,
    fontSize: 28,
    fontWeight: '600',
    letterSpacing: 6,
    textAlign: 'center',
    color: colors.textPrimary,
  },
  codeHint: {
    fontSize: 13,
    color: colors.textMuted,
    lineHeight: 18,
  },
  // Secondary action: outlined, same shape as the primary button (Material outlined / HIG bordered).
  outlineButton: {
    minHeight: 48,
    borderRadius: 12,
    borderWidth: 1.5,
    borderColor: colors.primary,
    paddingVertical: 12,
    alignItems: 'center',
    justifyContent: 'center',
  },
  outlineLabel: {
    fontSize: 16,
    fontWeight: '600',
    color: colors.primaryLight,
    textAlign: 'center',
  },
  // Dismissive action: quieter neutral outline, still a button with a 48 dp target.
  cancelButton: {
    minHeight: 48,
    borderRadius: 12,
    borderWidth: 1,
    borderColor: colors.borderMuted,
    paddingVertical: 12,
    alignItems: 'center',
    justifyContent: 'center',
  },
  cancelLabel: {
    fontSize: 16,
    color: colors.textSecondary,
    textAlign: 'center',
  },
  primaryLabel: {
    fontSize: 17,
    fontWeight: '600',
    color: colors.textOnPrimary,
  },
  recentActionCard: {
    backgroundColor: colors.surface,
    borderRadius: 12,
    padding: 16,
    borderWidth: 1,
    borderColor: colors.borderCard,
    gap: 8,
  },
  recentActionEyebrow: {
    fontSize: 12,
    fontWeight: '700',
    textTransform: 'uppercase',
    letterSpacing: 0.4,
    color: colors.textMuted,
  },
  recentActionTitleLine: {
    fontSize: 18,
    fontWeight: '600',
    color: colors.textPrimary,
  },
  recentActionBadgeApproved: {
    color: colors.success,
  },
  recentActionBadgeRejected: {
    color: colors.errorSoft,
  },
  recentActionBadgeFailed: {
    color: colors.caution,
  },
  recentActionMessage: {
    fontSize: 14,
    lineHeight: 20,
    color: colors.textBody,
  },
  recentActionMeta: {
    fontSize: 13,
    color: colors.textMuted,
  },
  unusableBanner: {
    backgroundColor: colors.cautionBg,
    borderLeftWidth: 4,
    borderLeftColor: colors.caution,
    borderRadius: 8,
    paddingVertical: 12,
    paddingHorizontal: 16,
    gap: 6,
  },
  unusableTitle: {
    fontSize: 16,
    fontWeight: '600',
    color: colors.caution,
  },
  unusableBody: {
    fontSize: 14,
    color: colors.textBody,
    lineHeight: 20,
  },
  removeButton: {
    backgroundColor: colors.danger,
    borderRadius: 12,
    paddingVertical: 16,
    alignItems: 'center',
    marginTop: 8,
  },
  removeLabel: {
    fontSize: 17,
    fontWeight: '600',
    color: colors.textOnDanger,
  },
  missingContainer: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    padding: 24,
    gap: 16,
    backgroundColor: colors.background,
  },
  missingText: {
    fontSize: 16,
    color: colors.textPrimary,
    textAlign: 'center',
  },
  loadingContainer: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    backgroundColor: colors.background,
  },
}));
