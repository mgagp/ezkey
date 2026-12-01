/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Component: AdminWaitLimiter
 * Description: Caps concurrent admin login waits, globally and per client IP (#1603).
 */

package org.ezkey.admin.security;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.ezkey.admin.config.AdminSecurityProperties;
import org.ezkey.admin.dto.request.AdminLoginRequestDto;
import org.ezkey.admin.exception.AdminWaitCapExceededException;
import org.ezkey.util.LogSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Caps the admin login waits running at once, globally and per client IP, without touching the
 * database.
 *
 * <p>A blocking {@code POST /login} and a {@code POST /passwordless-wait} each keep a request
 * thread for up to the attempt TTL (at most 300 s), for a real account and for the decoy of an
 * unknown one alike. The rate limits count requests per window, not requests in flight, so a burst
 * within budget could still park most of Tomcat's threads. This counter bounds that.
 *
 * <p>The decision uses only the request shape and the client IP, before any username or attempt
 * lookup, so a refusal looks the same for a decoy and a real account. Callers release the permit in
 * a {@code finally} (try-with-resources) so a timeout, a cancel or an exception frees the slot. The
 * counters are per process, like the rate-limit buckets: each replica caps its own threads.
 *
 * @since 2026
 */
@Component
public class AdminWaitLimiter {

  /** Seconds a refused client is told to wait; a slot frees as soon as any wait ends. */
  public static final int RETRY_AFTER_SECONDS = 5;

  /** Counter of refused waits, tagged with the limit that refused them. */
  static final String REFUSED_METRIC = "rate_limit.wait_cap_refused.total";

  private static final Logger logger = LoggerFactory.getLogger(AdminWaitLimiter.class);

  /** Permit for a request that does not wait: nothing to release. */
  private static final Permit NO_WAIT = () -> {};

  private final int maxConcurrentWaits;
  private final int maxConcurrentWaitsPerIp;
  private final MeterRegistry meterRegistry;
  private final AtomicInteger inFlight = new AtomicInteger();
  private final ConcurrentHashMap<String, AtomicInteger> inFlightByIp = new ConcurrentHashMap<>();

  /** A held wait slot; {@link #close()} releases it once. */
  @FunctionalInterface
  public interface Permit extends AutoCloseable {

    /** Releases the slot. Calling it again has no effect. */
    @Override
    void close();
  }

  /**
   * Creates the limiter.
   *
   * @param securityProperties source of {@code ezkey.security.admin.max-concurrent-waits} and
   *     {@code ezkey.security.admin.max-concurrent-waits-per-ip}
   * @param meterRegistry registry for the refusal counter
   */
  public AdminWaitLimiter(AdminSecurityProperties securityProperties, MeterRegistry meterRegistry) {
    this.maxConcurrentWaits = securityProperties.getMaxConcurrentWaits();
    this.maxConcurrentWaitsPerIp = securityProperties.getMaxConcurrentWaitsPerIp();
    this.meterRegistry = meterRegistry;
  }

  /**
   * Takes a slot when the login request asks for the blocking shape, which waits for the device.
   *
   * <p>Only the request flags count, never the account: a blocking request for a real account whose
   * enrollment requires a challenge ends pending, but still holds its slot until then.
   *
   * @param request the login request
   * @param clientIp resolved client IP
   * @return the permit to close when the request ends
   * @throws AdminWaitCapExceededException when a limit is reached
   */
  public Permit acquireForLogin(AdminLoginRequestDto request, String clientIp) {
    boolean blocking =
        !Boolean.TRUE.equals(request.challengeRequested())
            && !Boolean.TRUE.equals(request.nonBlocking());
    return blocking ? acquire(clientIp) : NO_WAIT;
  }

  /**
   * Takes a slot for a wait.
   *
   * @param clientIp resolved client IP
   * @return the permit to close when the wait ends
   * @throws AdminWaitCapExceededException when a limit is reached
   */
  public Permit acquire(String clientIp) {
    String key = clientIp != null ? clientIp : "unknown";
    if (!increment(inFlight, maxConcurrentWaits)) {
      refuse("global", key);
    }
    if (!incrementForIp(key)) {
      inFlight.decrementAndGet();
      refuse("ip", key);
    }
    AtomicBoolean released = new AtomicBoolean();
    return () -> {
      if (released.compareAndSet(false, true)) {
        decrementForIp(key);
        inFlight.decrementAndGet();
      }
    };
  }

  /**
   * Current number of waits holding a slot.
   *
   * @return the global in-flight count
   */
  public int inFlight() {
    return inFlight.get();
  }

  /**
   * Current number of waits holding a slot for one client IP.
   *
   * @param clientIp resolved client IP
   * @return the in-flight count for that IP
   */
  public int inFlight(String clientIp) {
    AtomicInteger count = inFlightByIp.get(clientIp);
    return count != null ? count.get() : 0;
  }

  private boolean incrementForIp(String key) {
    AtomicBoolean admitted = new AtomicBoolean();
    inFlightByIp.compute(
        key,
        (_, count) -> {
          AtomicInteger current = count != null ? count : new AtomicInteger();
          admitted.set(increment(current, maxConcurrentWaitsPerIp));
          return current.get() == 0 ? null : current;
        });
    return admitted.get();
  }

  private void decrementForIp(String key) {
    inFlightByIp.computeIfPresent(key, (_, count) -> count.decrementAndGet() <= 0 ? null : count);
  }

  /** Increments {@code count} unless it has reached {@code limit}; a limit below 1 is off. */
  private static boolean increment(AtomicInteger count, int limit) {
    if (limit < 1) {
      count.incrementAndGet();
      return true;
    }
    int current;
    do {
      current = count.get();
      if (current >= limit) {
        return false;
      }
    } while (!count.compareAndSet(current, current + 1));
    return true;
  }

  private void refuse(String limit, String clientIp) {
    logger.warn(
        "Concurrent wait cap reached ({} limit) for IP {}",
        limit,
        LogSanitizer.sanitizeForLog(clientIp));
    meterRegistry.counter(REFUSED_METRIC, "limit", limit).increment();
    throw new AdminWaitCapExceededException();
  }
}
