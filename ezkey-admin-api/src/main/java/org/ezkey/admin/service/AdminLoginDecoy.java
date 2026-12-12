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
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.ezkey.authattempt.domain.AuthAttemptWaitRequest;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.authattempt.service.WaitPacing;
import org.ezkey.config.HttpRequestBudgetProperties;
import org.ezkey.exception.auth.AuthAttemptPendingExistsException;
import org.ezkey.util.Sleeper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Pending decoy returned to an admin login refused before MFA (unknown, inactive, pending
 * activation, tenant deactivated, no bound device).
 *
 * <p>The decoy takes its id from the auth-attempt sequence, a challenge code (every sign-in has
 * one, #1648) from the real generator and its expiry from the real TTL rule. No row is written: the
 * waiter secret seals the expiry and the challenge code under an HMAC key that every replica shares
 * ({@link AdminLoginDecoyKey}, #1586 R8), so {@code passwordless-wait} and {@code
 * passwordless-cancel} recognise the decoy and end it like an attempt nobody answers: same wait
 * window, same final status, same checks on the waiter secret and the challenge code. Logins for
 * the same username coexist like real attempts (ADR-0021): up to the live-attempt cap, with
 * distinct codes, and a login at the cap gets the same 409 with {@code Retry-After} as a real
 * account.
 *
 * <p><b>Known limits</b> (recorded in {@code docs/SECURITY_POSTURE.md}): without a shared key the
 * key lives in one process, so a decoy issued by one replica answers 401 on another one and a
 * restart invalidates outstanding decoys; a cancelled or live decoy is remembered in the memory of
 * the replica that saw the cancel or the login, until it expires, and past 10,000 usernames with a
 * live decoy a new name is not tracked, so it is not capped. — Coordination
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
  private final HttpRequestBudgetProperties requestBudget;
  private final SecretKeySpec key;
  private final Map<Integer, OffsetDateTime> cancelledUntil = new ConcurrentHashMap<>();
  private final Map<String, List<Live>> liveByName = new ConcurrentHashMap<>();
  private final Map<Integer, String> nameById = new ConcurrentHashMap<>();

  /**
   * Creates the decoy.
   *
   * @param authAttemptService source of the challenge generator and the TTL rule
   * @param authAttemptRepository source of the auth-attempt id sequence
   * @param clock time source shared with the wait loop
   * @param sleeper pause between polls
   * @param decoyKey key that seals the waiter secret, shared by the replicas
   * @param requestBudget shared request budget, which caps each wait slice
   */
  public AdminLoginDecoy(
      AuthAttemptService authAttemptService,
      AuthAttemptRepository authAttemptRepository,
      Clock clock,
      Sleeper sleeper,
      AdminLoginDecoyKey decoyKey,
      HttpRequestBudgetProperties requestBudget) {
    this.requestBudget = requestBudget;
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
   * @param challengeCode code from the real generator
   * @param expiresAt expiry on the real TTL rule
   * @param waiterSecret sealed waiter secret, same encoding as a real one
   */
  public record Issued(
      Integer authAttemptId, Integer challengeCode, OffsetDateTime expiresAt, String waiterSecret) {

    @Override
    public String toString() {
      return "Issued[authAttemptId="
          + authAttemptId
          + ", challengeCode=[PROTECTED], expiresAt="
          + expiresAt
          + ", waiterSecret=[PROTECTED]]";
    }
  }

  /** One live decoy of a username. The id is bound after the slot is claimed. */
  private static final class Live {

    private final OffsetDateTime expiresAt;
    private final Integer challengeCode;
    private Integer authAttemptId;

    private Live(OffsetDateTime expiresAt, Integer challengeCode) {
      this.expiresAt = expiresAt;
      this.challengeCode = challengeCode;
    }

    @Override
    public String toString() {
      return "Live[authAttemptId="
          + authAttemptId
          + ", expiresAt="
          + expiresAt
          + ", challengeCode=[PROTECTED]]";
    }
  }

  private record Ticket(OffsetDateTime expiresAt, Integer challengeCode) {

    @Override
    public String toString() {
      return "Ticket[expiresAt=" + expiresAt + ", challengeCode=[PROTECTED]]";
    }
  }

  /**
   * Issues a decoy for a login refused before MFA, mirroring a real create: decoys of one username
   * coexist up to the live-attempt cap, with distinct codes, and a create at the cap is refused
   * with the same 409 and {@code Retry-After}.
   *
   * @param username username from the login request
   * @return the decoy to return to the client
   */
  public Issued issue(String username) {
    String name = username == null ? null : nameKey(username);
    OffsetDateTime expiresAt =
        OffsetDateTime.now(clock).plusSeconds(authAttemptService.resolveAppliedTtlSeconds(null));
    // Same order as a real create: the cap is checked before an id is drawn, so a refused create
    // consumes no id, on either path. The slot is claimed in the same step as the check, as the
    // create lock does for a real attempt.
    Live slot = claim(name, expiresAt);
    int authAttemptId;
    try {
      authAttemptId = Math.toIntExact(authAttemptRepository.reserveNextAuthAttemptId());
    } catch (RuntimeException ex) { // CHECKSTYLE IGNORE IllegalCatch
      drop(name, slot);
      throw ex;
    }
    bind(name, slot, authAttemptId);
    String waiterSecret = seal(authAttemptId, expiresAt, slot.challengeCode);
    return new Issued(authAttemptId, slot.challengeCode, expiresAt, waiterSecret);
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
            AdminAuthAttemptWaitRequestFactory.forExpiresAt(
                expiresAt, clock, requestBudget.maxWaitSeconds())));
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
    release(authAttemptId);
    return true;
  }

  private String nameKey(String username) {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(hmac(NAME_LABEL, username.getBytes(StandardCharsets.UTF_8)));
  }

  /**
   * Refuses at the cap, like a real create, or claims a slot with a code no live decoy of the
   * username holds.
   *
   * @param name keyed username, or null when the login carries none
   * @param expiresAt expiry of the decoy
   * @return the claimed slot
   * @throws AuthAttemptPendingExistsException when the username already holds the cap
   */
  private synchronized Live claim(String name, OffsetDateTime expiresAt) {
    purgeExpired();
    List<Live> live = name == null ? List.of() : liveByName.getOrDefault(name, List.of());
    if (live.size() >= authAttemptService.maxLivePerEnrollment()) {
      OffsetDateTime now = OffsetDateTime.now(clock);
      long retryAfter = Long.MAX_VALUE;
      for (Live l : live) {
        retryAfter = Math.min(retryAfter, Duration.between(now, l.expiresAt).getSeconds());
      }
      throw new AuthAttemptPendingExistsException(retryAfter);
    }
    Set<Integer> codes = new HashSet<>();
    for (Live l : live) {
      codes.add(l.challengeCode);
    }
    Live slot = new Live(expiresAt, authAttemptService.generateChallengeDistinctFrom(codes));
    if (name != null && (liveByName.size() < MAX_LIVE_NAMES || liveByName.containsKey(name))) {
      liveByName.computeIfAbsent(name, _ -> new ArrayList<>()).add(slot);
    }
    return slot;
  }

  private synchronized void bind(String name, Live slot, Integer authAttemptId) {
    slot.authAttemptId = authAttemptId;
    // Only a tracked slot is indexed: purgeExpired cannot reach the others.
    if (name != null && liveByName.getOrDefault(name, List.of()).contains(slot)) {
      nameById.put(authAttemptId, name);
    }
  }

  private synchronized void drop(String name, Live slot) {
    List<Live> live = name == null ? null : liveByName.get(name);
    if (live != null) {
      live.remove(slot);
      if (live.isEmpty()) {
        liveByName.remove(name);
      }
    }
  }

  /** A cancelled decoy frees its slot, as a cancelled real attempt does. */
  private synchronized void release(Integer authAttemptId) {
    String name = nameById.remove(authAttemptId);
    List<Live> live = name == null ? null : liveByName.get(name);
    if (live != null) {
      live.removeIf(l -> authAttemptId.equals(l.authAttemptId));
      if (live.isEmpty()) {
        liveByName.remove(name);
      }
    }
  }

  private synchronized void purgeExpired() {
    OffsetDateTime now = OffsetDateTime.now(clock);
    cancelledUntil.values().removeIf(expiresAt -> expiresAt.isBefore(now));
    liveByName
        .values()
        .forEach(lives ->
            lives.removeIf(l -> {
              boolean expired = l.expiresAt.isBefore(now);
              if (expired && l.authAttemptId != null) {
                nameById.remove(l.authAttemptId);
              }
              return expired;
            }));
    liveByName.values().removeIf(List::isEmpty);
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
