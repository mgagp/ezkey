/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminLoginDecoyKeyTest
 * Description: Source resolution and logging of the shared login decoy key (#1586 R8).
 */

package org.ezkey.admin.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.ezkey.admin.config.AdminSecurityProperties;
import org.ezkey.audit.integrity.AuditHmacService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * Checks where the decoy key comes from and that neither the key nor its source secret reaches the
 * logs.
 */
class AdminLoginDecoyKeyTest {

  private final Logger keyLogger = (Logger) LoggerFactory.getLogger(AdminLoginDecoyKey.class);
  private ListAppender<ILoggingEvent> logAppender;

  @BeforeEach
  void attachAppender() {
    logAppender = new ListAppender<>();
    logAppender.start();
    keyLogger.addAppender(logAppender);
  }

  @AfterEach
  void detachAppender() {
    keyLogger.detachAppender(logAppender);
  }

  @Test
  @DisplayName("same configured secret gives the same key on two replicas, never the raw secret")
  void configuredSecretGivesSameDerivedKeyOnEveryReplica() {
    byte[] secret = randomBytes(48);
    String base64 = Base64.getEncoder().encodeToString(secret);

    AdminLoginDecoyKey replicaA = new AdminLoginDecoyKey(configured(base64), Optional.empty());
    AdminLoginDecoyKey replicaB = new AdminLoginDecoyKey(configured(base64), Optional.empty());

    assertEquals(AdminLoginDecoyKey.Source.CONFIGURED, replicaA.source());
    assertArrayEquals(replicaA.hmacKey().getEncoded(), replicaB.hmacKey().getEncoded());
    assertFalse(Arrays.equals(Arrays.copyOf(secret, 32), replicaA.hmacKey().getEncoded()));
    assertNoSecretLogged(base64, replicaA);
  }

  @Test
  @DisplayName("configured secret derives the known HKDF-SHA256 vector for the v1 label")
  void configuredSecretMatchesKnownHkdfVector() {
    // HKDF-SHA256 (RFC 5869), no salt, IKM 0x01..0x20, computed outside Java: a change of
    // algorithm, label or length changes every replica's decoy key (#1586 R8).
    AdminLoginDecoyKey key =
        new AdminLoginDecoyKey(
            configured("AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA="), Optional.empty());

    assertEquals("ezkey-admin-login-decoy/v1", AdminLoginDecoyKey.DERIVATION_LABEL);
    assertEquals(
        "701fecbb3d5b026d7742027d7b37db589a7e50b5d140b6aeb1802d97dfad3570",
        HexFormat.of().formatHex(key.hmacKey().getEncoded()));
  }

  @Test
  @DisplayName("different configured secrets give different keys")
  void differentConfiguredSecretsGiveDifferentKeys() {
    AdminLoginDecoyKey replicaA =
        new AdminLoginDecoyKey(configured(randomBase64(32)), Optional.empty());
    AdminLoginDecoyKey replicaB =
        new AdminLoginDecoyKey(configured(randomBase64(32)), Optional.empty());

    assertFalse(Arrays.equals(replicaA.hmacKey().getEncoded(), replicaB.hmacKey().getEncoded()));
  }

  @Test
  @DisplayName("configured secret wins over the audit HMAC key")
  void configuredSecretWinsOverAuditKey() {
    AuditHmacService audit = mock(AuditHmacService.class);

    AdminLoginDecoyKey key =
        new AdminLoginDecoyKey(configured(randomBase64(32)), Optional.of(audit));

    assertEquals(AdminLoginDecoyKey.Source.CONFIGURED, key.source());
  }

  @Test
  @DisplayName("configured secret that is not Base64 of 32 bytes stops startup without echoing it")
  void invalidConfiguredSecretStopsStartupWithoutEchoingIt() {
    String tooShort = randomBase64(16);
    String notBase64 = "not base64 !";

    IllegalStateException shortFailure =
        assertThrows(
            IllegalStateException.class,
            () -> new AdminLoginDecoyKey(configured(tooShort), Optional.empty()));
    IllegalStateException base64Failure =
        assertThrows(
            IllegalStateException.class,
            () -> new AdminLoginDecoyKey(configured(notBase64), Optional.empty()));

    assertFalse(shortFailure.getMessage().contains(tooShort));
    assertFalse(base64Failure.getMessage().contains(notBase64));
  }

  @Test
  @DisplayName("without a configured secret the key is derived from the audit HMAC key")
  void blankConfiguredSecretFallsBackToAuditKey() {
    byte[] derived = randomBytes(AdminLoginDecoyKey.KEY_BYTES);
    AuditHmacService audit = mock(AuditHmacService.class);
    when(audit.deriveKey(AdminLoginDecoyKey.DERIVATION_LABEL, AdminLoginDecoyKey.KEY_BYTES))
        .thenReturn(Optional.of(derived.clone()));

    AdminLoginDecoyKey key = new AdminLoginDecoyKey(configured("  "), Optional.of(audit));

    assertEquals(AdminLoginDecoyKey.Source.AUDIT_HMAC_KEY, key.source());
    assertArrayEquals(derived, key.hmacKey().getEncoded());
    assertNoSecretLogged(Base64.getEncoder().encodeToString(derived), key);
  }

  @Test
  @DisplayName("no shared source: per-process key and one startup WARN, login keeps working")
  void noSharedSourceKeepsPerProcessKeyAndWarns() {
    AuditHmacService inactiveAudit = mock(AuditHmacService.class);
    when(inactiveAudit.deriveKey(AdminLoginDecoyKey.DERIVATION_LABEL, AdminLoginDecoyKey.KEY_BYTES))
        .thenReturn(Optional.empty());

    AdminLoginDecoyKey replicaA =
        new AdminLoginDecoyKey(new AdminSecurityProperties(), Optional.of(inactiveAudit));
    AdminLoginDecoyKey replicaB =
        new AdminLoginDecoyKey(new AdminSecurityProperties(), Optional.empty());

    assertEquals(AdminLoginDecoyKey.Source.PROCESS_RANDOM, replicaA.source());
    assertEquals(AdminLoginDecoyKey.Source.PROCESS_RANDOM, replicaB.source());
    assertFalse(Arrays.equals(replicaA.hmacKey().getEncoded(), replicaB.hmacKey().getEncoded()));
    List<ILoggingEvent> warnings =
        logAppender.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
    assertEquals(2, warnings.size());
    assertTrue(warnings.get(0).getFormattedMessage().contains("EZKEY_ADMIN_LOGIN_DECOY_KEY"));
    assertNoSecretLogged(
        Base64.getEncoder().encodeToString(replicaA.hmacKey().getEncoded()), replicaA);
  }

  private void assertNoSecretLogged(String secretBase64, AdminLoginDecoyKey key) {
    String keyBase64 = Base64.getEncoder().encodeToString(key.hmacKey().getEncoded());
    assertFalse(logAppender.list.isEmpty());
    for (ILoggingEvent event : logAppender.list) {
      String message = event.getFormattedMessage();
      assertFalse(message.contains(secretBase64), message);
      assertFalse(message.contains(keyBase64), message);
    }
  }

  private static AdminSecurityProperties configured(String base64) {
    AdminSecurityProperties properties = new AdminSecurityProperties();
    properties.setLoginDecoyKey(base64);
    return properties;
  }

  private static String randomBase64(int length) {
    return Base64.getEncoder().encodeToString(randomBytes(length));
  }

  private static byte[] randomBytes(int length) {
    byte[] bytes = new byte[length];
    new SecureRandom().nextBytes(bytes);
    return bytes;
  }
}
