/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminAuthServiceDecoyPostgresTest
 * Description: The admin login decoy takes its id from the auth-attempt sequence (#1586 A3).
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.ezkey.admin.dto.request.AdminLoginRequestDto;
import org.ezkey.admin.dto.response.AdminLoginResponseDto;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.integration.domain.repository.TenantRepository;
import org.ezkey.security.EncryptionOperationsHolder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Real PostgreSQL proof that a decoy and a real admin login attempt draw their ids from the same
 * sequence, so a caller cannot tell them apart by id (#1586 A3).
 *
 * @since 2026
 */
@SpringBootTest(
    classes = AdminAuthServiceSessionIssuancePostgresTest.TestConfiguration.class,
    webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class AdminAuthServiceDecoyPostgresTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_admin_decoy");

  @DynamicPropertySource
  static void datasourceProps(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "never");
    registry.add("spring.jpa.open-in-view", () -> "false");
  }

  @Autowired private AdminAuthService authService;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private IntegrationRepository integrationRepository;
  @Autowired private EnrollmentRepository enrollmentRepository;
  @Autowired private EzkeyAdminRepository adminRepository;
  @Autowired private TransactionTemplate tx;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void resetRows() {
    EncryptionOperationsHolder.clear();
    jdbc.execute(
        "TRUNCATE TABLE ezkey_admin_tokens, ezkey_auth_attempt, ezkey_admin, ezkey_enrollment,"
            + " ezkey_integration, ezkey_tenant RESTART IDENTITY CASCADE");
  }

  @Test
  @DisplayName("A3: a real attempt then a decoy get consecutive ids; the decoy writes no row")
  void decoyIdComesFromSameSequence() {
    String username = seedGlobalAdmin();

    AdminLoginResponseDto real =
        authService.authenticate(new AdminLoginRequestDto(username, false, true));
    AdminLoginResponseDto decoy =
        authService.authenticate(new AdminLoginRequestDto("no-such-admin", false, true));
    AdminLoginResponseDto nextReal =
        authService.authenticate(new AdminLoginRequestDto(username, false, true));

    assertThat(decoy.authAttemptId()).isEqualTo(real.authAttemptId() + 1);
    assertThat(nextReal.authAttemptId()).isEqualTo(decoy.authAttemptId() + 1);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM ezkey_auth_attempt WHERE auth_attempt_id = ?",
                Integer.class,
                decoy.authAttemptId()))
        .isZero();
  }

  private String seedGlobalAdmin() {
    return tx.execute(_ -> {
      OffsetDateTime now = OffsetDateTime.now();
      Tenant system = new Tenant();
      system.setTenantName("system");
      system.setIsSystemTenant(true);
      system.setActive(true);
      system.setCreatedAt(now);
      system = tenantRepository.saveAndFlush(system);

      Integration integration = new Integration();
      integration.setTenant(system);
      integration.setName("admin-mfa");
      integration.setCode("admin-mfa");
      integration.setIsSystemIntegration(true);
      integration.setCreatedAt(now);
      integration = integrationRepository.saveAndFlush(integration);

      Enrollment enrollment = new Enrollment();
      enrollment.setIntegrationId(integration.getId());
      enrollment.setEnrollmentName("admin-device");
      enrollment.setStatus(EnrollmentStatus.VERIFIED);
      enrollment.setActive(true);
      enrollment.setEnrollmentProofToken("enrollment-proof-" + UUID.randomUUID());
      enrollment.setIntegrationPrivateKey("integration-private");
      enrollment.setIntegrationPublicKey("integration-public");
      enrollment.setDevicePublicKey("device-public");
      enrollment.setAuthAttemptChallengeRequired(false);
      enrollment.setCreatedAt(now);
      enrollment.setVerifiedAt(now);
      enrollment = enrollmentRepository.saveAndFlush(enrollment);

      EzkeyAdmin admin = new EzkeyAdmin();
      admin.setUsername("global-admin");
      admin.setAdminType(EzkeyAdmin.AdminType.GLOBAL_ADMIN);
      admin.setEnrollment(enrollment);
      admin.setCreatedAt(now);
      admin.setActive(true);
      admin.setLifecycleStatus(EzkeyAdmin.AdminLifecycleStatus.ACTIVE);
      return adminRepository.saveAndFlush(admin).getUsername();
    });
  }
}
