/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminOpenApiSpecDriftTest
 * Description: The committed Admin API OpenAPI spec is what the code produces today (#698).
 */

package org.ezkey.admin.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;
import org.ezkey.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Boots the real {@link AdminApplication} (same controllers, exception handlers, OpenAPI
 * customizers and {@code config/application.properties} as the live service) on a Flyway-migrated
 * PostgreSQL, reads {@code /api-docs} and compares it with the committed {@code
 * specs/admin-api/openapi-spec.json} (#698).
 *
 * <p>The generated document is always written to {@code
 * target/openapi/admin-api-openapi-spec.json}; {@code ./scripts/update-specs.sh --admin-from-build}
 * formats it with {@code jq} and dispatches it like a live refresh. The comparison is on the JSON
 * tree, so formatting alone never fails it.
 *
 * <p>Background jobs, bootstrap and audit signing are switched off. At-rest encryption stays on
 * (#942): a temporary master key lets Tink materialize a keyset, which does not change the OpenAPI
 * document.
 *
 * @since 2026
 */
@SpringBootTest(
    classes = AdminApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class AdminOpenApiSpecDriftTest {

  /** Committed canonical spec, relative to the module directory (Surefire working directory). */
  static final Path COMMITTED_SPEC = Path.of("..", "specs", "admin-api", "openapi-spec.json");

  /** Raw generated document, consumed by {@code update-specs.sh --admin-from-build}. */
  static final Path GENERATED_SPEC = Path.of("target", "openapi", "admin-api-openapi-spec.json");

  /**
   * Temporary 256-bit master key. Encryption cannot be switched off (#942), and the Admin API
   * refuses to start without a readable key file.
   */
  private static final Path MASTER_KEY = createMasterKey();

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_openapi");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.flyway.enabled", () -> "true");
    registry.add("spring.jpa.show-sql", () -> "false");
    registry.add("logging.level.org.ezkey", () -> "INFO");
    registry.add("logging.level.org.hibernate.SQL", () -> "WARN");
    registry.add("ezkey.encryption.master-key-file", MASTER_KEY::toString);
    registry.add("ezkey.encryption.rotation.enabled", () -> "false");
    registry.add("ezkey.encryption.reencryption.enabled", () -> "false");
    registry.add("ezkey.audit.integrity.enabled", () -> "false");
    registry.add("ezkey.audit.chain.enabled", () -> "false");
    registry.add("ezkey.audit.integrity.nightly.enabled", () -> "false");
    registry.add("ezkey.audit.archive.auto-seal.enabled", () -> "false");
    registry.add("ezkey.audit.archive.purge.enabled", () -> "false");
    registry.add("ezkey.admin.mfa.bootstrap.enabled", () -> "false");
    registry.add("ezkey.admin.token.cleanup.enabled", () -> "false");
    registry.add("ezkey.enrollment.expired-cleanup.enabled", () -> "false");
    registry.add("ezkey.auth-attempt.expiry-scheduler.enabled", () -> "false");
    // Required identity of the initial global admin; nothing is created with bootstrap off.
    registry.add("ezkey.admin.initial.username", () -> "admin.openapi");
    registry.add("ezkey.admin.initial.email", () -> "admin@ezkey.local");
    registry.add("ezkey.admin.initial.first-name", () -> "Admin");
    registry.add("ezkey.admin.initial.last-name", () -> "OpenApi");
    registry.add("ezkey.organization.name", () -> "Ezkey OpenAPI");
  }

  private static Path createMasterKey() {
    try {
      Path path = Files.createTempFile("ezkey-openapi-master", ".key");
      byte[] key = new byte[32];
      new SecureRandom().nextBytes(key);
      Files.writeString(path, Base64.getEncoder().encodeToString(key), StandardCharsets.UTF_8);
      Files.setPosixFilePermissions(
          path, Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
      return path;
    } catch (IOException e) {
      throw new IllegalStateException("Could not write a temporary master key", e);
    }
  }

  private final MockMvc mockMvc;

  @Autowired
  AdminOpenApiSpecDriftTest(MockMvc mockMvc) {
    this.mockMvc = mockMvc;
  }

  @Test
  void committedAdminSpecMatchesTheCode() throws Exception {
    String generated =
        mockMvc
            .perform(get("/api-docs"))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    Files.createDirectories(GENERATED_SPEC.getParent());
    Files.writeString(GENERATED_SPEC, generated, StandardCharsets.UTF_8);

    ObjectMapper mapper = new ObjectMapper();
    JsonNode actual = mapper.readTree(generated);
    JsonNode committed = mapper.readTree(Files.readString(COMMITTED_SPEC, StandardCharsets.UTF_8));

    assertThat(actual.path("openapi").asString()).as("generated /api-docs").isNotEmpty();
    assertThat(actual)
        .withFailMessage(
            "specs/admin-api/openapi-spec.json is out of date with the Admin API code (#698)."
                + " Refresh it with ./scripts/update-specs.sh --admin-from-build and commit"
                + " specs/admin-api/ and ezkey-admin-ui/openapi-spec.json."
                + " Generated document: ezkey-admin-api/"
                + GENERATED_SPEC)
        .isEqualTo(committed);
  }
}
