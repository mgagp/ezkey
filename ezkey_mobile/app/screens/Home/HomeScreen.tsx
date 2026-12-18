/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: HomeScreen
 * Description: Landing screen that lists device enrollments and routes users into detail and authentication flows.
 * Security Context: Follows UX guidelines from docs/features/AUTH_SECURITY.md by requiring explicit navigation before
 *                   polling for pending auth attempts, preventing accidental proof token reuse.
 * @since 2025
 */

import React, {useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {ActivityIndicator, Alert, AppState, Pressable, ScrollView, Text, TouchableOpacity, View} from 'react-native';
import {useSafeAreaInsets} from 'react-native-safe-area-context';
import {useNavigation} from '@react-navigation/native';
import {StackNavigationProp} from '@react-navigation/stack';
import {useTranslation} from 'react-i18next';
import {
  useDeleteEnrollment,
  useEnrollments,
  useRefreshInstallationMetadata,
} from '../../hooks/useEnrollments';
import {RootStackParamList} from '../../navigation/types';
import {EnrollmentScannerModal} from '../../components/EnrollmentScannerModal';
import {isScanCandidate} from '../../services/pendingAuth/scanSignIn';
import {useScanSignIn} from '../../hooks/useScanSignIn';
import {useAccessibilityAnnouncement} from '../../hooks/useAccessibilityAnnouncement';
import type {PendingAttempt} from '../../services/pendingAuth/types';
import type {StoredEnrollment} from '../../services/storage/enrollmentStorage';
import {EnrollmentMetadataRecord} from '../../services/storage/enrollmentStorage';
import {useEnrollmentStore} from '../../state/enrollmentStore';
import {
  groupEnrollmentsByInstallation,
  type InstallationGroup,
} from '../../utils/tenantGrouping';
import {resolveServerEnrollmentId} from '../../utils/localEnrollmentIdentity';
import {
  buildHomeCardLabels,
  findAmbiguousEnrollmentIds,
  identityDisplayCopy,
  shouldShowHomeTenantSection,
} from '../../utils/enrollmentDisplay';
import {formatDateTime} from '../../utils/formatDateTime';
import {borderRadius, spacing, typography} from '../../config/theme';
import {createThemedStyles, useTheme} from '../../theme';
import {
  checkFlexiblePlayUpdate,
  getDismissedPlayUpdateVersionCode,
  setDismissedPlayUpdateVersionCode,
  startFlexiblePlayUpdate,
} from '../../services/play/playUpdate';

/**
 * Orders enrollments prioritizing favorites while preserving newest-first semantics.
 *
 * @param items Enrollment array to sort.
 * @return Sorted enrollment array.
 * @since 2025
 */
const sortEnrollments = (items: EnrollmentMetadataRecord[]) =>
  [...items].sort((left, right) => {
    if (left.favorited && !right.favorited) {
      return -1;
    }
    if (!left.favorited && right.favorited) {
      return 1;
    }
    return new Date(right.createdAt).getTime() - new Date(left.createdAt).getTime();
  });

/** Minimum gap before an app resume may retry the installation metadata refresh (#1436). */
const INSTALLATION_REFRESH_RESUME_COOLDOWN_MS = 5 * 60 * 1000;

type HomeNavigation = StackNavigationProp<RootStackParamList, 'Home'>;

/**
 * Lists stored enrollments and routes users to detail or wizard screens.
 *
 * @since 2025
 */
export const HomeScreen: React.FC = () => {
  const {colors} = useTheme();
  const styles = useStyles();
  const {t} = useTranslation();
  const navigation = useNavigation<HomeNavigation>();
  const insets = useSafeAreaInsets();
  const {data, isLoading} = useEnrollments();
  const refreshInstallationMetadata = useRefreshInstallationMetadata();
  const {mutate: refreshInstallations} = refreshInstallationMetadata;
  const deleteEnrollment = useDeleteEnrollment();
  const setSelected = useEnrollmentStore(store => store.setSelected);
  const [expandedInstallations, setExpandedInstallations] = useState<string[]>([]);

  const healthyEnrollments = data?.enrollments;
  const brokenEnrollments = data?.broken;
  const collectionError = data?.collectionError ?? false;

  const brokenIds = useMemo(
    () => new Set((brokenEnrollments ?? []).map(item => item.id)),
    [brokenEnrollments],
  );

  const expandedInstallationIds = useMemo(
    () => new Set(expandedInstallations),
    [expandedInstallations],
  );

  const homeRows = useMemo<EnrollmentMetadataRecord[]>(
    () => [
      ...(healthyEnrollments ?? []),
      ...(brokenEnrollments ?? []).map(item => item.metadata),
    ],
    [healthyEnrollments, brokenEnrollments],
  );

  const installationGroups = useMemo(() => {
    if (homeRows.length === 0) return [];
    return groupEnrollmentsByInstallation(sortEnrollments(homeRows));
  }, [homeRows]);

  // Identical cards (e.g. old local copy kept after an admin delete/revoke + re-enroll) get the
  // local enrollment date so the person can tell them apart.
  const ambiguousIds = useMemo(
    () =>
      findAmbiguousEnrollmentIds(
        homeRows,
        t('enrollmentWizard.integrationFallback'),
        identityDisplayCopy(t),
      ),
    [homeRows, t],
  );

  const showUnusableLocalNotice =
    collectionError || ((healthyEnrollments?.length ?? 0) === 0 && brokenIds.size > 0);

  useEffect(() => {
    if (installationGroups.length === 0) {
      setExpandedInstallations([]);
      return;
    }

    setExpandedInstallations(previous => {
      if (installationGroups.length === 1) {
        return [installationGroups[0].installation.id];
      }

      const kept = previous.filter(id =>
        installationGroups.some(group => group.installation.id === id),
      );

      if (kept.length > 0) {
        return kept;
      }
      /*
       * Default: expand every installation section when the list is modest so Home rows (and Maestro
       * testIDs on enrollments) exist in the accessibility tree. If only the first section were open,
       * enrollments under other installations would be absent from the hierarchy until the user taps
       * "+", which breaks unattended flows and confuses automation.
       */
      return installationGroups.length <= 6
        ? installationGroups.map(group => group.installation.id)
        : [installationGroups[0].installation.id];
    });
  }, [installationGroups]);

  /*
   * Opportunistic installation metadata refresh (#1436): at most once per mount, per change of the
   * enrollment set, or per app resume after a cooldown. A failed signed instance-info fetch (any HTTP
   * status, transport error or bad signature) is never retried immediately; last good branding stays.
   */
  const enrollmentSetKey = useMemo(
    () => (healthyEnrollments ?? []).map(enrollment => enrollment.id).sort().join('|'),
    [healthyEnrollments],
  );
  const attemptedRefreshKeyRef = useRef<string | null>(null);
  const lastRefreshAttemptAtRef = useRef(0);
  const [refreshResumeTick, setRefreshResumeTick] = useState(0);

  useEffect(() => {
    if (!healthyEnrollments || healthyEnrollments.length === 0) {
      return;
    }
    if (attemptedRefreshKeyRef.current === enrollmentSetKey) {
      return;
    }

    attemptedRefreshKeyRef.current = enrollmentSetKey;
    lastRefreshAttemptAtRef.current = Date.now();
    refreshInstallations(healthyEnrollments);
  }, [enrollmentSetKey, healthyEnrollments, refreshInstallations, refreshResumeTick]);

  useEffect(() => {
    const subscription = AppState.addEventListener('change', state => {
      if (
        state === 'active' &&
        Date.now() - lastRefreshAttemptAtRef.current >= INSTALLATION_REFRESH_RESUME_COOLDOWN_MS
      ) {
        attemptedRefreshKeyRef.current = null;
        setRefreshResumeTick(tick => tick + 1);
      }
    });
    return () => subscription.remove();
  }, []);

  useEffect(() => {
    let cancelled = false;

    const promptPlayUpdate = async () => {
      const result = await checkFlexiblePlayUpdate();
      if (cancelled || !result.available) {
        return;
      }
      const dismissed = await getDismissedPlayUpdateVersionCode();
      if (cancelled) {
        return;
      }
      if (
        result.availableVersionCode != null &&
        dismissed === result.availableVersionCode
      ) {
        return;
      }
      Alert.alert(t('home.updateAvailableTitle'), t('home.updateAvailableBody'), [
        {
          text: t('home.updateAvailableLater'),
          style: 'cancel',
          onPress: () => {
            if (result.availableVersionCode != null) {
              void setDismissedPlayUpdateVersionCode(result.availableVersionCode);
            }
          },
        },
        {
          text: t('home.updateAvailableAction'),
          onPress: () => {
            void startFlexiblePlayUpdate();
          },
        },
      ]);
    };

    void promptPlayUpdate();
    return () => {
      cancelled = true;
    };
  }, [t]);

  const navigateToWizard = () => navigation.navigate('EnrollmentWizard');

  const handleSelect = useCallback(
    (enrollment: EnrollmentMetadataRecord) => {
      setSelected(enrollment.id);
      navigation.navigate('EnrollmentDetail', {enrollmentId: enrollment.id});
    },
    [navigation, setSelected],
  );

  const handleRemoveBroken = useCallback(
    (enrollment: EnrollmentMetadataRecord) => {
      const card = buildHomeCardLabels(
        enrollment,
        t('enrollmentWizard.integrationFallback'),
        identityDisplayCopy(t),
      );
      Alert.alert(
        t('home.brokenRemoveConfirmTitle'),
        t('home.brokenRemoveConfirmMessage', {
          name: card.subtitle ?? card.title,
        }),
        [
          {text: t('home.brokenRemoveCancel'), style: 'cancel'},
          {
            text: t('home.brokenRowRemove'),
            style: 'destructive',
            onPress: () => deleteEnrollment.mutate(enrollment.id),
          },
        ],
      );
    },
    [deleteEnrollment, t],
  );

  const toggleInstallation = useCallback((installationId: string) => {
    setExpandedInstallations(previous =>
      previous.includes(installationId)
        ? previous.filter(id => id !== installationId)
        : [...previous, installationId],
    );
  }, []);

  // Scan to sign in (#1892): the scan selects the exact attempt; Detail sits under the pending screen
  // so the person lands on the enrollment and its latest response afterwards.
  const handleScannedAttempt = useCallback(
    (enrollment: StoredEnrollment, attempt: PendingAttempt) => {
      setSelected(enrollment.id);
      navigation.push('EnrollmentDetail', {enrollmentId: enrollment.id});
      navigation.push('PendingAuth', {enrollmentId: enrollment.id, initialAttempt: attempt});
    },
    [navigation, setSelected],
  );
  const scanSignIn = useScanSignIn(handleScannedAttempt, healthyEnrollments ?? [], navigation);
  useAccessibilityAnnouncement(scanSignIn.feedback);
  const showScanToSignIn = healthyEnrollments?.some(isScanCandidate);

  const fabBottom = insets.bottom + spacing.lg;

  return (
    <View style={styles.container} testID="ezkey.e2e.home.root" collapsable={false}>
      {isLoading ? (
        <View style={styles.loadingContainer} accessibilityLabel={t('home.loadingEnrollments')}>
          <ActivityIndicator color={colors.primaryLight} accessibilityLabel={t('home.loading')} />
        </View>
      ) : (
        <ScrollView
          contentContainerStyle={[styles.listContent, {paddingBottom: fabBottom + 56 + spacing.md}]}
          accessibilityLabel={t('home.groupedByInstallation')}>
          {showUnusableLocalNotice ? <UnusableLocalDataNotice /> : null}
          {showScanToSignIn ? (
            <View style={styles.scanBlock}>
              <View style={styles.scanRow}>
                <Pressable
                  testID="ezkey.e2e.home.scanToSignIn"
                  style={({pressed}) => [
                    styles.scanButton,
                    pressed ? styles.scanButtonPressed : undefined,
                    scanSignIn.isWorking ? styles.scanButtonBusy : undefined,
                  ]}
                  onPress={scanSignIn.openScanner}
                  disabled={scanSignIn.isWorking}
                  accessibilityRole="button"
                  accessibilityLabel={
                    scanSignIn.isWorking ? t('scanSignIn.working') : `${t('home.scanToSignIn')}. ${scanSignIn.mode}`
                  }
                  accessibilityState={{disabled: scanSignIn.isWorking, busy: scanSignIn.isWorking}}
                  accessibilityHint={t('home.scanToSignInHint')}>
                  {scanSignIn.isWorking ? (
                    <ActivityIndicator color={colors.textOnPrimary} />
                  ) : (
                    <KeyGlyph color={colors.textOnPrimary} />
                  )}
                  <Text style={styles.scanButtonLabel}>
                    {scanSignIn.isWorking ? t('scanSignIn.working') : t('home.scanToSignIn')}
                  </Text>
                </Pressable>
                <Pressable
                  testID="ezkey.e2e.home.scanToSignInInfo"
                  style={({pressed}) => [styles.scanInfoButton, pressed ? styles.scanInfoButtonPressed : undefined]}
                  onPress={() =>
                    Alert.alert(t('scanSignIn.infoTitle'), t('scanSignIn.infoBody'), [
                      {text: t('scanSignIn.infoClose')},
                    ])
                  }
                  accessibilityRole="button"
                  accessibilityLabel={t('home.scanToSignInInfo')}
                  accessibilityHint={t('home.scanToSignInInfoHint')}>
                  <Text style={styles.scanInfoGlyph} importantForAccessibility="no" accessibilityElementsHidden>
                    i
                  </Text>
                </Pressable>
              </View>
              <Text testID="ezkey.e2e.home.scanMode" style={styles.scanModeCue}>
                {scanSignIn.mode}
              </Text>
            </View>
          ) : null}
          {scanSignIn.feedback ? (
            <TouchableOpacity
              testID="ezkey.e2e.home.scanFeedback"
              style={styles.scanFeedback}
              onPress={scanSignIn.clearFeedback}
              accessibilityRole="text">
              <Text style={styles.scanFeedbackText}>{scanSignIn.feedback}</Text>
            </TouchableOpacity>
          ) : null}
          {installationGroups.length === 0 ? (
            collectionError ? null : <EmptyState />
          ) : (
            installationGroups.map(group => (
              <InstallationSection
                key={group.installation.id}
                group={group}
                expanded={expandedInstallationIds.has(group.installation.id)}
                onToggle={toggleInstallation}
                onSelectEnrollment={handleSelect}
                brokenIds={brokenIds}
                ambiguousIds={ambiguousIds}
                onRemoveBroken={handleRemoveBroken}
              />
            ))
          )}
        </ScrollView>
      )}
      <TouchableOpacity
        testID="ezkey.e2e.home.fabAddEnrollment"
        style={[styles.fab, {bottom: fabBottom}]}
        onPress={navigateToWizard}
        activeOpacity={0.85}
        accessibilityRole="button"
        accessibilityLabel={t('home.addEnrollment')}
        accessibilityHint={t('home.addEnrollmentHint')}>
        <Text style={styles.fabLabel}>+</Text>
      </TouchableOpacity>
      <EnrollmentScannerModal
        key={scanSignIn.sessionId}
        visible={scanSignIn.scannerVisible}
        onDismiss={scanSignIn.closeScanner}
        onScanned={scanSignIn.handleScanned}
        onAmbiguous={scanSignIn.handleAmbiguous}
        title={scanSignIn.mode}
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
    </View>
  );
};

/**
 * Fallback component rendered when no enrollments exist locally. Acts as the first-launch onboarding
 * surface, explaining the app's purpose and the QR-scan entry point.
 *
 * @since 2025
 */
const EmptyState: React.FC = () => {
  const styles = useStyles();
  const {t} = useTranslation();

  return (
    <View
      style={styles.emptyState}
      accessibilityRole="text"
      accessibilityLabel={t('home.emptyAccessibilityLabel')}>
      <Text style={styles.emptyTitle}>{t('home.emptyTitle')}</Text>
      <Text style={styles.emptySubtitle}>{t('home.emptySubtitle')}</Text>
      <View style={styles.emptyHintCard}>
        <Text style={styles.emptyHintBadge}>QR</Text>
        <Text style={styles.emptyHintText}>{t('home.emptyHint')}</Text>
      </View>
    </View>
  );
};

/**
 * Honest local-state notice rendered when saved enrollment data is unusable (all rows broken or
 * the collection is unreadable). Deliberately distinct from the first-use welcome empty state so
 * storage/crypto failure never presents as "no enrollments" (MOB-015 locked UI contract).
 *
 * @since 2026
 */
const UnusableLocalDataNotice: React.FC = () => {
  const styles = useStyles();
  const {t} = useTranslation();

  return (
    <View
      style={styles.unusableNotice}
      testID="ezkey.e2e.home.unusableLocalData"
      accessibilityRole="text"
      accessibilityLabel={t('home.unusableLocalTitle')}>
      <Text style={styles.unusableNoticeTitle}>{t('home.unusableLocalTitle')}</Text>
      <Text style={styles.unusableNoticeBody}>{t('home.unusableLocalSubtitle')}</Text>
    </View>
  );
};

type TenantSectionHeaderProps = {
  tenantName: string;
  tenantDescription?: string;
};

/**
 * Renders a tenant section header with name and optional description.
 *
 * @param tenantName Display name of the tenant.
 * @param tenantDescription Optional description of the tenant.
 * @since 2025
 */
const TenantSectionHeader: React.FC<TenantSectionHeaderProps> = ({
  tenantName,
  tenantDescription,
}) => {
  const styles = useStyles();
  const {t} = useTranslation();

  return (
    <View
      style={styles.tenantHeader}
      accessibilityLabel={t('home.tenantSection', {tenantName})}>
      <Text style={styles.tenantEyebrow}>{t('home.tenantSectionEyebrow')}</Text>
      <Text style={styles.tenantName}>{tenantName}</Text>
      {tenantDescription ? (
        <Text style={styles.tenantDescription}>{tenantDescription}</Text>
      ) : null}
      <View style={styles.tenantDivider} />
    </View>
  );
};

type InstallationSectionProps = {
  group: InstallationGroup;
  expanded: boolean;
  onToggle: (installationId: string) => void;
  onSelectEnrollment: (enrollment: EnrollmentMetadataRecord) => void;
  brokenIds: Set<string>;
  ambiguousIds: Set<string>;
  onRemoveBroken: (enrollment: EnrollmentMetadataRecord) => void;
};

const InstallationSection: React.FC<InstallationSectionProps> = ({
  group,
  expanded,
  onToggle,
  onSelectEnrollment,
  brokenIds,
  ambiguousIds,
  onRemoveBroken,
}) => {
  const styles = useStyles();
  const {t} = useTranslation();

  return (
    <View style={styles.installationShell}>
      <TouchableOpacity
        testID={`ezkey.e2e.home.installation.${group.installation.id}`}
        style={styles.installationHeader}
        onPress={() => onToggle(group.installation.id)}
        accessibilityRole="button"
        accessibilityState={{expanded}}
        accessibilityLabel={t('home.installationLabel', {name: group.installation.name})}
        accessibilityHint={
          expanded ? t('home.collapseInstallation') : t('home.expandInstallation')
        }>
        <View style={styles.installationHeaderContent}>
          <Text style={styles.installationName}>{group.installation.name}</Text>
          {group.installation.description ? (
            <Text style={styles.installationDescription}>{group.installation.description}</Text>
          ) : null}
          {group.showHostHint && group.installation.host ? (
            <Text style={styles.installationHost}>{group.installation.host}</Text>
          ) : null}
        </View>
        <Text
          style={styles.installationToggle}
          importantForAccessibility="no"
          accessibilityElementsHidden>
          {expanded ? '−' : '+'}
        </Text>
      </TouchableOpacity>
      {expanded ? (
        <View style={styles.installationBody}>
          {group.adminEnrollments.map(enrollment => (
            <EnrollmentListItem
              key={enrollment.id}
              enrollment={enrollment}
              onPress={onSelectEnrollment}
              broken={brokenIds.has(enrollment.id)}
              showAddedAt={ambiguousIds.has(enrollment.id)}
              onRemove={onRemoveBroken}
            />
          ))}
          {group.ungroupedEnrollments.map(enrollment => (
            <EnrollmentListItem
              key={enrollment.id}
              enrollment={enrollment}
              onPress={onSelectEnrollment}
              broken={brokenIds.has(enrollment.id)}
              showAddedAt={ambiguousIds.has(enrollment.id)}
              onRemove={onRemoveBroken}
            />
          ))}
          {group.tenantGroups.map(tenantGroup => (
            <View key={`${group.installation.id}:${tenantGroup.tenantId ?? tenantGroup.tenantName}`}>
              {shouldShowHomeTenantSection(
                tenantGroup.tenantName,
                group.installation.name,
                tenantGroup.enrollments,
              ) ? (
                <TenantSectionHeader
                  tenantName={tenantGroup.tenantName}
                  tenantDescription={tenantGroup.tenantDescription}
                />
              ) : null}
              {tenantGroup.enrollments.map(enrollment => (
                <EnrollmentListItem
                  key={enrollment.id}
                  enrollment={enrollment}
                  onPress={onSelectEnrollment}
                  broken={brokenIds.has(enrollment.id)}
                  showAddedAt={ambiguousIds.has(enrollment.id)}
                  onRemove={onRemoveBroken}
                />
              ))}
            </View>
          ))}
        </View>
      ) : null}
    </View>
  );
};

type EnrollmentListItemProps = {
  enrollment: EnrollmentMetadataRecord;
  onPress: (enrollment: EnrollmentMetadataRecord) => void;
  broken: boolean;
  /** Show the local enrollment date: another card has the same labels. */
  showAddedAt: boolean;
  onRemove: (enrollment: EnrollmentMetadataRecord) => void;
};

/**
 * Renders enrollment metadata within the home list.
 *
 * Enrollments whose local secrets are unusable stay visible with an honest "unusable" treatment
 * and a remove action instead of silently disappearing (MOB-015 locked UI contract).
 *
 * @param enrollment Enrollment to display.
 * @param onPress Callback invoked when the item is selected.
 * @param broken True when the enrollment's local secrets are unusable.
 * @param showAddedAt True when another card has the same labels; shows the local enrollment date.
 * @param onRemove Callback invoked when the user removes a broken enrollment.
 * @since 2025
 */
const EnrollmentListItem: React.FC<EnrollmentListItemProps> = ({
  enrollment,
  onPress,
  broken,
  showAddedAt,
  onRemove,
}) => {
  const styles = useStyles();
  const {t, i18n} = useTranslation();
  const card = buildHomeCardLabels(
    enrollment,
    t('enrollmentWizard.integrationFallback'),
    identityDisplayCopy(t),
  );
  const addedAt = showAddedAt ? formatDateTime(enrollment.createdAt, i18n.language) : undefined;
  const addedAtLabel = addedAt ? t('home.addedAt', {value: addedAt}) : undefined;
  const baseName = card.subtitle
    ? `${card.title}, ${card.subtitle}${card.roleLabel ? `, ${card.roleLabel}` : ''}`
    : card.title;
  const accessibilityName = addedAtLabel ? `${baseName}, ${addedAtLabel}` : baseName;

  return (
    <TouchableOpacity
      testID={`ezkey.e2e.home.enrollment.${resolveServerEnrollmentId(enrollment)}`}
      style={[styles.card, broken && styles.cardBroken]}
      onPress={() => onPress(enrollment)}
      accessibilityRole="button"
      accessibilityLabel={
        broken ? t('home.brokenRowAccessibility', {name: accessibilityName}) : accessibilityName
      }
      accessibilityHint={t('home.openEnrollmentDetails')}>
      <View style={styles.cardHeader}>
        <Text style={styles.cardTitle}>{card.title}</Text>
        {broken ? <Text style={styles.brokenBadge}>{t('home.brokenBadge')}</Text> : null}
      </View>
      {card.subtitle ? <Text style={styles.cardSubtitle}>{card.subtitle}</Text> : null}
      {card.roleLabel ? <Text style={styles.cardSubtitle}>{card.roleLabel}</Text> : null}
      {addedAtLabel ? (
        <Text style={styles.cardAddedAt} testID={`ezkey.e2e.home.enrollment.${resolveServerEnrollmentId(enrollment)}.addedAt`}>
          {addedAtLabel}
        </Text>
      ) : null}
      {broken ? (
        <>
          <Text style={styles.brokenSubtitle}>{t('home.brokenRowSubtitle')}</Text>
          <TouchableOpacity
            testID={`ezkey.e2e.home.enrollment.${resolveServerEnrollmentId(enrollment)}.remove`}
            style={styles.brokenRemoveButton}
            onPress={() => onRemove(enrollment)}
            accessibilityRole="button"
            accessibilityLabel={t('home.brokenRowRemoveAccessibility', {
              name: accessibilityName,
            })}>
            <Text style={styles.brokenRemoveLabel}>{t('home.brokenRowRemove')}</Text>
          </TouchableOpacity>
        </>
      ) : enrollment.integrationDescription && !enrollment.isSystemIntegration ? (
        <Text numberOfLines={2} style={styles.cardDescription}>
          {enrollment.integrationDescription}
        </Text>
      ) : null}
    </TouchableOpacity>
  );
};

/** Small key drawn with views (no icon font): a ring and a toothed shaft, suggesting sign-in, not adding. */
const KeyGlyph: React.FC<{color: string}> = ({color}) => {
  const styles = useStyles();
  return (
    <View
      style={styles.keyGlyph}
      accessible={false}
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants">
      <View style={[styles.keyBow, {borderColor: color}]} />
      <View style={[styles.keyShaft, {backgroundColor: color}]}>
        <View style={[styles.keyTooth, styles.keyToothNear, {backgroundColor: color}]} />
        <View style={[styles.keyTooth, styles.keyToothFar, {backgroundColor: color}]} />
      </View>
    </View>
  );
};

const useStyles = createThemedStyles(colors => ({
  container: {
    flex: 1,
    paddingHorizontal: spacing.lg,
    paddingTop: spacing.sm,
    backgroundColor: colors.background,
  },
  loadingContainer: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  listContent: {
    gap: spacing.xl,
    paddingBottom: spacing.xxl,
  },
  installationShell: {
    borderWidth: 1,
    borderColor: colors.borderFocusStrong,
    borderRadius: borderRadius.lg,
    overflow: 'hidden',
    backgroundColor: colors.installationShellBg,
  },
  installationHeader: {
    backgroundColor: colors.surface,
    padding: spacing.lg,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  installationHeaderContent: {
    flex: 1,
    paddingRight: spacing.md,
  },
  installationName: {
    fontSize: typography.fontSize.lg,
    fontWeight: typography.fontWeight.bold,
    color: colors.textPrimary,
  },
  installationDescription: {
    marginTop: 4,
    fontSize: typography.fontSize.sm,
    color: colors.textSecondary,
    lineHeight: 18,
  },
  installationHost: {
    marginTop: 6,
    fontSize: typography.fontSize.sm,
    color: colors.textMuted,
  },
  installationToggle: {
    fontSize: typography.fontSize.xl,
    fontWeight: typography.fontWeight.bold,
    color: colors.primaryLight,
  },
  installationBody: {
    gap: spacing.md,
    paddingHorizontal: spacing.md,
    paddingBottom: spacing.md,
  },
  tenantHeader: {
    marginTop: spacing.sm,
    paddingHorizontal: spacing.xs,
  },
  tenantEyebrow: {
    fontSize: typography.fontSize.xs,
    fontWeight: typography.fontWeight.bold,
    letterSpacing: 1.2,
    textTransform: 'uppercase',
    color: colors.textMuted,
    marginBottom: 2,
  },
  tenantName: {
    fontSize: typography.fontSize.md,
    fontWeight: typography.fontWeight.bold,
    color: colors.textPrimary,
  },
  tenantDescription: {
    marginTop: 2,
    fontSize: typography.fontSize.sm,
    color: colors.textMuted,
    lineHeight: 18,
  },
  tenantDivider: {
    height: 1,
    marginTop: spacing.sm + 2,
    backgroundColor: colors.divider,
  },
  card: {
    backgroundColor: colors.surfaceElevated,
    borderRadius: borderRadius.lg,
    padding: spacing.lg,
  },
  cardHeader: {
    marginBottom: 6,
    gap: spacing.sm,
  },
  cardTitle: {
    fontSize: typography.fontSize.xl,
    fontWeight: typography.fontWeight.semibold,
    color: colors.textPrimary,
  },
  cardSubtitle: {
    fontSize: typography.fontSize.base,
    color: colors.textSecondary,
    marginBottom: 4,
  },
  cardDescription: {
    fontSize: typography.fontSize.sm,
    color: colors.textMuted,
    lineHeight: 18,
  },
  cardAddedAt: {
    fontSize: typography.fontSize.sm,
    color: colors.textMuted,
    marginBottom: 4,
  },
  unusableNotice: {
    backgroundColor: colors.cautionBg,
    borderWidth: 1,
    borderColor: colors.cautionBorder,
    borderRadius: borderRadius.lg,
    padding: spacing.lg,
    gap: spacing.xs,
  },
  unusableNoticeTitle: {
    fontSize: typography.fontSize.lg,
    fontWeight: typography.fontWeight.semibold,
    color: colors.warning,
  },
  unusableNoticeBody: {
    fontSize: typography.fontSize.base,
    color: colors.textSecondary,
    lineHeight: 20,
  },
  cardBroken: {
    borderWidth: 1,
    borderColor: colors.cautionBorderStrong,
  },
  brokenBadge: {
    alignSelf: 'flex-start',
    flexShrink: 0,
    fontSize: typography.fontSize.xs,
    fontWeight: typography.fontWeight.semibold,
    color: colors.warning,
    backgroundColor: colors.cautionBgStrong,
    borderWidth: 1,
    borderColor: colors.cautionBorder,
    borderRadius: borderRadius.xl,
    paddingHorizontal: spacing.sm,
    paddingVertical: 3,
  },
  brokenSubtitle: {
    fontSize: typography.fontSize.sm,
    color: colors.textSecondary,
    lineHeight: 18,
    marginTop: 2,
  },
  brokenRemoveButton: {
    marginTop: spacing.md,
    alignSelf: 'flex-start',
    paddingVertical: 8,
    paddingHorizontal: spacing.lg,
    borderRadius: borderRadius.sm,
    backgroundColor: colors.danger,
  },
  brokenRemoveLabel: {
    fontSize: typography.fontSize.base,
    fontWeight: typography.fontWeight.semibold,
    color: colors.textOnDanger,
  },
  emptyState: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    paddingVertical: 48,
    paddingHorizontal: spacing.lg,
  },
  emptyTitle: {
    color: colors.textPrimary,
    fontSize: typography.fontSize.title,
    fontWeight: typography.fontWeight.semibold,
    textAlign: 'center',
  },
  emptySubtitle: {
    color: colors.textSecondary,
    fontSize: typography.fontSize.lg,
    textAlign: 'center',
    marginTop: spacing.sm,
    lineHeight: 22,
  },
  emptyHintCard: {
    marginTop: spacing.xl,
    backgroundColor: colors.surface,
    borderRadius: borderRadius.lg,
    borderWidth: 1,
    borderColor: colors.border,
    padding: spacing.lg,
    flexDirection: 'row',
    alignItems: 'center',
    gap: spacing.md,
    alignSelf: 'stretch',
  },
  emptyHintBadge: {
    width: 44,
    height: 44,
    borderRadius: borderRadius.md,
    backgroundColor: colors.surfaceElevated,
    color: colors.primaryLight,
    fontSize: typography.fontSize.base,
    fontWeight: typography.fontWeight.bold,
    textAlign: 'center',
    textAlignVertical: 'center',
    lineHeight: 44,
    overflow: 'hidden',
  },
  emptyHintText: {
    flex: 1,
    color: colors.textSecondary,
    fontSize: typography.fontSize.base,
    lineHeight: 20,
  },
  scanBlock: {
    marginBottom: spacing.md,
  },
  scanRow: {
    flexDirection: 'row',
    alignItems: 'stretch',
    gap: spacing.sm,
  },
  scanButton: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: spacing.sm,
    minHeight: 56,
    backgroundColor: colors.primary,
    borderRadius: 14,
    paddingVertical: 12,
    paddingHorizontal: spacing.lg,
    elevation: 2,
    shadowColor: colors.shadow,
    shadowOpacity: 0.25,
    shadowRadius: 4,
    shadowOffset: {width: 0, height: 2},
  },
  scanButtonPressed: {
    backgroundColor: colors.primaryLight,
    elevation: 0,
  },
  scanButtonBusy: {
    opacity: 0.7,
  },
  scanButtonLabel: {
    flexShrink: 1,
    textAlign: 'center',
    fontSize: 17,
    fontWeight: '700',
    color: colors.textOnPrimary,
  },
  scanInfoButton: {
    width: 56,
    minHeight: 56,
    alignItems: 'center',
    justifyContent: 'center',
    borderRadius: 14,
    borderWidth: 2,
    borderColor: colors.primary,
    backgroundColor: colors.primaryTint,
  },
  scanInfoButtonPressed: {
    backgroundColor: colors.borderControl,
  },
  scanInfoGlyph: {
    fontSize: 22,
    fontWeight: '700',
    fontStyle: 'italic',
    color: colors.primaryLight,
  },
  scanModeCue: {
    marginTop: spacing.sm,
    fontSize: 14,
    lineHeight: 20,
    color: colors.textSecondary,
  },
  keyGlyph: {
    flexDirection: 'row',
    alignItems: 'center',
  },
  keyToothNear: {
    right: 1,
  },
  keyToothFar: {
    right: 6,
  },
  keyBow: {
    width: 14,
    height: 14,
    borderRadius: 7,
    borderWidth: 3,
  },
  keyShaft: {
    width: 14,
    height: 3,
  },
  keyTooth: {
    position: 'absolute',
    bottom: -4,
    width: 3,
    height: 5,
  },
  scanFeedback: {
    backgroundColor: colors.surface,
    borderRadius: 12,
    borderWidth: 1,
    borderColor: colors.border,
    padding: spacing.md,
    marginBottom: spacing.md,
  },
  scanFeedbackText: {
    fontSize: 14,
    color: colors.textPrimary,
    lineHeight: 20,
  },
  fab: {
    position: 'absolute',
    right: spacing.lg,
    width: 56,
    height: 56,
    borderRadius: borderRadius.xl + 12,
    backgroundColor: colors.primary,
    alignItems: 'center',
    justifyContent: 'center',
    elevation: 4,
    shadowColor: colors.shadow,
    shadowOffset: {width: 0, height: 2},
    shadowOpacity: 0.25,
    shadowRadius: 4,
  },
  fabLabel: {
    fontSize: 28,
    fontWeight: '300',
    color: colors.textOnPrimary,
    lineHeight: 32,
  },
}));
