/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: NoOpAdminRateLimitFilterLoggingTest
 * Description: clientId is truncated and injection-safe in no-op TRACE logs (#801, #1722).
 */

package org.ezkey.admin.security;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * Output-capture tests: caller-controlled {@code clientId} in no-op rate-limit TRACE logs is
 * truncated through {@code LogIpTruncator} and never forges a line (issues #801, #1722).
 *
 * @since 2026
 */
class NoOpAdminRateLimitFilterLoggingTest {

  private NoOpAdminRateLimitFilter filter;
  private ListAppender<ILoggingEvent> logAppender;
  private Logger filterLogger;
  private Level previousLevel;

  @BeforeEach
  void setUp() {
    filter = new NoOpAdminRateLimitFilter(new SimpleMeterRegistry());

    filterLogger = (Logger) LoggerFactory.getLogger(NoOpAdminRateLimitFilter.class);
    previousLevel = filterLogger.getLevel();
    filterLogger.setLevel(Level.TRACE);
    logAppender = new ListAppender<>();
    logAppender.start();
    filterLogger.addAppender(logAppender);
  }

  @AfterEach
  void tearDown() {
    filterLogger.detachAppender(logAppender);
    filterLogger.setLevel(previousLevel);
  }

  @Test
  @DisplayName("recordFailedAttempt TRACE does not echo CR/LF from clientId (#801)")
  void recordFailedAttemptSanitizesClientId() {
    filter.recordFailedAttempt("203.0.113.9\r\ninjected");

    String joined = joinedMessages();
    assertThat(joined).contains("recordFailedAttempt");
    assertThat(joined).doesNotContain("\r");
    assertThat(joined).doesNotContain("\ninjected");
    assertThat(joined).contains("clientId: invalid").doesNotContain("203.0.113.9");
  }

  @Test
  @DisplayName("recordSuccessfulAttempt TRACE does not echo CR/LF from clientId (#801)")
  void recordSuccessfulAttemptSanitizesClientId() {
    filter.recordSuccessfulAttempt("203.0.113.9\r\ninjected");

    String joined = joinedMessages();
    assertThat(joined).contains("recordSuccessfulAttempt");
    assertThat(joined).doesNotContain("\r");
    assertThat(joined).doesNotContain("\ninjected");
    assertThat(joined).contains("clientId: invalid").doesNotContain("203.0.113.9");
  }

  @Test
  @DisplayName("TRACE lines carry the truncated network, not the client IP (#1722)")
  void traceLinesCarryTruncatedIp() {
    filter.recordFailedAttempt("203.0.113.9");
    filter.recordSuccessfulAttempt("2001:db8:abcd:12::9");

    assertThat(joinedMessages())
        .contains("clientId: 203.0.113.0/24", "clientId: 2001:db8:abcd::/48")
        .doesNotContain("203.0.113.9", "2001:db8:abcd:12::9");
  }

  private String joinedMessages() {
    return logAppender.list.stream()
        .map(ILoggingEvent::getFormattedMessage)
        .reduce("", (a, b) -> a + "\n" + b);
  }
}
