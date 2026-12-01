/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Service: AdminLoginDecoy
 * Description: Stateless pending decoy for admin logins refused before MFA (SEC-006, #1586 A).
 */

package org.ezkey.admin.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.ezkey.authattempt.domain.AuthAttemptWaitRequest;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.authattempt.service.WaitPacing;
import org.ezkey.util.Sleeper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Pending decoy returned to an admin login refused before MFA (unknown, inactive, pending
 * activation, tenant deactivated, no bound device).
 *
 * <p>The decoy takes its id from the auth-attempt sequence, its challenge code from the real
 * generator and its expiry from the real TTL rule. No row is written: the waiter secret seals the
 * expiry and the challenge code under an HMAC key that every replica shares ({@link
 * AdminLoginDecoyKey}, #1586 R8), so {@code passwordless-wait} and {@code passwordless-cancel}
 * recognise the decoy and end it like an attempt nobody answers: same wait window, same final
 * status, same checks on the waiter secret and the challenge code. A new login for the same
 * username supersedes the live decoy, as a new attempt replaces the live one of a real
 * administrator: the waiting client sees it expire at its next poll (#1586 R3).
 *
 * <p><b>Known limits</b> (recorded in {@code docs/SECURITY_POSTURE.md}): without a shared key the
 * key lives in one process, so a decoy issued by one replica answers 401 on another one and a
 * restart invalidates outstanding decoys; the decoy follows only the client's challenge flag, not a
 * stored per-admin challenge policy; a cancelled or live decoy is remembered in the memory of the
 * replica that saw the cancel or the login, until it expires, and past 10,000 usernames with a live
 * decoy a new name is not tracked, so it cannot be superseded. — Coordination
 *
 * @since 2026
 */
@Component
public class AdminLoginDecoy {

  private static final Logger logger = LoggerFactory.getLogger(AdminLoginDecoy.class);

  private static final String HMAC_ALGORITHM = "HmacSHA256";
  private static final int SECRET_BYTES = 32;
  private static final int SEALED_BYTES = Long.BYTES + Integer.BYTES;
  private static final int TAG_BYTES = SECRET_BYTES - SEALED_BYTES;
  private static final byte[] TAG_LABEL =
      "ezkey-admin-login-decoy/tag".getBytes(StandardCharsets.US_ASCII);
  private static final byte[] MASK_LABEL =
      "ezkey-admin-login-decoy/mask".getBytes(StandardCharsets.US_ASCII);
  private static final byte[] NAME_LABEL =
      "ezkey-admin-login-decoy/name".getBytes(StandardCharsets.US_ASCII);
  private static final long NANOS_PER_SECOND = 1_000_000_000L;
  private static final int MAX_LIVE_NAMES = 10_000;

  private final AuthAttemptService authAttemptService;
  private final AuthAttemptRepository authAttemptRepository;
  private final Clock clock;
  private final Sleeper sleeper;
  private final SecretKeySpec key;
  private final Map<Integer, OffsetDateTime> cancelledUntil = new ConcurrentHashMap<>();
  private final Map<String, Live> liveByName = new ConcurrentHashMap<>();

  /**
   * Creates the decoy.
   *
   * @param authAttemptService source of the challenge generator and the TTL rule
   * @param authAttemptRepository source of the auth-attempt id sequence
   * @param clock time source shared with the wait loop
   * @param sleeper pause between polls
   * @param decoyKey key that seals the waiter secret, shared by the replicas
   */
  public AdminLoginDecoy(
      AuthAttemptService authAttemptService,
      AuthAttemptRepository authAttemptRepository,
      Clock clock,
      Sleeper sleeper,
      AdminLoginDecoyKey decoyKey) {
    this.authAttemptService = authAttemptService;
    this.authAttemptRepository = authAttemptRepository;
    this.clock = clock;
    this.sleeper = sleeper;
    this.key = decoyKey.hmacKey();
  }

  /** How a decoy wait ends; mapped by the caller to the same exceptions as a real attempt. */
  public enum Outcome {
    /** The attempt reached its expiry (or was cancelled). */
    EXPIRED,
    /** The wait window closed before the expiry. */
    TIMED_OUT,
    /** The challenge code is wrong, missing or unexpected; the wait does not start. */
    CHALLENGE_MISMATCH
  }

  /**
   * A decoy as handed to the login client.
   *
   * @param authAttemptId id reserved from the auth-attempt sequence
   * @param challengeCode code from the real generator, or null without challenge
   * @param expiresAt expiry on the real TTL rule
   * @param ttlSeconds applied TTL, for the blocking wait window
   * @param waiterSecret sealed waiter secret, same encoding as a real one
   */
  public record Issued(
      Integer authAttemptId,
      Integer challengeCode,
      OffsetDateTime expiresAt,
      int ttlSeconds,
      String waiterSecret) {

    @Override
    public String toString() {
      return "Issued[authAttemptId="
          + authAttemptId
          + ", challengeCode=[PROTECTED], expiresAt="
          + expiresAt
          + ", waiterSecret=[PROTECTED]]";
    }
  }

  private record Live(Integer authAttemptId, OffsetDateTime expiresAt) {}

  private record Ticket(OffsetDateTime expiresAt, Integer challengeCode) {

    @Override
    public String toString() {
      return "Ticket[expiresAt=" + expiresAt + ", challengeCode=[PROTECTED]]";
    }
  }

  /**
   * Issues a decoy for a login refused before MFA, superseding the live decoy of the same username.
   *
   * @param username username from the login request
   * @param challengeRequested whether the client asked for a challenge code
   * @return the decoy to return to the client
   */
  public Issued issue(String username, boolean challengeRequested) {
    int authAttemptId = Math.toIntExact(authAttemptRepository.reserveNextAuthAttemptId());
    Integer challengeCode = challengeRequested ? authAttemptService.generateChallenge() : null;
    int ttlSeconds = authAttemptService.resolveAppliedTtlSeconds(null);
    OffsetDateTime expiresAt = OffsetDateTime.now(clock).plusSeconds(ttlSeconds);
    String waiterSecret = seal(authAttemptId, expiresAt, challengeCode);
    supersede(username, new Live(authAttemptId, expiresAt));
    return new Issued(authAttemptId, challengeCode, expiresAt, ttlSeconds, waiterSecret);
  }

  /**
   * Blocking login without challenge: waits like a new attempt that nobody answers.
   *
   * @param issued the decoy issued for this login
   * @return how the wait ended
   */
  public Outcome awaitUnanswered(Issued issued) {
    return awaitLikeAttempt(
        issued.authAttemptId(),
        issued.expiresAt(),
        AdminAuthAttemptWaitRequestFactory.forNewAttempt(issued.ttlSeconds()));
  }

  /**
   * {@code passwordless-wait} on an id with no stored attempt.
   *
   * @param authAttemptId id from the client
   * @param challengeCode challenge code from the client, or null
   * @param waiterSecret waiter secret from the client
   * @return how the decoy wait ended, or empty when the secret is not a decoy for this id (the
   *     caller then answers like an unknown attempt)
   */
  public Optional<Outcome> awaitIfDecoy(
      Integer authAttemptId, Integer challengeCode, String waiterSecret) {
    Optional<Ticket> ticket = open(authAttemptId, waiterSecret);
    if (ticket.isEmpty()) {
      return Optional.empty();
    }
    if (!Objects.equals(ticket.get().challengeCode(), challengeCode)) {
      return Optional.of(Outcome.CHALLENGE_MISMATCH);
    }
    OffsetDateTime expiresAt = ticket.get().expiresAt();
    return Optional.of(
        awaitLikeAttempt(
            authAttemptId,
            expiresAt,
            AdminAuthAttemptWaitRequestFactory.forExpiresAt(expiresAt, clock)));
  }

  /**
   * {@code passwordless-cancel} on an id with no stored attempt. A cancelled decoy ends any current
   * or later wait as expired, like a real cancelled attempt.
   *
   * @param authAttemptId id from the client
   * @param waiterSecret waiter secret from the client
   * @return true when the secret is a decoy for this id
   */
  public boolean cancelIfDecoy(Integer authAttemptId, String waiterSecret) {
    Optional<Ticket> ticket = open(authAttemptId, waiterSecret);
    if (ticket.isEmpty()) {
      return false;
    }
    purgeExpired();
    cancelledUntil.put(authAttemptId, ticket.get().expiresAt());
    return true;
  }

  private void supersede(String username, Live issued) {
    if (username == null) {
      return;
    }
    purgeExpired();
    String name =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(hmac(NAME_LABEL, username.getBytes(StandardCharsets.UTF_8)));
    if (liveByName.size() >= MAX_LIVE_NAMES && !liveByName.containsKey(name)) {
      return;
    }
    Live previous = liveByName.put(name, issued);
    if (previous != null) {
      cancelledUntil.put(previous.authAttemptId(), previous.expiresAt());
    }
  }

  private void purgeExpired() {
    OffsetDateTime now = OffsetDateTime.now(clock);
    cancelledUntil.values().removeIf(expiresAt -> expiresAt.isBefore(now));
    liveByName.values().removeIf(live -> live.expiresAt().isBefore(now));
  }

  private Outcome awaitLikeAttempt(
      Integer authAttemptId, OffsetDateTime expiresAt, AuthAttemptWaitRequest request) {
    long start = clock.millis();
    long deadline = start + request.getTimeout() * 1000L;
    long stopAt = WaitPacing.stopAt(deadline, expiresAt);
    while (true) {
      if (cancelledUntil.containsKey(authAttemptId)
          || OffsetDateTime.now(clock).isAfter(expiresAt)) {
        return Outcome.EXPIRED;
      }
      if (clock.millis() >= deadline) {
        return Outcome.TIMED_OUT;
      }
      long pause =
          WaitPacing.pauseMillis(start, request.getPolling() * 1000L, clock.millis(), stopAt);
      try {
        if (pause > 0) {
          sleeper.sleep(pause);
        }
      } catch (InterruptedException ie) {
        Thread.currentThread().interrupt();
        logger.warn("Wait operation for auth attempt {} was interrupted", authAttemptId);
        throw new RuntimeException("Wait operation interrupted", ie);
      }
    }
  }

  private String seal(int authAttemptId, OffsetDateTime expiresAt, Integer challengeCode) {
    long expiresNanos = toEpochNanos(expiresAt);
    int code = challengeCode != null ? challengeCode : 0;
    byte[] tag = tag(authAttemptId, expiresNanos, code);
    byte[] sealed = ByteBuffer.allocate(SEALED_BYTES).putLong(expiresNanos).putInt(code).array();
    xor(sealed, mask(authAttemptId, tag));
    byte[] secret = ByteBuffer.allocate(SECRET_BYTES).put(sealed).put(tag).array();
    return Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
  }

  private Optional<Ticket> open(Integer authAttemptId, String waiterSecret) {
    if (authAttemptId == null || waiterSecret == null || waiterSecret.isBlank()) {
      return Optional.empty();
    }
    byte[] secret;
    try {
      secret = Base64.getUrlDecoder().decode(waiterSecret.trim());
    } catch (IllegalArgumentException ex) {
      return Optional.empty();
    }
    if (secret.length != SECRET_BYTES) {
      return Optional.empty();
    }
    byte[] sealed = Arrays.copyOfRange(secret, 0, SEALED_BYTES);
    byte[] tag = Arrays.copyOfRange(secret, SEALED_BYTES, SECRET_BYTES);
    xor(sealed, mask(authAttemptId, tag));
    ByteBuffer plain = ByteBuffer.wrap(sealed);
    long expiresNanos = plain.getLong();
    int code = plain.getInt();
    if (!MessageDigest.isEqual(tag, tag(authAttemptId, expiresNanos, code))) {
      return Optional.empty();
    }
    OffsetDateTime expiresAt =
        OffsetDateTime.ofInstant(Instant.ofEpochSecond(0, expiresNanos), ZoneOffset.UTC);
    return Optional.of(new Ticket(expiresAt, code != 0 ? code : null));
  }

  private byte[] tag(int authAttemptId, long expiresNanos, int code) {
    byte[] message =
        ByteBuffer.allocate(Integer.BYTES + Long.BYTES + Integer.BYTES)
            .putInt(authAttemptId)
            .putLong(expiresNanos)
            .putInt(code)
            .array();
    return Arrays.copyOf(hmac(TAG_LABEL, message), TAG_BYTES);
  }

  private byte[] mask(int authAttemptId, byte[] tag) {
    byte[] message =
        ByteBuffer.allocate(Integer.BYTES + tag.length).putInt(authAttemptId).put(tag).array();
    return Arrays.copyOf(hmac(MASK_LABEL, message), SEALED_BYTES);
  }

  private byte[] hmac(byte[] label, byte[] message) {
    try {
      Mac mac = Mac.getInstance(HMAC_ALGORITHM);
      mac.init(key);
      mac.update(label);
      return mac.doFinal(message);
    } catch (GeneralSecurityException ex) {
      throw new IllegalStateException("HmacSHA256 unavailable", ex);
    }
  }

  private static void xor(byte[] target, byte[] mask) {
    for (int i = 0; i < target.length; i++) {
      target[i] ^= mask[i];
    }
  }

  private static long toEpochNanos(OffsetDateTime value) {
    Instant instant = value.toInstant();
    return instant.getEpochSecond() * NANOS_PER_SECOND + instant.getNano();
  }
}
