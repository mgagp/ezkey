/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Class: RateLimitTelemetry
 * Description: Counters and a rate-limited WARN for fail-IP keys and cache overflow (#1361).
 */

package org.ezkey.auth.config;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Evidence for calibrating the pending and respond fail-IP ceilings (#1361).
 *
 * <p>Three counters, tagged by endpoint family, never by address:
 *
 * <ul>
 *   <li>{@value #FAIL_IP_CHARGED_METRIC} ({@code endpoint}, {@code key}): every fail-IP charge;
 *       {@code key=ipv6-64} means the client was grouped by its IPv6 /64, {@code key=ipv4} covers
 *       IPv4 and IPv4-mapped IPv6, {@code key=other} covers unknown or unparsable addresses.
 *   <li>{@value #FAIL_IP_REJECTED_METRIC} (same tags): fail-IP charges refused with 429.
 *   <li>{@value #OVERFLOW_METRIC} ({@code endpoint}, {@code cache}): a new key was served the
 *       shared overflow bucket because its cache held its maximum of resident keys.
 * </ul>
 *
 * <p>An overflow also logs one WARN at most per minute for the whole process. The message names the
 * endpoint family and the cache bound only: no client address, no key, no secret.
 *
 * @author Ezkey contributors
 * @since 2026
 */
public final class RateLimitTelemetry {

  /** Fail-IP charges on pending and respond. */
  static final String FAIL_IP_CHARGED_METRIC = "ezkey.rate_limit.fail_ip.charged";

  /** Fail-IP charges refused with 429. */
  static final String FAIL_IP_REJECTED_METRIC = "ezkey.rate_limit.fail_ip.rejected";

  /** New keys served the shared overflow bucket. */
  static final String OVERFLOW_METRIC = "ezkey.rate_limit.cache.overflow";

  /** Minimum interval between two overflow WARN lines. */
  static final Duration WARN_INTERVAL = Duration.ofMinutes(1);

  private static final Logger LOG = LoggerFactory.getLogger(RateLimitTelemetry.class);

  private final MeterRegistry meterRegistry;

  private final LongSupplier nanoClock;

  private final AtomicLong lastWarnNanos;

  private final AtomicLong suppressedSinceWarn = new AtomicLong();

  /**
   * Creates telemetry backed by an optional registry.
   *
   * @param meterRegistry Micrometer registry; null keeps the WARN and skips counters
   */
  public RateLimitTelemetry(MeterRegistry meterRegistry) {
    this(meterRegistry, System::nanoTime);
  }

  /**
   * Creates telemetry with an explicit monotonic clock (tests of the WARN interval).
   *
   * @param meterRegistry Micrometer registry; null keeps the WARN and skips counters
   * @param nanoClock monotonic nanosecond clock
   */
  RateLimitTelemetry(MeterRegistry meterRegistry, LongSupplier nanoClock) {
    this.meterRegistry = meterRegistry;
    this.nanoClock = nanoClock;
    this.lastWarnNanos = new AtomicLong(nanoClock.getAsLong() - WARN_INTERVAL.toNanos());
  }

  /**
   * Telemetry without counters (unit tests and code paths built without a registry).
   *
   * @return telemetry that only logs the overflow WARN
   */
  static RateLimitTelemetry noCounters() {
    return new RateLimitTelemetry(null);
  }

  /**
   * Records one fail-IP charge and whether it was refused.
   *
   * @param endpoint endpoint family ({@code pending} or {@code respond})
   * @param normalizedKey output of {@link RateLimitIpKey#normalize(String)}
   * @param allowed whether the charge was accepted
   */
  void failIpCharged(String endpoint, String normalizedKey, boolean allowed) {
    if (meterRegistry == null) {
      return;
    }
    String keyKind = keyKind(normalizedKey);
    meterRegistry.counter(FAIL_IP_CHARGED_METRIC, "endpoint", endpoint, "key", keyKind).increment();
    if (!allowed) {
      meterRegistry
          .counter(FAIL_IP_REJECTED_METRIC, "endpoint", endpoint, "key", keyKind)
          .increment();
    }
  }

  /**
   * Records that a new key was served the shared overflow bucket.
   *
   * @param endpoint endpoint family ({@code pending} or {@code respond})
   * @param cache cache name ({@code fail-ip}, {@code enrollment} or {@code auth-attempt-id})
   * @param maxEntries resident-key bound of that cache
   */
  void overflow(String endpoint, String cache, int maxEntries) {
    if (meterRegistry != null) {
      meterRegistry.counter(OVERFLOW_METRIC, "endpoint", endpoint, "cache", cache).increment();
    }
    long now = nanoClock.getAsLong();
    long last = lastWarnNanos.get();
    boolean due = now - last >= WARN_INTERVAL.toNanos();
    if (!due || !lastWarnNanos.compareAndSet(last, now)) {
      suppressedSinceWarn.incrementAndGet();
      return;
    }
    long suppressed = suppressedSinceWarn.getAndSet(0);
    if (suppressed == 0) {
      LOG.warn(
          "Rate-limit cache full: {} {} holds {} resident keys, new keys share one overflow bucket"
              + " (next warning in 1 min at most)",
          endpoint,
          cache,
          maxEntries);
      return;
    }
    LOG.warn(
        "Rate-limit cache full: {} {} holds {} resident keys, new keys share one overflow bucket"
            + " ({} overflow hits not logged since the previous warning; next warning in 1 min at"
            + " most)",
        endpoint,
        cache,
        maxEntries,
        suppressed);
  }

  /**
   * Classifies a normalized key without exposing it.
   *
   * @param normalizedKey output of {@link RateLimitIpKey#normalize(String)}
   * @return {@code ipv6-64}, {@code ipv4} or {@code other}
   */
  static String keyKind(String normalizedKey) {
    if (normalizedKey == null) {
      return "other";
    }
    if (normalizedKey.indexOf(':') >= 0) {
      return "ipv6-64";
    }
    if (normalizedKey.indexOf('.') >= 0) {
      return "ipv4";
    }
    return "other";
  }
}
