/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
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

  @ParameterizedTest(name = "{0}: {1}=false refuses to start")
  @CsvSource({
    "ezkey-admin-api, ezkey.admin.rate-limit.enabled",
    "ezkey-admin-api, ezkey.admin-operations.rate-limit.enabled",
    "ezkey-integration-api, ezkey.api-key.rate-limit.enabled"
  })
  @DisplayName("Admin and Integration deployments refuse each disabled throttle (#1586 D4)")
  void rejectsEachDisabledKey(String application, String property) {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("ezkey.runtime.require-rate-limits", "true")
            .withProperty("spring.application.name", application)
            .withProperty(property, "false");

    IllegalStateException ex =
        assertThrows(
            IllegalStateException.class,
            () -> new RateLimitDeploymentGuard(environment).validateRateLimits());
    assertTrue(ex.getMessage().contains(property));
  }

  @ParameterizedTest(name = "{0} starts with its throttles on")
  @CsvSource({"ezkey-admin-api", "ezkey-integration-api", "ezkey-auth-api"})
  @DisplayName("required rate limits left at their defaults pass")
  void acceptsDefaultThrottles(String application) {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("ezkey.runtime.require-rate-limits", "true")
            .withProperty("spring.application.name", application);

    assertDoesNotThrow(() -> new RateLimitDeploymentGuard(environment).validateRateLimits());
  }

  @Test
  @DisplayName("an application the guard does not know logs an explicit warning (#1586 D4)")
  void warnsForUnlistedApplication() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("ezkey.runtime.require-rate-limits", "true")
            .withProperty("spring.application.name", "ezkey-crypto-api");
    Logger guardLogger = (Logger) LoggerFactory.getLogger(RateLimitDeploymentGuard.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    guardLogger.addAppender(appender);
    try {
      assertDoesNotThrow(() -> new RateLimitDeploymentGuard(environment).validateRateLimits());
    } finally {
      guardLogger.detachAppender(appender);
    }

    List<ILoggingEvent> warnings =
        appender.list.stream().filter(e -> e.getLevel() == Level.WARN).toList();
    assertEquals(1, warnings.size());
    assertTrue(warnings.get(0).getFormattedMessage().contains("ezkey-crypto-api"));
    assertTrue(warnings.get(0).getFormattedMessage().contains("nothing was checked"));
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
