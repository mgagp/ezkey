/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: KeyRetirementCrossCheckPostgresTest
 * Description: Key retirement on real Postgres: a key still named by a ciphertext is not disabled
 *     and the mismatched rows are realigned without touching ciphertext bytes (#1551).
 */

package org.ezkey.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Map;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.config.TinkProperties;
import org.ezkey.security.domain.entity.EncryptionKey;
import org.ezkey.security.domain.entity.EncryptionKey.KeyStatus;
import org.ezkey.security.domain.repository.EncryptionKeyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Real-Postgres checks for {@link KeyRetirementCrossCheckService} wired into {@link
 * KeyRotationService#cleanupOldKeys()} (#1551).
 *
 * <p>The four target tables are reduced to the columns the check reads (the encrypted column, its
 * key-id companion with the same foreign key, and the id). Ciphertexts are fake bytes carrying a
 * Tink output prefix ({@code 0x01} + 4-byte key id): the check never decrypts. {@link
 * KeyUsageVerificationService} is mocked to say {@code DRAINED}, which is the state the bug needs:
 * the key-id columns no longer name the key.
 *
 * @since 2026
 */
@SpringBootTest(classes = KeyRetirementCrossCheckPostgresTest.TestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext // close the pool with this class: one more cached Postgres context slows JVM exit
@DisplayName("Key retirement ciphertext cross-check on Postgres (#1551)")
class KeyRetirementCrossCheckPostgresTest {

  private static final long RETIRING = 1111111111L; // old key, eligible for auto-disable
  private static final long PRIMARY = 2222222222L;
  private static final long ALREADY_DISABLED = 3333333333L;
  private static final long CLEAN_OLD = 4000000000L; // eligible, no row names it

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_it");

  @DynamicPropertySource
  static void datasourceProps(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    registry.add("spring.flyway.enabled", () -> "false");
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(basePackageClasses = EncryptionKey.class)
  @EnableJpaRepositories(basePackageClasses = EncryptionKeyRepository.class)
  @Import({KeyRotationService.class, KeyRetirementCrossCheckService.class})
  static class TestConfiguration {

    @Bean
    TinkProperties tinkProperties() {
      TinkProperties p = new TinkProperties();
      p.getRotation().setAutoDisableDays(30);
      return p;
    }
  }

  @MockitoBean private KeyManagementOperations keyManagementOperations;
  @MockitoBean private AuditLogService auditLogService;
  @MockitoBean private EncryptionKeyMigrationScopeService migrationScopeService;
  @MockitoBean private KeyUsageVerificationService keyUsageVerificationService;

  @Autowired private KeyRotationService keyRotationService;
  @Autowired private KeyRetirementCrossCheckService crossCheck;
  @Autowired private EncryptionKeyRepository keyRepository;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void seed() {
    jdbc.execute(
        "DROP TABLE IF EXISTS ezkey_enrollment, ezkey_auth_attempt, ezkey_api_key CASCADE");
    keyRepository.deleteAll();
    keyRepository.save(key(RETIRING, KeyStatus.ENABLED));
    keyRepository.save(key(PRIMARY, KeyStatus.PRIMARY));
    keyRepository.save(key(ALREADY_DISABLED, KeyStatus.DISABLED));
    keyRepository.save(key(CLEAN_OLD, KeyStatus.ENABLED));
    String fk = " BIGINT REFERENCES ezkey_encryption_key(key_id)";
    jdbc.execute(
        "CREATE TABLE ezkey_enrollment (enrollment_id SERIAL PRIMARY KEY,"
            + " integration_private_key TEXT, integration_private_key_encryption_key_id"
            + fk
            + ", enrollment_proof_token TEXT, enrollment_proof_token_encryption_key_id"
            + fk
            + ")");
    jdbc.execute(
        "CREATE TABLE ezkey_auth_attempt (auth_attempt_id SERIAL PRIMARY KEY,"
            + " auth_attempt_proof_token TEXT, auth_attempt_proof_token_encryption_key_id"
            + fk
            + ")");
    jdbc.execute(
        "CREATE TABLE ezkey_api_key (api_key_id SERIAL PRIMARY KEY,"
            + " secret_key_hash TEXT, secret_key_hash_encryption_key_id"
            + fk
            + ")");
    when(keyUsageVerificationService.computeSnapshot(any()))
        .thenReturn(
            new KeyUsageVerificationService.KeyUsageSnapshot(
                KeyUsageVerificationService.LIFECYCLE_DRAINED,
                0L,
                0,
                OffsetDateTime.now(),
                KeyUsageVerificationService.VERIFICATION_VERIFIED_ZERO,
                true,
                false,
                null));
  }

  @Test
  @DisplayName("forward and reverse mismatches: key not disabled, rows realigned, bytes untouched")
  void mismatchedRows_blockDisableAndAreRealigned() {
    // Forward (before #1431): prefix and bytes say RETIRING, column says PRIMARY.
    String forward = enc(RETIRING, RETIRING, 1);
    jdbc.update(
        "INSERT INTO ezkey_api_key (secret_key_hash, secret_key_hash_encryption_key_id)"
            + " VALUES (?, ?)",
        forward,
        PRIMARY);
    // Reverse (rotation between primitive and id read): prefix lies, bytes say RETIRING.
    String reverse = enc(PRIMARY, RETIRING, 2);
    jdbc.update(
        "INSERT INTO ezkey_enrollment (integration_private_key,"
            + " integration_private_key_encryption_key_id) VALUES (?, ?)",
        reverse,
        PRIMARY);
    // Prefix names RETIRING but the bytes were made under PRIMARY: realigned away from it.
    String prefixOnly = enc(RETIRING, PRIMARY, 3);
    jdbc.update(
        "INSERT INTO ezkey_auth_attempt (auth_attempt_proof_token,"
            + " auth_attempt_proof_token_encryption_key_id) VALUES (?, ?)",
        prefixOnly,
        PRIMARY);
    // Bytes under a key already disabled: realigned to the truth and reported, not repaired.
    String onDisabled = enc(RETIRING, ALREADY_DISABLED, 4);
    jdbc.update(
        "INSERT INTO ezkey_enrollment (enrollment_proof_token,"
            + " enrollment_proof_token_encryption_key_id) VALUES (?, ?)",
        onDisabled,
        PRIMARY);
    // An aligned PRIMARY row stays as it is.
    String aligned = enc(PRIMARY, PRIMARY, 5);
    jdbc.update(
        "INSERT INTO ezkey_api_key (secret_key_hash, secret_key_hash_encryption_key_id)"
            + " VALUES (?, ?)",
        aligned,
        PRIMARY);

    keyRotationService.cleanupOldKeys();

    assertThat(statusOf(RETIRING)).isEqualTo("ENABLED");
    assertThat(statusOf(CLEAN_OLD)).isEqualTo("DISABLED");

    Map<String, Object> apiForward =
        jdbc.queryForMap(
            "SELECT secret_key_hash v, secret_key_hash_encryption_key_id k FROM ezkey_api_key"
                + " WHERE secret_key_hash LIKE ?",
            "%" + body(forward));
    assertThat(apiForward.get("k")).isEqualTo(RETIRING);
    assertThat(apiForward.get("v")).isEqualTo(forward);

    Map<String, Object> enrollment =
        jdbc.queryForMap(
            "SELECT integration_private_key v, integration_private_key_encryption_key_id k,"
                + " enrollment_proof_token pv, enrollment_proof_token_encryption_key_id pk"
                + " FROM ezkey_enrollment WHERE integration_private_key IS NOT NULL");
    assertThat(enrollment.get("k")).isEqualTo(RETIRING);
    assertThat(enrollment.get("v")).isEqualTo("ENC:" + RETIRING + ":" + body(reverse));

    Map<String, Object> proof =
        jdbc.queryForMap(
            "SELECT enrollment_proof_token v, enrollment_proof_token_encryption_key_id k"
                + " FROM ezkey_enrollment WHERE enrollment_proof_token IS NOT NULL");
    assertThat(proof.get("k")).isEqualTo(ALREADY_DISABLED);
    assertThat(proof.get("v")).isEqualTo("ENC:" + ALREADY_DISABLED + ":" + body(onDisabled));

    Map<String, Object> attempt =
        jdbc.queryForMap(
            "SELECT auth_attempt_proof_token v, auth_attempt_proof_token_encryption_key_id k"
                + " FROM ezkey_auth_attempt");
    assertThat(attempt.get("k")).isEqualTo(PRIMARY);
    assertThat(attempt.get("v")).isEqualTo("ENC:" + PRIMARY + ":" + body(prefixOnly));

    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM ezkey_api_key WHERE secret_key_hash = ?",
                Long.class,
                aligned))
        .isEqualTo(1L);

    // The realigned RETIRING rows are now visible to the column-based batch; the key stays
    // blocked until they are migrated.
    assertThat(crossCheck.allowsDisable(RETIRING)).isFalse();
  }

  @Test
  @DisplayName("no row names the key: cross-check allows the disable")
  void cleanKey_isDisabled() {
    jdbc.update(
        "INSERT INTO ezkey_api_key (secret_key_hash, secret_key_hash_encryption_key_id)"
            + " VALUES (?, ?)",
        enc(PRIMARY, PRIMARY, 6),
        PRIMARY);
    jdbc.update("INSERT INTO ezkey_api_key (secret_key_hash) VALUES ('plain-lab-value')");

    keyRotationService.cleanupOldKeys();

    assertThat(statusOf(RETIRING)).isEqualTo("DISABLED");
    assertThat(statusOf(CLEAN_OLD)).isEqualTo("DISABLED");
  }

  @Test
  @DisplayName("only a stale prefix names the key: realigned away, then disabled in the same run")
  void stalePrefixOnly_isRealignedAndKeyDisabled() {
    String prefixOnly = enc(RETIRING, PRIMARY, 8);
    jdbc.update(
        "INSERT INTO ezkey_api_key (secret_key_hash, secret_key_hash_encryption_key_id)"
            + " VALUES (?, ?)",
        prefixOnly,
        PRIMARY);

    keyRotationService.cleanupOldKeys();

    assertThat(statusOf(RETIRING)).isEqualTo("DISABLED");
    assertThat(jdbc.queryForObject("SELECT secret_key_hash FROM ezkey_api_key", String.class))
        .isEqualTo("ENC:" + PRIMARY + ":" + body(prefixOnly));
  }

  @Test
  @DisplayName("prefix names the key, embedded id unknown: not realigned, key stays enabled")
  void unknownEmbeddedId_keepsKeyEnabled() {
    String unknown = enc(RETIRING, 77L, 9);
    jdbc.update(
        "INSERT INTO ezkey_api_key (secret_key_hash, secret_key_hash_encryption_key_id)"
            + " VALUES (?, NULL)",
        unknown);

    keyRotationService.cleanupOldKeys();

    assertThat(statusOf(RETIRING)).isEqualTo("ENABLED");
    assertThat(jdbc.queryForObject("SELECT secret_key_hash FROM ezkey_api_key", String.class))
        .isEqualTo(unknown);
  }

  @Test
  @DisplayName("malformed ENC: value is skipped by the decode guard, no scan error")
  void malformedValue_doesNotBreakScan() {
    jdbc.update("INSERT INTO ezkey_api_key (secret_key_hash) VALUES ('ENC:123:ab==')");

    keyRotationService.cleanupOldKeys();

    assertThat(statusOf(RETIRING)).isEqualTo("DISABLED");
  }

  @Test
  @DisplayName("scan error: fail-closed, the key stays enabled")
  void scanError_keepsKeyEnabled() {
    jdbc.execute("DROP TABLE ezkey_auth_attempt");

    keyRotationService.cleanupOldKeys();

    assertThat(statusOf(RETIRING)).isEqualTo("ENABLED");
    assertThat(statusOf(CLEAN_OLD)).isEqualTo("ENABLED");
  }

  @Test
  @DisplayName("SQL embedded-id decode reads unsigned ids above 2^31")
  void embeddedIdSql_matchesJava() {
    String value = enc(PRIMARY, 4294967295L, 7);
    Long fromSql =
        jdbc.queryForObject(
            "SELECT "
                + KeyRetirementCrossCheckService.embeddedKeyIdSql("v")
                + " FROM (SELECT ?::text AS v) t",
            Long.class,
            value);
    byte[] bytes = Base64.getDecoder().decode(body(value));
    long fromJava = java.nio.ByteBuffer.wrap(bytes, 1, 4).getInt() & 0xFFFFFFFFL;
    assertThat(fromSql).isEqualTo(fromJava).isEqualTo(4294967295L);
  }

  private String statusOf(long keyId) {
    return jdbc.queryForObject(
        "SELECT key_status FROM ezkey_encryption_key WHERE key_id = ?", String.class, keyId);
  }

  /** {@code ENC:<prefixId>:} + Base64 of a fake ciphertext whose Tink prefix names {@code id}. */
  private static String enc(long prefixId, long embeddedId, int salt) {
    byte[] ct = new byte[33];
    ct[0] = 1;
    ct[1] = (byte) (embeddedId >>> 24);
    ct[2] = (byte) (embeddedId >>> 16);
    ct[3] = (byte) (embeddedId >>> 8);
    ct[4] = (byte) embeddedId;
    for (int i = 5; i < ct.length; i++) {
      ct[i] = (byte) (i * 31 + salt);
    }
    return "ENC:" + prefixId + ":" + Base64.getEncoder().encodeToString(ct);
  }

  private static String body(String encValue) {
    return encValue.substring(encValue.lastIndexOf(':') + 1);
  }

  private static EncryptionKey key(long id, KeyStatus status) {
    EncryptionKey k = new EncryptionKey();
    k.setKeyId(id);
    k.setKeyStatus(status);
    k.setAlgorithm("AES256_GCM");
    k.setIntroducedAt(OffsetDateTime.now().minusDays(400));
    k.setCreatedBy("TEST");
    return k;
  }
}
