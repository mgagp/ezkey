/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: RateLimitTelemetryTest
 * Description: Overflow counters and the rate-limited, address-free overflow WARN (#1361).
 */

package org.ezkey.auth.config;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * Unit and log-capture tests for {@link RateLimitTelemetry} and the overflow path of the fail-IP
 * caches.
 *
 * @since 2026
 */
class RateLimitTelemetryTest {

  private ListAppender<ILoggingEvent> logAppender;
  private Logger telemetryLogger;
  private SimpleMeterRegistry meterRegistry;
  private AtomicLong clock;

  @BeforeEach
  void setUp() {
    telemetryLogger = (Logger) LoggerFactory.getLogger(RateLimitTelemetry.class);
    logAppender = new ListAppender<>();
    logAppender.start();
    telemetryLogger.addAppender(logAppender);
    meterRegistry = new SimpleMeterRegistry();
    clock = new AtomicLong(1_000L);
  }

  @AfterEach
  void tearDown() {
    telemetryLogger.detachAppender(logAppender);
  }

  @Test
  @DisplayName("Key kinds: IPv6 /64, IPv4 (mapped included), other; never the address itself")
  void keyKind_classifiesNormalizedKeys() {
    assertThat(RateLimitTelemetry.keyKind(RateLimitIpKey.normalize("2001:db8::1")))
        .isEqualTo("ipv6-64");
    assertThat(RateLimitTelemetry.keyKind(RateLimitIpKey.normalize("203.0.113.1")))
        .isEqualTo("ipv4");
    assertThat(RateLimitTelemetry.keyKind(RateLimitIpKey.normalize("::ffff:203.0.113.1")))
        .isEqualTo("ipv4");
    assertThat(RateLimitTelemetry.keyKind(RateLimitIpKey.normalize(null))).isEqualTo("other");
    assertThat(RateLimitTelemetry.keyKind(RateLimitIpKey.normalize("not-an-ip")))
        .isEqualTo("other");
  }

  @Test
  @DisplayName("Overflow counts every hit but warns at most once per minute")
  void overflow_countsEveryHit_warnsOncePerMinute() {
    RateLimitTelemetry telemetry = new RateLimitTelemetry(meterRegistry, clock::get);

    telemetry.overflow("pending", "fail-ip", 100_000);
    telemetry.overflow("respond", "fail-ip", 100_000);
    clock.addAndGet(Duration.ofSeconds(59).toNanos());
    telemetry.overflow("pending", "fail-ip", 100_000);
    assertThat(warnings()).hasSize(1);
    assertThat(warnings().get(0).getFormattedMessage()).doesNotContain("previous warning");

    clock.addAndGet(Duration.ofSeconds(1).toNanos());
    telemetry.overflow("pending", "fail-ip", 100_000);
    assertThat(warnings()).hasSize(2);
    assertThat(warnings().get(1).getFormattedMessage())
        .contains("2 overflow hits not logged since the previous warning");

    assertThat(overflowCount("pending", "fail-ip")).isEqualTo(3);
    assertThat(overflowCount("respond", "fail-ip")).isEqualTo(1);
  }

  @Test
  @DisplayName("Filling the fail-IP cache: overflow is counted, warned without any address")
  void cacheOverflow_isCountedAndWarnedWithoutAddress() {
    RateLimitProperties properties = new RateLimitProperties();
    properties.getRespond().setFailIpRequests(1);
    properties.getRespond().setFailIpWindowMinutes(1);
    RateLimitTelemetry telemetry = new RateLimitTelemetry(meterRegistry, clock::get);
    AuthRespondRateLimitService service =
        new AuthRespondRateLimitService(properties, telemetry, 1, 1);

    assertThat(service.tryConsumeFailIp("2001:db8:aa:1::1").allowed()).isTrue();
    assertThat(service.tryConsumeFailIp("2001:db8:aa:2::1").allowed())
        .as("first key past capacity shares the overflow bucket")
        .isTrue();
    assertThat(service.tryConsumeFailIp("2001:db8:aa:3::1").allowed())
        .as("the overflow bucket is shared, so it is not a free pass")
        .isFalse();
    service.refundFailIpAfterOwnership("2001:db8:aa:3::1");
    assertThat(service.tryConsumeFailIp("2001:db8:aa:4::1").allowed())
        .as("a refund for a non-resident key cannot refill the overflow bucket")
        .isFalse();

    assertThat(overflowCount("respond", "fail-ip")).isEqualTo(3);
    List<ILoggingEvent> warnings = warnings();
    assertThat(warnings).hasSize(1);
    String message = warnings.get(0).getFormattedMessage();
    assertThat(message).contains("respond fail-ip holds 1 resident keys");
    assertThat(message).doesNotContain("2001").doesNotContain("db8");
  }

  @Test
  @DisplayName("Without a registry the WARN still fires and nothing throws")
  void noRegistry_stillWarns() {
    RateLimitTelemetry telemetry = new RateLimitTelemetry(null, clock::get);
    telemetry.failIpCharged("pending", "2001:db8::", false);
    telemetry.overflow("pending", "enrollment", 50_000);
    assertThat(warnings()).hasSize(1);
  }

  private List<ILoggingEvent> warnings() {
    return logAppender.list.stream().filter(e -> e.getLevel() == Level.WARN).toList();
  }

  private double overflowCount(String endpoint, String cache) {
    return meterRegistry
        .counter(RateLimitTelemetry.OVERFLOW_METRIC, "endpoint", endpoint, "cache", cache)
        .count();
  }
}
