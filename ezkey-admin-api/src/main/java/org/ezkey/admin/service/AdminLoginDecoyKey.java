/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Component: AdminLoginDecoyKey
 * Description: HMAC key of the admin login decoy, shared by every admin-api replica (#1586 R8).
 */

package org.ezkey.admin.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.KDF;
import javax.crypto.spec.HKDFParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.ezkey.admin.config.AdminSecurityProperties;
import org.ezkey.audit.integrity.AuditHmacService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * HMAC key that seals the waiter secret of the admin login decoy.
 *
 * <p>Behind a load balancer the login and the wait of one client can reach two replicas; a decoy
 * sealed with a per-process key would answer 401 on the second one while a real attempt waits, so
 * every replica must hold the same key. Sources, first match wins:
 *
 * <ol>
 *   <li>{@code ezkey.security.admin.login-decoy-key} ({@code EZKEY_ADMIN_LOGIN_DECOY_KEY}), Base64
 *       of at least 32 bytes; a value that does not decode to 32 bytes stops startup;
 *   <li>the audit HMAC key, which the replicas already share through the secrets volume;
 *   <li>a random key for this process only, with a startup warning (fail-open: login keeps working,
 *       only cross-replica indistinguishability is lost).
 * </ol>
 *
 * <p>Both shared sources go through HKDF-SHA256 with a decoy-specific label, so the decoy never
 * holds a secret another component uses. The key and its source secret are never logged. —
 * Coordination
 *
 * @since 2026
 */
@Component
public class AdminLoginDecoyKey {

  private static final Logger logger = LoggerFactory.getLogger(AdminLoginDecoyKey.class);

  static final String DERIVATION_LABEL = "ezkey-admin-login-decoy/v1";
  static final int KEY_BYTES = 32;
  private static final String HMAC_ALGORITHM = "HmacSHA256";

  /** Where the key comes from. */
  public enum Source {
    /** Derived from {@code ezkey.security.admin.login-decoy-key}. */
    CONFIGURED,
    /** Derived from the audit HMAC key. */
    AUDIT_HMAC_KEY,
    /** Drawn at random for this process only. */
    PROCESS_RANDOM
  }

  private final SecretKeySpec key;
  private final Source source;

  /**
   * Resolves the key once, at startup.
   *
   * @param properties admin security settings carrying the optional configured secret
   * @param auditHmacService audit HMAC service, absent in slices that do not load it
   * @throws IllegalStateException if the configured secret is not Base64 of at least 32 bytes
   */
  public AdminLoginDecoyKey(
      AdminSecurityProperties properties, Optional<AuditHmacService> auditHmacService) {
    String configured = properties.getLoginDecoyKey();
    byte[] keyBytes;
    if (configured != null && !configured.isBlank()) {
      keyBytes = deriveFromConfigured(configured.trim());
      source = Source.CONFIGURED;
    } else {
      Optional<byte[]> fromAudit =
          auditHmacService.flatMap(service -> service.deriveKey(DERIVATION_LABEL, KEY_BYTES));
      if (fromAudit.isPresent()) {
        keyBytes = fromAudit.get();
        source = Source.AUDIT_HMAC_KEY;
      } else {
        keyBytes = new byte[KEY_BYTES];
        new SecureRandom().nextBytes(keyBytes);
        source = Source.PROCESS_RANDOM;
      }
    }
    key = new SecretKeySpec(keyBytes, HMAC_ALGORITHM);
    Arrays.fill(keyBytes, (byte) 0);
    if (source == Source.PROCESS_RANDOM) {
      logger.warn(
          "Admin login decoy key is local to this process: neither"
              + " ezkey.security.admin.login-decoy-key (EZKEY_ADMIN_LOGIN_DECOY_KEY) nor the audit"
              + " HMAC key is available. With several admin-api replicas, a decoy issued by one"
              + " replica is refused by another one and can be told apart from a real login"
              + " (#1586 R8).");
    } else {
      logger.info("Admin login decoy key derived from source {}", source);
    }
  }

  /**
   * Returns the HMAC key.
   *
   * @return the key; same bytes on every replica unless the source is {@link Source#PROCESS_RANDOM}
   */
  public SecretKeySpec hmacKey() {
    return key;
  }

  /**
   * Returns where the key comes from.
   *
   * @return the source
   */
  public Source source() {
    return source;
  }

  private static byte[] deriveFromConfigured(String base64) {
    byte[] secret;
    try {
      secret = Base64.getDecoder().decode(base64);
    } catch (IllegalArgumentException e) {
      throw new IllegalStateException(
          "ezkey.security.admin.login-decoy-key (EZKEY_ADMIN_LOGIN_DECOY_KEY) is not valid Base64");
    }
    try {
      if (secret.length < KEY_BYTES) {
        throw new IllegalStateException(
            "ezkey.security.admin.login-decoy-key (EZKEY_ADMIN_LOGIN_DECOY_KEY) must decode to at"
                + " least "
                + KEY_BYTES
                + " bytes");
      }
      return KDF.getInstance("HKDF-SHA256")
          .deriveData(
              HKDFParameterSpec.ofExtract()
                  .addIKM(secret)
                  .thenExpand(DERIVATION_LABEL.getBytes(StandardCharsets.UTF_8), KEY_BYTES));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HKDF-SHA256 is not available", e);
    } finally {
      Arrays.fill(secret, (byte) 0);
    }
  }
}
