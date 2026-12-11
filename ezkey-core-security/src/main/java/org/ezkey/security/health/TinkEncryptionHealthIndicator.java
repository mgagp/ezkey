/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * HealthIndicator: TinkEncryptionHealthIndicator
 * Description: Actuator health contributor for Tink at-rest encryption readiness (SEC-002).
 */

package org.ezkey.security.health;

import org.ezkey.security.TinkKeyManager;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Exposes Tink encryption initialization state via Spring Boot Actuator health (SEC-002).
 *
 * @since 2026
 */
@Component
public class TinkEncryptionHealthIndicator implements HealthIndicator {

  private final TinkKeyManager keyManager;

  /**
   * Creates the health contributor.
   *
   * <p>At-rest encryption is always on (#942): there is no disabled state to report.
   *
   * @param keyManager Tink key manager
   */
  public TinkEncryptionHealthIndicator(TinkKeyManager keyManager) {
    this.keyManager = keyManager;
  }

  @Override
  public Health health() {
    boolean initialized = keyManager.isInitialized();
    boolean reloadDegraded = keyManager.isKeysetReloadDegraded();
    if (initialized && reloadDegraded) {
      return Health.down()
          .withDetail("initialized", true)
          .withDetail("keysetReloadDegraded", true)
          .withDetail("status", "KEYSET_RELOAD_DEGRADED")
          .build();
    }
    Health.Builder builder = initialized ? Health.up() : Health.down();
    return builder
        .withDetail("initialized", initialized)
        .withDetail("keysetReloadDegraded", false)
        .withDetail("status", initialized ? "READY" : "NOT_INITIALIZED")
        .build();
  }
}
