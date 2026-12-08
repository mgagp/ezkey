/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminWaitLimiterTest
 * Description: Counting rules of the concurrent admin wait cap (#1603).
 */

package org.ezkey.admin.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.ezkey.admin.config.AdminSecurityProperties;
import org.ezkey.admin.exception.AdminWaitCapExceededException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

@DisplayName("AdminWaitLimiter (#1603)")
class AdminWaitLimiterTest {

  private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

  private AdminWaitLimiter limiter(int global, int perIp) {
    AdminSecurityProperties properties = new AdminSecurityProperties();
    properties.setMaxConcurrentWaits(global);
    properties.setMaxConcurrentWaitsPerIp(perIp);
    return new AdminWaitLimiter(properties, meterRegistry);
  }

  @Test
  @DisplayName("defaults leave room for other routes under Tomcat's 300 threads")
  void defaults() {
    AdminSecurityProperties properties = new AdminSecurityProperties();
    assertThat(properties.getMaxConcurrentWaits()).isEqualTo(100);
    assertThat(properties.getMaxConcurrentWaitsPerIp()).isEqualTo(10);
  }

  @Test
  @DisplayName("a per-IP refusal gives back the global slot it took")
  void perIpRefusalReleasesGlobalSlot() {
    AdminWaitLimiter limiter = limiter(5, 1);
    limiter.acquire("203.0.113.1");

    assertThatThrownBy(() -> limiter.acquire("203.0.113.1"))
        .isInstanceOf(AdminWaitCapExceededException.class);

    assertThat(limiter.inFlight()).isEqualTo(1);
    assertThat(meterRegistry.counter(AdminWaitLimiter.REFUSED_METRIC, "limit", "ip").count())
        .isEqualTo(1.0);
  }

  @Test
  @DisplayName("closing a permit twice releases one slot only, and the IP entry goes away")
  void closeIsIdempotent() {
    AdminWaitLimiter limiter = limiter(5, 5);
    AdminWaitLimiter.Permit first = limiter.acquire("203.0.113.2");
    limiter.acquire("203.0.113.2");

    first.close();
    first.close();

    assertThat(limiter.inFlight()).isEqualTo(1);
    assertThat(limiter.inFlight("203.0.113.2")).isEqualTo(1);
  }

  @Test
  @DisplayName("0 disables a limit")
  void zeroDisablesLimits() {
    AdminWaitLimiter limiter = limiter(0, 0);
    for (int i = 0; i < 50; i++) {
      limiter.acquire("203.0.113.3");
    }
    assertThat(limiter.inFlight()).isEqualTo(50);
  }

  @Test
  @DisplayName("the refusal WARN carries the truncated client IP (#1722)")
  void refusalLogsTruncatedIp() {
    Logger logger = (Logger) LoggerFactory.getLogger(AdminWaitLimiter.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      AdminWaitLimiter limiter = limiter(5, 1);
      limiter.acquire("203.0.113.9");
      assertThatThrownBy(() -> limiter.acquire("203.0.113.9"))
          .isInstanceOf(AdminWaitCapExceededException.class);

      assertThat(appender.list)
          .extracting(ILoggingEvent::getFormattedMessage)
          .containsExactly("Concurrent wait cap reached (ip limit) for IP 203.0.113.0/24");
    } finally {
      logger.detachAppender(appender);
    }
  }
}
