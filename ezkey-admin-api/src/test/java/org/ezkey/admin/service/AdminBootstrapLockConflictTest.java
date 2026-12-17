/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminBootstrapLockConflictTest
 * Description: Admin MFA bootstrap as the victim of a lock conflict with partition ATTACH (#1766).
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.ezkey.admin.config.AdminMfaProperties;
import org.ezkey.admin.config.BootstrapCredentialsOutputMode;
import org.ezkey.admin.config.InitialGlobalAdminProperties;
import org.ezkey.config.OrganizationProperties;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminType;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.integration.domain.repository.TenantRepository;
import org.ezkey.signature.Ed25519KeyPair;
import org.ezkey.signature.SignatureService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DeadlockLoserDataAccessException;

/**
 * When the bootstrap transaction loses a lock conflict with partition DDL ({@code 40P01} or {@code
 * 55P03}), the decision is: roll back, retry the whole transaction a bounded number of times, then
 * fail startup visibly. Nothing leaves the process (credentials file, log) before the last
 * lock-taking write has succeeded (#1766).
 *
 * @since 2026
 */
@ExtendWith(MockitoExtension.class)
class AdminBootstrapLockConflictTest {

  private static final String USERNAME = "admin.docker";
  private static final String PROOF_TOKEN = "bootstrapProofTokenPart.saltPartValueXX";
  private static final String RECOVERY_CODE = "ABCD-EFGH-IJKL-MNOP-QRST-UVWX";

  @Mock private IntegrationRepository integrationRepository;
  @Mock private EnrollmentRepository enrollmentRepository;
  @Mock private EzkeyAdminRepository adminRepository;
  @Mock private TenantRepository tenantRepository;
  @Mock private SignatureService signatureService;
  @Mock private AdminRecoveryService recoveryService;
  @Mock private QrCodeAsciiRenderer qrCodeAsciiRenderer;
  @Mock private QrCodePayloadService qrCodePayloadService;
  @Mock private LockingTaskExecutor lockingTaskExecutor;
  @Mock private BootstrapCredentialsFileExporter exporter;

  private final List<String> events = new ArrayList<>();
  private final List<Long> pauses = new ArrayList<>();
  private AdminBootstrapService service;
  private ListAppender<ILoggingEvent> logAppender;
  private Logger bootstrapLogger;

  @BeforeEach
  void setUp() {
    AdminMfaProperties mfa = new AdminMfaProperties();
    mfa.getBootstrap().setEnabled(true);
    mfa.getBootstrap().setAutoEnrollment(true);
    mfa.getBootstrap().setCredentialsOutputMode(BootstrapCredentialsOutputMode.FULL);
    mfa.getBootstrap().setEnrollmentExpirationHours(24);
    InitialGlobalAdminProperties initial = new InitialGlobalAdminProperties();
    initial.setUsername(USERNAME);
    initial.setEmail("admin@example.test");
    initial.setFirstName("Admin");
    initial.setLastName("Docker");
    OrganizationProperties organization = new OrganizationProperties();
    organization.setName("Ezkey System");
    organization.setDescription("test");

    service =
        new AdminBootstrapService(
            integrationRepository,
            enrollmentRepository,
            adminRepository,
            tenantRepository,
            signatureService,
            mfa,
            organization,
            initial,
            recoveryService,
            qrCodeAsciiRenderer,
            qrCodePayloadService,
            lockingTaskExecutor,
            exporter);
    service.setSleeper(millis -> {
      pauses.add(millis);
      events.add("pause");
    });

    // A real executor propagates the task's exception after rolling the transaction back.
    lenient()
        .when(
            lockingTaskExecutor.executeWithLock(
                anyString(), any(Duration.class), any(Runnable.class)))
        .thenAnswer(invocation -> {
          events.add("tx-begin");
          try {
            invocation.getArgument(2, Runnable.class).run();
            events.add("tx-commit");
          } catch (RuntimeException ex) {
            events.add("tx-rollback");
            throw ex;
          }
          return true;
        });

    bootstrapLogger = (Logger) LoggerFactory.getLogger(AdminBootstrapService.class);
    logAppender = new ListAppender<>();
    logAppender.start();
    bootstrapLogger.addAppender(logAppender);
  }

  @AfterEach
  void tearDown() {
    bootstrapLogger.detachAppender(logAppender);
  }

  @Test
  @DisplayName("deadlock victim on the admin write: rolled back, paused, retried, then committed")
  void deadlockVictimIsRetriedAndCredentialsAppearOnlyAfterTheCommittedAttempt() {
    stubFirstEnrollmentPath();
    int[] flushes = {0};
    when(adminRepository.saveAndFlush(any(EzkeyAdmin.class)))
        .thenAnswer(invocation -> {
          flushes[0]++;
          events.add("flush-" + flushes[0]);
          if (flushes[0] == 1) {
            throw new DeadlockLoserDataAccessException("deadlock", new SQLException("x", "40P01"));
          }
          return invocation.getArgument(0);
        });
    doAnswer(
            invocation -> {
              events.add("export");
              return null;
            })
        .when(exporter)
        .exportIfEnabled(any(Enrollment.class), anyString(), anyString(), any());

    service.bootstrapAdminMfa();

    assertThat(events)
        .containsExactly(
            "tx-begin",
            "flush-1",
            "tx-rollback",
            "pause",
            "tx-begin",
            "flush-2",
            "export",
            "tx-commit");
    assertThat(pauses).singleElement().satisfies(p -> assertThat(p).isBetween(200L, 399L));
    assertThat(joinedLog()).contains("rolled back, retry 1 of 2");
  }

  @Test
  @DisplayName("lock timeout (55P03) on the enrollment write is retried like a deadlock")
  void lockTimeoutIsRetried() {
    stubFirstEnrollmentPath();
    int[] saves = {0};
    when(enrollmentRepository.save(any(Enrollment.class)))
        .thenAnswer(invocation -> {
          if (++saves[0] == 1) {
            throw new CannotAcquireLockException("lock", new SQLException("x", "55P03"));
          }
          Enrollment e = invocation.getArgument(0);
          e.setEnrollmentId(99);
          return e;
        });
    when(adminRepository.saveAndFlush(any(EzkeyAdmin.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    service.bootstrapAdminMfa();

    assertThat(pauses).hasSize(1);
    verify(exporter).exportIfEnabled(any(Enrollment.class), anyString(), anyString(), any());
  }

  @Test
  @DisplayName("every attempt loses: startup fails visibly, nothing exported, no secret in the log")
  void exhaustedRetriesFailStartupWithoutEmittingAnyCredential() {
    stubFirstEnrollmentPath();
    when(adminRepository.saveAndFlush(any(EzkeyAdmin.class)))
        .thenThrow(
            new DeadlockLoserDataAccessException("deadlock", new SQLException("x", "40P01")));

    assertThatThrownBy(() -> service.bootstrapAdminMfa())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("lock conflict after 3 attempts")
        .hasMessageContaining("nothing committed")
        .satisfies(ex -> assertThat(ex.getCause()).isNull());

    assertThat(events.stream().filter("tx-begin"::equals)).hasSize(3);
    assertThat(events).doesNotContain("tx-commit");
    assertThat(pauses).hasSize(2);
    assertThat(pauses.get(0)).isBetween(200L, 399L);
    assertThat(pauses.get(1)).isBetween(400L, 599L);
    verify(exporter, never())
        .exportIfEnabled(any(Enrollment.class), anyString(), anyString(), any());
    assertThat(joinedLog()).doesNotContain(PROOF_TOKEN).doesNotContain(RECOVERY_CODE);
    assertThat(joinedLog()).contains("nothing was committed");
  }

  @Test
  @DisplayName("a conflict raised by the commit itself, outside the task, is retried too")
  void conflictAtCommitIsRetried() {
    int[] calls = {0};
    when(lockingTaskExecutor.executeWithLock(anyString(), any(Duration.class), any(Runnable.class)))
        .thenAnswer(invocation -> {
          events.add("tx-begin");
          if (++calls[0] == 1) {
            throw new DeadlockLoserDataAccessException("at commit", new SQLException("x", "40P01"));
          }
          return true;
        });

    service.bootstrapAdminMfa();

    assertThat(events).containsExactly("tx-begin", "pause", "tx-begin");
  }

  @Test
  @DisplayName("a failure that is not a lock conflict is not retried")
  void otherFailuresAreNotRetried() {
    stubFirstEnrollmentPath();
    when(adminRepository.saveAndFlush(any(EzkeyAdmin.class)))
        .thenThrow(new DataIntegrityViolationException("duplicate"));

    assertThatThrownBy(() -> service.bootstrapAdminMfa())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Admin MFA bootstrap failed (DataIntegrityViolationException)");

    assertThat(events.stream().filter("tx-begin"::equals)).hasSize(1);
    assertThat(pauses).isEmpty();
  }

  @Test
  @DisplayName("lockConflictState reads the SQLSTATE from the cause chain")
  void lockConflictStateReadsTheCauseChain() {
    assertThat(
            AdminBootstrapService.lockConflictState(
                new RuntimeException(
                    "outer", new RuntimeException("mid", new SQLException("x", "40P01")))))
        .isEqualTo("40P01");
    assertThat(
            AdminBootstrapService.lockConflictState(
                new RuntimeException("outer", new SQLException("x", "55P03"))))
        .isEqualTo("55P03");
    assertThat(AdminBootstrapService.lockConflictState(new SQLException("x", "23505"))).isNull();
    assertThat(AdminBootstrapService.lockConflictState(new IllegalStateException("x"))).isNull();
    assertThat(AdminBootstrapService.lockConflictState(new CannotAcquireLockException("no state")))
        .isNotNull();
  }

  private String joinedLog() {
    return logAppender.list.stream()
        .map(ILoggingEvent::getFormattedMessage)
        .reduce("", (a, b) -> a + "\n" + b);
  }

  private void stubFirstEnrollmentPath() {
    Tenant systemTenant = new Tenant();
    systemTenant.setTenantName("Ezkey System");
    systemTenant.setTenantDescription("test");
    when(tenantRepository.findByIsSystemTenantTrue()).thenReturn(Optional.of(systemTenant));

    Integration systemIntegration = new Integration();
    systemIntegration.setId(1);
    systemIntegration.setName("Ezkey System Admin");
    when(integrationRepository.findByIsSystemIntegrationTrue())
        .thenReturn(Optional.of(systemIntegration));

    // A rolled-back attempt leaves no enrollment link: every attempt loads a fresh admin row.
    when(adminRepository.findByUsername(USERNAME))
        .thenAnswer(invocation -> {
          EzkeyAdmin admin = new EzkeyAdmin(USERNAME, AdminType.GLOBAL_ADMIN);
          admin.setEmail("admin@example.test");
          admin.setFirstName("Admin");
          admin.setLastName("Docker");
          return Optional.of(admin);
        });

    when(signatureService.generateEd25519KeyPair()).thenReturn(new Ed25519KeyPair("priv", "pub"));
    when(signatureService.generateProofToken()).thenReturn(PROOF_TOKEN);
    when(signatureService.generateSecureChallenge(6)).thenReturn(654321);
    lenient().when(qrCodePayloadService.composePayload(any())).thenReturn("{}");
    lenient().when(qrCodeAsciiRenderer.renderAscii(any())).thenReturn("QR");
    lenient()
        .when(enrollmentRepository.save(any(Enrollment.class)))
        .thenAnswer(invocation -> {
          Enrollment e = invocation.getArgument(0);
          e.setEnrollmentId(99);
          return e;
        });
    lenient()
        .when(recoveryService.generateRecoveryCodes())
        .thenReturn(
            new AdminRecoveryService.RecoveryCodesResult(
                List.of(RECOVERY_CODE), List.of("$2a$hashed")));
    lenient()
        .when(exporter.recoveryCodesLogPointer())
        .thenReturn("<see bootstrap-credentials.json (0600)>");
  }
}
