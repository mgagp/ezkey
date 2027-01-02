/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: PendingAuthScreen
 * Description: React Native screen orchestrating the device-side pending and respond flows.
 *              All business logic is delegated to {@link usePendingAuth}.
 * Security Context: Embeds the polling model, proof token usage, and read-once semantics described in
 *                   docs/features/AUTH_SECURITY.md to keep user actions intentional and replay resistant.
 * UX: Approve and Deny. Leaving the screen with a loaded pending attempt (hardware back / gesture)
 *     is treated as Deny via Auth API respond(accepted=false) so Admin login wait unblocks (#831).
 *     Do not leave PENDING until TTL when the user explicitly abandons the request.
 * @since 2025
 */

import React, {useCallback, useEffect} from 'react';
import {ActivityIndicator, ScrollView, Text, TouchableOpacity, View} from 'react-native';
import {NativeStackScreenProps} from '@react-navigation/native-stack';
import {useTranslation} from 'react-i18next';
import {RootStackParamList} from '../../navigation/types';
import {usePendingAuth, tracePendingAuthRespond} from '../../hooks/usePendingAuth';
import {useSensitiveScreen} from '../../hooks/useSensitiveScreen';
import {useAccessibilityAnnouncement} from '../../hooks/useAccessibilityAnnouncement';
import {createThemedStyles} from '../../theme';

type Props = NativeStackScreenProps<RootStackParamList, 'PendingAuth'>;

/**
 * Presents the current pending authentication attempt for a selected enrollment and enables the user to accept or deny it.
 * All business logic (load, crypto, sign, verify) is handled by {@link usePendingAuth}.
 *
 * @param route React Navigation route containing the target enrollment identifier.
 * @since 2025
 */
export const PendingAuthScreen: React.FC<Props> = ({route, navigation}) => {
  const styles = useStyles();
  const {t} = useTranslation();
  const {enrollmentId, initialAttempt} = route.params;

  // No screenshots, overlays or obscured touches while a decision is on screen (#1154).
  useSensitiveScreen(navigation);

  const navigateToEnrollmentDetail = useCallback(
    () => navigation.navigate('EnrollmentDetail', {enrollmentId}),
    [navigation, enrollmentId],
  );

  const {
    isEnrollmentLoading,
    attempt,
    globalError,
    globalErrorRetryable,
    cancelNotice,
    isProcessing,
    primaryTitle,
    secondaryTitle,
    roleLabel,
    handleRespond,
    isAutoSigningIn,
    autoSignInCompleted,
    autoSignInUncertain,
    autoSignInSaving,
    autoSignInTarget,
    turnOffAutoSignIn,
    autoSignInTurnedOff,
    autoSignInTurnOffFailed,
    finishAutoSignIn,
    hasSubmittedServerDecision,
    isRespondInFlight,
    isAutoInFlight,
    dismissRetryableErrorKeepAttempt,
  } = usePendingAuth(enrollmentId, initialAttempt, {
    canGoBack: () => navigation.canGoBack(),
    isFocused: () => navigation.isFocused?.() !== false,
    goBack: () => navigation.goBack(),
    navigateToEnrollmentDetail,
  });

  // Leave with a loaded pending attempt → Auth API deny so passwordless-wait unblocks (#831).
  // Skip when approve/deny is already in flight (sync ref) so leave cannot send a second deny (#833 m2).
  // isRespondInFlight already covers the isProcessing window — do not also check isProcessing.
  // Automatic sign-in (#1892): hold a leave while its respond runs. Leaving then would hide the
  // result screen and its Turn off action (R5 bound). The hook clears the hold on every exit before
  // any navigation (result, signed refusal, error), and the HTTP client times out.
  useEffect(() => {
    const unsubscribe = navigation.addListener('beforeRemove', e => {
      if (isAutoInFlight()) {
        e.preventDefault();
        return;
      }
      if (!attempt || hasSubmittedServerDecision() || isRespondInFlight()) {
        return;
      }
      e.preventDefault();
      tracePendingAuthRespond('pendingAuth_leave_as_deny', {
        authAttemptId: attempt.authAttemptId,
      });
      void handleRespond(false).finally(() => {
        // Successful deny already navigates via handleReturnToEnrollmentDetail.
        // On failure, still allow leave so the user is not trapped on this screen.
        if (!hasSubmittedServerDecision()) {
          navigation.dispatch(e.data.action);
        }
      });
    });
    return unsubscribe;
  }, [
    navigation,
    attempt,
    handleRespond,
    hasSubmittedServerDecision,
    isRespondInFlight,
    isAutoInFlight,
  ]);

  useAccessibilityAnnouncement(globalError);
  useAccessibilityAnnouncement(cancelNotice);
  useAccessibilityAnnouncement(
    autoSignInCompleted
      ? t('pendingAuth.autoSignedInBody', {name: autoSignInTarget ?? ''})
      : undefined,
  );
  useAccessibilityAnnouncement(autoSignInTurnedOff ? t('pendingAuth.autoTurnedOff') : undefined);

  const handleInactiveBack = useCallback(() => {
    if (navigation.canGoBack()) {
      navigation.goBack();
      return;
    }
    navigateToEnrollmentDetail();
  }, [navigation, navigateToEnrollmentDetail]);

  const turnOffAction = autoSignInTurnedOff ? (
    <Text style={styles.autoBody} testID="ezkey.e2e.pendingAuth.autoTurnedOff">
      {t('pendingAuth.autoTurnedOff')}
    </Text>
  ) : (
    <>
      <Text style={styles.autoHint}>{t('pendingAuth.autoNotYouHint')}</Text>
      <TouchableOpacity
        testID="ezkey.e2e.pendingAuth.autoTurnOff"
        onPress={turnOffAutoSignIn}
        disabled={autoSignInSaving}
        style={styles.secondaryButton}
        accessibilityRole="button">
        <Text style={styles.secondaryLabel}>{t('pendingAuth.autoTurnOff')}</Text>
      </TouchableOpacity>
      {autoSignInTurnOffFailed ? (
        <Text style={styles.autoHint}>{t('pendingAuth.autoTurnOffFailed')}</Text>
      ) : null}
    </>
  );

  return (
    <View style={styles.container}>
      {isEnrollmentLoading ? (
        <View style={styles.loading}>
          <ActivityIndicator />
          <Text style={styles.loadingText}>{t('pendingAuth.loading')}</Text>
        </View>
      ) : globalError ? (
        <ScrollView
          contentContainerStyle={styles.errorState}
          testID="ezkey.e2e.pendingAuth.globalErrorState">
          <Text style={styles.errorTitle}>{t('pendingAuth.errorTitle')}</Text>
          <Text style={styles.errorBody}>{globalError}</Text>
          {autoSignInUncertain ? (
            <>
              <Text style={styles.autoBody}>{autoSignInTarget}</Text>
              {turnOffAction}
            </>
          ) : null}
          {globalErrorRetryable ? (
            <TouchableOpacity
              testID="ezkey.e2e.pendingAuth.tryAgain"
              // 503 (and other retryable respond errors) keep the loaded attempt: a new pull would
              // land on 204 while the attempt is READ (#833).
              onPress={dismissRetryableErrorKeepAttempt}
              style={styles.secondaryButton}
              accessibilityRole="button">
              <Text style={styles.secondaryLabel}>{t('pendingAuth.tryAgain')}</Text>
            </TouchableOpacity>
          ) : (
            <TouchableOpacity
              testID="ezkey.e2e.pendingAuth.inactiveBack"
              onPress={handleInactiveBack}
              style={styles.secondaryButton}
              accessibilityRole="button">
              <Text style={styles.secondaryLabel}>{t('common.back')}</Text>
            </TouchableOpacity>
          )}
        </ScrollView>
      ) : autoSignInCompleted ? (
        // R5 bound (brief TB-2026-12-17 § Owner decisions): every automatic sign-in is shown at once,
        // with one tap to bring the card back on this enrollment.
        <ScrollView
          testID="ezkey.e2e.pendingAuth.autoSignedIn"
          contentContainerStyle={styles.pendingScrollContent}>
          <View style={styles.card}>
            <Text style={styles.cardTitle} accessibilityRole="header">
              {t('pendingAuth.autoSignedInTitle')}
            </Text>
            <Text style={styles.autoBody}>
              {t('pendingAuth.autoSignedInBody', {name: autoSignInTarget ?? ''})}
            </Text>
            {turnOffAction}
            <TouchableOpacity
              testID="ezkey.e2e.pendingAuth.autoDone"
              disabled={autoSignInSaving}
              onPress={finishAutoSignIn}
              style={[styles.actionButton, styles.approveButton]}
              accessibilityRole="button">
              <Text style={styles.approveLabel}>{t('pendingAuth.autoDone')}</Text>
            </TouchableOpacity>
          </View>
        </ScrollView>
      ) : isAutoSigningIn ? (
        <View style={styles.loading} testID="ezkey.e2e.pendingAuth.autoSigningIn">
          <ActivityIndicator />
          <Text style={styles.loadingText}>
            {t('pendingAuth.autoSigningIn', {name: autoSignInTarget ?? ''})}
          </Text>
        </View>
      ) : (
        attempt && (
          <ScrollView
            testID="ezkey.e2e.pendingAuth.attemptScroll"
            keyboardShouldPersistTaps="handled"
            showsVerticalScrollIndicator={false}
            contentContainerStyle={styles.pendingScrollContent}>
            <View style={styles.card}>
              <View style={styles.cardHeader}>
                <Text style={styles.cardStatusBadge}>{t('pendingAuth.pendingSuffix')}</Text>
                <Text style={styles.cardTitle}>{primaryTitle}</Text>
              </View>

              {secondaryTitle ? <Text style={styles.cardSubtitle}>{secondaryTitle}</Text> : null}
              {roleLabel ? <Text style={styles.cardSubtitle}>{roleLabel}</Text> : null}

              <View style={styles.challengeSection}>
                <Text
                  testID="ezkey.e2e.pendingAuth.codeEcho"
                  style={styles.challengeHeading}
                  accessibilityLabel={t('pendingAuth.codeEchoLabel', {
                    code: attempt.challengeCode,
                  })}>
                  {t('pendingAuth.codeEcho', {code: attempt.challengeCode})}
                </Text>
              </View>

              <View style={styles.actions}>
                <TouchableOpacity
                  testID="ezkey.e2e.pendingAuth.deny"
                  onPress={async () => {
                    tracePendingAuthRespond('pendingAuth_ui_deny_press', {});
                    await handleRespond(false);
                  }}
                  style={[styles.actionButton, styles.rejectButton]}
                  disabled={isProcessing}
                  accessibilityRole="button"
                  accessibilityState={{disabled: isProcessing}}>
                  <Text style={styles.rejectLabel}>{t('pendingAuth.deny')}</Text>
                </TouchableOpacity>
                <TouchableOpacity
                  testID="ezkey.e2e.pendingAuth.approve"
                  onPress={async () => {
                    tracePendingAuthRespond('pendingAuth_ui_approve_press', {});
                    await handleRespond(true);
                  }}
                  style={[styles.actionButton, styles.approveButton]}
                  disabled={isProcessing}
                  accessibilityRole="button"
                  accessibilityState={{disabled: isProcessing, busy: isProcessing}}>
                  <Text style={styles.approveLabel}>
                    {isProcessing ? t('pendingAuth.sending') : t('pendingAuth.approve')}
                  </Text>
                </TouchableOpacity>
              </View>
              {cancelNotice ? (
                <Text
                  testID="ezkey.e2e.pendingAuth.cancelNotice"
                  accessibilityRole="alert"
                  style={styles.autoHint}>
                  {cancelNotice}
                </Text>
              ) : null}
              {!isProcessing ? (
                <Text
                  testID="ezkey.e2e.pendingAuth.leaveDeclinesHint"
                  style={styles.leaveDeclinesHint}>
                  {t('pendingAuth.leaveDeclinesHint')}
                </Text>
              ) : null}
              {isProcessing ? (
                <View
                  testID="ezkey.e2e.pendingAuth.respondInFlight"
                  collapsable={false}
                  style={styles.respondInFlightMarker}
                  importantForAccessibility="no"
                />
              ) : null}
            </View>
          </ScrollView>
        )
      )}
    </View>
  );
};

const useStyles = createThemedStyles(colors => ({
  container: {
    flex: 1,
    padding: 24,
    gap: 16,
    backgroundColor: colors.background,
  },
  pendingScrollContent: {
    paddingBottom: 24,
    flexGrow: 1,
  },
  enrollmentBox: {
    backgroundColor: colors.surface,
    borderRadius: 12,
    padding: 16,
    borderWidth: 1,
    borderColor: colors.border,
  },
  enrollmentIntegration: {
    fontSize: 16,
    fontWeight: '600',
    color: colors.textPrimary,
  },
  enrollmentTenant: {
    fontSize: 14,
    color: colors.textMuted,
    marginTop: 4,
  },
  loading: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 12,
  },
  autoBody: {
    fontSize: 16,
    color: colors.textPrimary,
    lineHeight: 22,
  },
  autoHint: {
    fontSize: 14,
    color: colors.textMuted,
    lineHeight: 20,
  },
  loadingText: {
    fontSize: 14,
    color: colors.textMuted,
  },
  emptyState: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 12,
  },
  emptyTitle: {
    fontSize: 20,
    fontWeight: '700',
    color: colors.textPrimary,
    textAlign: 'center',
  },
  checkAgainButton: {
    backgroundColor: colors.primary,
    borderRadius: 12,
    paddingVertical: 14,
    paddingHorizontal: 24,
    marginTop: 12,
  },
  checkAgainLabel: {
    fontSize: 16,
    fontWeight: '600',
    color: colors.textOnPrimary,
  },
  card: {
    backgroundColor: colors.surface,
    borderRadius: 16,
    padding: 20,
    gap: 16,
  },
  cardHeader: {
    gap: 8,
  },
  cardStatusBadge: {
    alignSelf: 'flex-start',
    paddingHorizontal: 10,
    paddingVertical: 4,
    borderRadius: 999,
    backgroundColor: colors.successBg,
    color: colors.success,
    fontSize: 12,
    fontWeight: '700',
    textTransform: 'uppercase',
    letterSpacing: 0.6,
  },
  cardTitle: {
    fontSize: 20,
    fontWeight: '600',
    color: colors.textPrimary,
  },
  cardSubtitle: {
    fontSize: 14,
    color: colors.textSecondary,
  },
  challengeSection: {
    gap: 12,
  },
  challengeHeading: {
    fontSize: 18,
    fontWeight: '600',
    color: colors.textPrimary,
    lineHeight: 24,
  },
  errorBanner: {
    backgroundColor: colors.errorBg,
    borderLeftWidth: 4,
    borderLeftColor: colors.error,
    borderRadius: 8,
    paddingVertical: 12,
    paddingHorizontal: 16,
  },
  errorBannerText: {
    fontSize: 14,
    color: colors.error,
  },
  actions: {
    flexDirection: 'row',
    gap: 12,
  },
  leaveDeclinesHint: {
    fontSize: 13,
    color: colors.textMuted,
    textAlign: 'center',
    lineHeight: 18,
  },
  respondInFlightMarker: {
    alignSelf: 'stretch',
    height: 2,
    marginTop: 6,
    opacity: 0.06,
    backgroundColor: colors.textOnPrimary,
  },
  actionButton: {
    flex: 1,
    borderRadius: 12,
    paddingVertical: 14,
    alignItems: 'center',
  },
  rejectButton: {
    borderWidth: 1,
    borderColor: colors.errorLight,
  },
  approveButton: {
    backgroundColor: colors.success,
  },
  approveButtonDisabled: {
    borderWidth: 1,
    borderColor: colors.successBorderMuted,
    backgroundColor: 'transparent',
  },
  rejectLabel: {
    fontSize: 15,
    fontWeight: '600',
    color: colors.errorLight,
  },
  approveLabel: {
    fontSize: 15,
    fontWeight: '600',
    color: colors.textOnSuccess,
  },
  approveLabelDisabled: {
    fontSize: 15,
    fontWeight: '600',
    color: colors.successTextMuted,
  },
  secondaryButton: {
    alignItems: 'center',
    lineHeight: 18,
  },
  secondaryLabel: {
    fontSize: 14,
    color: colors.textMuted,
  },
  errorState: {
    flexGrow: 1,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 12,
  },
  errorTitle: {
    fontSize: 18,
    fontWeight: '600',
    color: colors.textPrimary,
  },
  errorBody: {
    fontSize: 14,
    color: colors.error,
    textAlign: 'center',
  },
  debugBox: {
    alignSelf: 'stretch',
    backgroundColor: colors.surface,
    borderRadius: 8,
    padding: 12,
    marginTop: 8,
    borderWidth: 1,
    borderColor: colors.borderMuted,
  },
  debugTitle: {
    fontSize: 12,
    fontWeight: '600',
    color: colors.textMuted,
    marginBottom: 4,
  },
  debugTimestamp: {
    fontSize: 11,
    color: colors.success,
    fontFamily: 'monospace',
    marginBottom: 8,
  },
  debugLine: {
    fontSize: 11,
    color: colors.textMuted,
    fontFamily: 'monospace',
    marginTop: 2,
  },
}));
