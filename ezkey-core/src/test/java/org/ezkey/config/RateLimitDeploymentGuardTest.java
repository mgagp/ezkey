/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

@DisplayName("Rate-limit deployment guard")
class RateLimitDeploymentGuardTest {

  @Test
  @DisplayName("public Auth deployment refuses disabled throttling")
  void rejectsDisabledAuthRateLimit() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("ezkey.runtime.require-rate-limits", "true")
            .withProperty("spring.application.name", "ezkey-auth-api")
            .withProperty("ezkey.rate-limit.enabled", "false");

    assertThrows(
        IllegalStateException.class,
        () -> new RateLimitDeploymentGuard(environment).validateRateLimits());
  }

  @Test
  @DisplayName("local test deployment may disable throttling")
  void allowsDisabledRateLimitWithoutRequirement() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spring.application.name", "ezkey-auth-api")
            .withProperty("ezkey.rate-limit.enabled", "false");

    assertDoesNotThrow(() -> new RateLimitDeploymentGuard(environment).validateRateLimits());
  }
}
