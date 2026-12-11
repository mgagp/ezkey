/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EnrollmentFlywayValidatePostgresTest
 * Description: Hibernate validate of Enrollment against the full Flyway schema (#1788).
 */

package org.ezkey.enrollment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManagerFactory;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.security.EncryptionEntityListener;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Proves the {@link Enrollment} mapping matches the schema Flyway applies, including {@code
 * replaces_enrollment_id} (#1788).
 *
 * <p>The context starts only when {@code hibernate.hbm2ddl.auto=validate} accepts the table. The
 * listener is imported so Hibernate can construct it the same way the APIs do.
 *
 * @since 2026
 */
@SpringBootTest(
    classes = EnrollmentFlywayValidatePostgresTest.TestConfiguration.class,
    webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class EnrollmentFlywayValidatePostgresTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine")
          .withDatabaseName("ezkey_enrollment_validate")
          .withEnv("TZ", "UTC")
          .withCommand("postgres", "-c", "timezone=UTC");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    registry.add("spring.flyway.enabled", () -> "true");
    registry.add("spring.flyway.locations", () -> "classpath:db/migration");
    registry.add("spring.sql.init.mode", () -> "never");
    registry.add("spring.jpa.open-in-view", () -> "false");
  }

  @Autowired private EntityManagerFactory entityManagerFactory;

  @Test
  @DisplayName("Enrollment validates against the full Flyway schema")
  void enrollmentMappingMatchesFlywaySchema() {
    assertThat(entityManagerFactory.getMetamodel().entity(Enrollment.class)).isNotNull();
  }

  /** Boots JPA and Flyway for {@link Enrollment} only. */
  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(basePackageClasses = Enrollment.class)
  @Import(EncryptionEntityListener.class)
  static class TestConfiguration {}
}
