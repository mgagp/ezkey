/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Service: EzkeyAuthAttemptService
 * Description: JPA-based service for authorization attempt business logic.
 */

package org.ezkey.authattempt.service;

import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import org.ezkey.audit.util.ClientContext;
import org.ezkey.authattempt.domain.AuthAttemptCreateRequest;
import org.ezkey.authattempt.domain.AuthAttemptCreateResponse;
import org.ezkey.authattempt.domain.AuthAttemptDashboard24hStats;
import org.ezkey.authattempt.domain.AuthAttemptPendingRequest;
import org.ezkey.authattempt.domain.AuthAttemptPendingResponse;
import org.ezkey.authattempt.domain.AuthAttemptRespondRequest;
import org.ezkey.authattempt.domain.AuthAttemptRespondResponse;
import org.ezkey.authattempt.domain.AuthAttemptStatus;
import org.ezkey.authattempt.domain.AuthAttemptWaitRequest;
import org.ezkey.authattempt.domain.AuthAttemptWaitResponse;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.config.EzkeyCoreProperties;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.exception.EnrollmentInactiveException;
import org.ezkey.exception.NoPendingAuthAttemptException;
import org.ezkey.exception.ResourceNotFoundException;
import org.ezkey.exception.auth.AuthAttemptCreateValidationException;
import org.ezkey.exception.auth.AuthAttemptCreationCooldownException;
import org.ezkey.exception.auth.AuthAttemptPendingExistsException;
import org.ezkey.exception.auth.AuthAttemptStateConflictException;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.signature.SignatureService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Core service for managing authentication attempts in the Ezkey MFA system.
 *
 * <p>This service acts as the main coordinator for authentication attempt operations, delegating
 * complex business logic to specialized services while maintaining a unified public API. It
 * implements the mobile-first authentication model where devices poll for pending requests and
 * submit cryptographically signed responses.
 *
 * <p><b>Architecture:</b> This service uses a delegation pattern to specialized services:
 *
 * <ul>
 *   <li><b>AuthAttemptPendingService:</b> Handles pending authentication request processing
 *   <li><b>AuthAttemptRespondService:</b> Processes authentication responses from mobile devices
 *   <li><b>AuthAttemptWaitService:</b> Manages polling and wait operations
 * </ul>
 *
 * <p><b>Authentication Flow Support:</b>
 *
 * <ul>
 *   <li><b>Admin Flow:</b> Creates authentication attempts via Admin API for web applications
 *   <li><b>Mobile Flow:</b> Processes pending requests and responses via Auth API for mobile
 *       devices
 *   <li><b>Wait Flow:</b> Provides synchronous polling for web applications awaiting authentication
 * </ul>
 *
 * <p><b>Security Features:</b>
 *
 * <ul>
 *   <li><b>Cryptographic Validation:</b> Verifies device and integration signatures using Ed25519
 *   <li><b>Enrollment Proof Tokens:</b> Prevents enumeration attacks through secure token-based
 *       identification
 *   <li><b>Device proof token uniqueness (on claim):</b> Once a pending attempt is claimed, the
 *       device proof token is stored and must not be reused across attempts; empty polls do not
 *       persist the token (see {@link AuthAttemptPendingService})
 *   <li><b>Challenge-Based Security:</b> Implements configurable numeric challenges for additional
 *       verification
 * </ul>
 *
 * <p><b>Transaction Management:</b> This service uses Spring's declarative transaction management
 * with appropriate propagation settings. Specialized services handle their own transaction
 * boundaries as needed.
 *
 * <p><b>Integration Points:</b>
 *
 * <ul>
 *   <li><b>AuthAttemptRepository:</b> Data persistence layer for authentication attempts
 *   <li><b>EnrollmentRepository:</b> Enrollment data access for validation and device management
 *   <li><b>SignatureService:</b> Cryptographic operations for signature validation
 *   <li><b>Specialized Services:</b> Delegated business logic for specific operations
 * </ul>
 *
 * <p><b>Error Handling:</b> Implements comprehensive error handling with secure error messages to
 * prevent information leakage while providing detailed logging for debugging and monitoring
 * purposes.
 *
 * <p><b>Performance Considerations:</b>
 *
 * <ul>
 *   <li><b>Read-Once Guarantee:</b> Authentication attempts can only be read once to prevent replay
 *       attacks
 *   <li><b>Efficient Polling:</b> Optimized database queries for pending request checking
 *   <li><b>Timeout Management:</b> Configurable timeouts prevent resource exhaustion
 *   <li><b>Service Separation:</b> Specialized services allow for targeted optimization
 * </ul>
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 * @see AuthAttempt
 * @see AuthAttemptCreateRequest
 * @see AuthAttemptPendingRequest
 * @see AuthAttemptRespondRequest
 * @see AuthAttemptWaitRequest
 * @see Enrollment
 * @see SignatureService
 * @see AuthAttemptPendingService
 * @see AuthAttemptRespondService
 * @see AuthAttemptWaitService
 */
@Service
public class AuthAttemptService {

  private final SecureRandom codeRandom = new SecureRandom();

  private static final Logger logger = LoggerFactory.getLogger(AuthAttemptService.class);

  /** Minimum accepted per-request {@code ttlSeconds} (#895). Below this → 400. */
  static final int REQUEST_TTL_MIN_SECONDS = 15;

  /** Hard ceiling for per-request {@code ttlSeconds} (#895). Above this → clamped. */
  static final int REQUEST_TTL_MAX_SECONDS = 120;

  /**
   * Device-signed outcomes that arm the creation cooldown on every integration. {@code EXPIRED} is
   * omitted: cancel and timeout must not let an unauthenticated caller suspend the user.
   */
  private static final List<AuthAttemptStatus> COOLDOWN_STATUSES =
      List.of(AuthAttemptStatus.REJECTED, AuthAttemptStatus.INVALID);

  private static final List<AuthAttemptStatus> OPENABLE_STATUSES =
      List.of(AuthAttemptStatus.PENDING, AuthAttemptStatus.READ);

  private final AuthAttemptRepository authAttemptRepository;
  private final EnrollmentRepository enrollmentRepository;
  private final SignatureService signatureService;
  private final EzkeyCoreProperties ezkeyCoreProperties;

  // Specialized services for specific operations
  private final AuthAttemptPendingService pendingService;
  private final AuthAttemptRespondService respondService;
  private final AuthAttemptWaitService waitService;
  private final AuthAttemptCreateLock createLock;
  private final Clock clock;

  @PersistenceContext private EntityManager entityManager; // Mandatory for unit tests

  /**
   * Constructs the authentication attempt service with required dependencies.
   *
   * @param authAttemptRepository the JPA repository for authentication attempts
   * @param enrollmentRepository the JPA repository for enrollments
   * @param signatureService the signature service for cryptographic operations
   * @param ezkeyCoreProperties the ezkey core configuration properties
   * @param pendingService the specialized service for pending operations
   * @param respondService the specialized service for respond operations
   * @param waitService the specialized service for wait operations
   * @param createLock serializes creates for one enrollment
   * @param clock clock used for cooldown, remaining TTL, and the new attempt timestamps
   */
  public AuthAttemptService(
      AuthAttemptRepository authAttemptRepository,
      EnrollmentRepository enrollmentRepository,
      SignatureService signatureService,
      EzkeyCoreProperties ezkeyCoreProperties,
      AuthAttemptPendingService pendingService,
      AuthAttemptRespondService respondService,
      AuthAttemptWaitService waitService,
      AuthAttemptCreateLock createLock,
      Clock clock) {
    this.authAttemptRepository = authAttemptRepository;
    this.enrollmentRepository = enrollmentRepository;
    this.signatureService = signatureService;
    this.ezkeyCoreProperties = ezkeyCoreProperties;
    this.pendingService = pendingService;
    this.respondService = respondService;
    this.waitService = waitService;
    this.createLock = createLock;
    this.clock = clock;
  }

  /**
   * Clamps a configured default TTL above the hard ceiling at startup (#895 Patrick M2).
   *
   * <p>Property validation still allows {@code 30–600}; applied create TTL is always {@code
   * min(request|default, 120)}. When the configured default exceeds 120, it is reduced to 120 with
   * a WARN so operators notice the effective ceiling.
   */
  @PostConstruct
  void clampConfiguredDefaultTtlIfAboveHardCeiling() {
    int configured = ezkeyCoreProperties.getAuthAttempt().getTtlSeconds();
    if (configured > REQUEST_TTL_MAX_SECONDS) {
      logger.warn(
          "ezkey.core.auth-attempt.ttl-seconds={} exceeds hard ceiling {}; clamping default to {}",
          configured,
          REQUEST_TTL_MAX_SECONDS,
          REQUEST_TTL_MAX_SECONDS);
      ezkeyCoreProperties.getAuthAttempt().setTtlSeconds(REQUEST_TTL_MAX_SECONDS);
    }
  }

  /**
   * Retrieves an authentication attempt by its ID.
   *
   * <p><b>Tenant scope:</b> unscoped. Loads by primary key whatever the tenant. The caller must
   * authorize first (see {@code ezkey-core/AGENTS.md}, tenant scope of service loaders).
   *
   * @param id the authentication attempt ID
   * @return the authentication attempt entity
   * @throws ResourceNotFoundException if the authentication attempt is not found
   */
  @Transactional(readOnly = true)
  public AuthAttempt getById(Integer id) {
    return authAttemptRepository
        .findById(id)
        .orElseThrow(() -> new ResourceNotFoundException("Authentication attempt", id));
  }

  /**
   * Retrieves all authentication attempts.
   *
   * <p><b>Tenant scope:</b> unscoped. Returns rows of every tenant. No production HTTP caller; do
   * not expose without a principal-scoped query (see {@code ezkey-core/AGENTS.md}).
   *
   * @return list of all authentication attempts
   */
  @Transactional(readOnly = true)
  public List<AuthAttempt> getAll() {
    return authAttemptRepository.findAll();
  }

  /**
   * Searches authentication attempts with optional filters and pagination.
   *
   * <p>This method supports multi-criteria search for administrative and operational purposes. All
   * filter parameters are optional - if null, they are ignored in the query. Results are ordered by
   * creation date descending (newest first) for operational relevance.
   *
   * <p><b>Tenant Scoping:</b> If tenantId is provided (non-null), results are filtered to only
   * include auth attempts whose enrollment's integration belongs to that tenant. This enables
   * tenant isolation for TenantAdmins while allowing GlobalAdmins to see all auth attempts (by
   * passing null).
   *
   * <p><b>Use Case:</b> Security operators monitoring authentication attempts, forensic analysis,
   * and compliance reporting.
   *
   * @param status optional authentication attempt status filter
   * @param enrollmentId optional enrollment ID filter
   * @param integrationId optional integration ID filter
   * @param createdAfter optional start of date range filter
   * @param createdBefore optional end of date range filter
   * @param tenantId optional tenant ID filter for tenant scoping (null = all tenants, for
   *     GlobalAdmin)
   * @param pageable pagination parameters
   * @return page of authentication attempts matching criteria
   */
  @Transactional(readOnly = true)
  public Page<AuthAttempt> findByFilters(
      AuthAttemptStatus status,
      Integer enrollmentId,
      Integer integrationId,
      OffsetDateTime createdAfter,
      OffsetDateTime createdBefore,
      Integer tenantId,
      Pageable pageable) {

    Specification<AuthAttempt> spec =
        (root, query, cb) -> {
          Predicate predicate =
              buildAuthAttemptFilterPredicate(
                  root,
                  query,
                  cb,
                  status,
                  enrollmentId,
                  integrationId,
                  createdAfter,
                  createdBefore,
                  tenantId);
          if (pageable.getSort().isUnsorted()) {
            query.orderBy(cb.desc(root.get("createdAt")));
          }
          return predicate;
        };

    return authAttemptRepository.findAll(spec, pageable);
  }

  /**
   * Aggregates auth attempt row counts by status for a dashboard view (e.g. last 24 hours).
   *
   * <p>Uses a single grouped query with the same tenant and time filters as {@link #findByFilters}.
   * Percentages are derived in {@link AuthAttemptDashboard24hStats}.
   *
   * @param createdAfter inclusive lower bound on {@code createdAt} (typically now minus 24 hours)
   * @param tenantId optional tenant scope; null means all tenants (Global Admin)
   * @return counts and terminal-outcome rates for the scope
   */
  @Transactional(readOnly = true)
  public AuthAttemptDashboard24hStats aggregateDashboard24h(
      OffsetDateTime createdAfter, Integer tenantId) {
    CriteriaBuilder cb = entityManager.getCriteriaBuilder();
    CriteriaQuery<Tuple> cq = cb.createTupleQuery();
    Root<AuthAttempt> root = cq.from(AuthAttempt.class);
    cq.select(cb.tuple(root.get("authAttemptStatus"), cb.count(root)));
    cq.where(
        buildAuthAttemptFilterPredicate(
            root, cq, cb, null, null, null, createdAfter, null, tenantId));
    cq.groupBy(root.get("authAttemptStatus"));
    List<Tuple> tuples = entityManager.createQuery(cq).getResultList();

    Map<AuthAttemptStatus, Long> counts = new EnumMap<>(AuthAttemptStatus.class);
    for (AuthAttemptStatus s : AuthAttemptStatus.values()) {
      counts.put(s, 0L);
    }
    for (Tuple tuple : tuples) {
      AuthAttemptStatus status = (AuthAttemptStatus) tuple.get(0);
      long cnt = (Long) tuple.get(1);
      counts.put(status, cnt);
    }
    return AuthAttemptDashboard24hStats.fromStatusCounts(counts);
  }

  private Predicate buildAuthAttemptFilterPredicate(
      Root<AuthAttempt> root,
      CriteriaQuery<?> query,
      CriteriaBuilder cb,
      AuthAttemptStatus status,
      Integer enrollmentId,
      Integer integrationId,
      OffsetDateTime createdAfter,
      OffsetDateTime createdBefore,
      Integer tenantId) {

    List<Predicate> predicates = new ArrayList<>();

    if (status != null) {
      predicates.add(cb.equal(root.get("authAttemptStatus"), status));
    }

    if (enrollmentId != null) {
      predicates.add(cb.equal(root.get("enrollmentId"), enrollmentId));
    }

    if (integrationId != null) {
      var subquery = query.subquery(Integer.class);
      var enrollmentRoot = subquery.from(Enrollment.class);
      subquery.select(enrollmentRoot.get("enrollmentId"));
      subquery.where(cb.equal(enrollmentRoot.get("integrationId"), integrationId));

      predicates.add(root.get("enrollmentId").in(subquery));
    }

    if (createdAfter != null) {
      predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), createdAfter));
    }

    if (createdBefore != null) {
      predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), createdBefore));
    }

    if (tenantId != null) {
      var integrationSubquery = query.subquery(Integer.class);
      var integrationRoot = integrationSubquery.from(Integration.class);
      integrationSubquery.select(integrationRoot.get("id"));
      integrationSubquery.where(cb.equal(integrationRoot.get("tenant").get("tenantId"), tenantId));

      var enrollmentSubquery = query.subquery(Integer.class);
      var enrollmentRoot = enrollmentSubquery.from(Enrollment.class);
      enrollmentSubquery.select(enrollmentRoot.get("enrollmentId"));
      enrollmentSubquery.where(enrollmentRoot.get("integrationId").in(integrationSubquery));

      predicates.add(root.get("enrollmentId").in(enrollmentSubquery));
    }

    return cb.and(predicates.toArray(new Predicate[0]));
  }

  /**
   * Creates a new authentication attempt. TTL from {@code ezkey.core.auth-attempt.ttl-seconds}.
   *
   * @param authRequest the creation request
   * @return the create response
   * @throws AuthAttemptCreateValidationException if enrollment resolution fails
   */
  @Transactional
  public AuthAttemptCreateResponse create(AuthAttemptCreateRequest authRequest) {
    // Find the enrollment
    Enrollment enrollment =
        enrollmentRepository
            .findById(authRequest.getEnrollmentId())
            .orElseThrow(() ->
                new AuthAttemptCreateValidationException(
                    "Enrollment not found for ID: " + authRequest.getEnrollmentId()));

    // Security gate: reject auth attempts for inactive or non-verified enrollments.
    // This covers enrollments that have been administratively deactivated or revoked.
    // Logged at WARN because an Integration API caller using a known enrollmentId against a revoked
    // enrollment is a security-relevant event (stale integration or suspicious probe).
    if (!Boolean.TRUE.equals(enrollment.getActive())) {
      logger.warn(
          "Auth attempt creation rejected: enrollment {} is not active (status={})",
          authRequest.getEnrollmentId(),
          enrollment.getStatus());
      throw new EnrollmentInactiveException(
          "Enrollment is not active for authentication. Enrollment ID: "
              + authRequest.getEnrollmentId());
    }
    if (!EnrollmentStatus.VERIFIED.equals(enrollment.getStatus())) {
      logger.warn(
          "Auth attempt creation rejected: enrollment {} is not in VERIFIED status (status={})",
          authRequest.getEnrollmentId(),
          enrollment.getStatus());
      throw new EnrollmentInactiveException(
          "Enrollment is not in VERIFIED status. Current status: "
              + enrollment.getStatus()
              + ". Enrollment ID: "
              + authRequest.getEnrollmentId());
    }

    createLock.lockEnrollment(enrollment.getEnrollmentId());
    OffsetDateTime now = OffsetDateTime.now(clock);
    assertCooldownAllows(enrollment, now);

    List<AuthAttempt> existingAttempts =
        authAttemptRepository.findByEnrollmentIdAndStatusIn(
            authRequest.getEnrollmentId(),
            List.of(AuthAttemptStatus.PENDING, AuthAttemptStatus.READ));
    List<AuthAttempt> liveAttempts = new ArrayList<>();
    List<AuthAttempt> staleAttempts = new ArrayList<>();
    for (AuthAttempt existing : existingAttempts) {
      if (existing.getExpiresAt() != null && existing.getExpiresAt().isAfter(now)) {
        liveAttempts.add(existing);
      } else {
        staleAttempts.add(existing);
      }
    }

    // Attempts coexist (ADR-0021): a create never ends another attempt. A stale row (past its
    // expiry, still marked open) is closed for tidiness; live rows are counted against the cap.
    if (!staleAttempts.isEmpty()) {
      List<Integer> staleIds = staleAttempts.stream().map(AuthAttempt::getAuthAttemptId).toList();
      authAttemptRepository.updateStatusForMultipleAttempts(
          staleIds, AuthAttemptStatus.EXPIRED, OPENABLE_STATUSES);
    }
    int cap = ezkeyCoreProperties.getAuthAttempt().getMaxLivePerEnrollment();
    if (liveAttempts.size() >= cap) {
      // Retry-After: the earliest moment a slot frees (the soonest expiry among live attempts).
      long retryAfterSeconds = Long.MAX_VALUE;
      for (AuthAttempt live : liveAttempts) {
        retryAfterSeconds =
            Math.min(retryAfterSeconds, Duration.between(now, live.getExpiresAt()).getSeconds());
      }
      logger.info(
          "Auth attempt create refused: enrollment {} holds the maximum of {} live attempts",
          authRequest.getEnrollmentId(),
          cap);
      throw new AuthAttemptPendingExistsException(retryAfterSeconds);
    }
    Set<Integer> liveCodes = new HashSet<>();
    for (AuthAttempt live : liveAttempts) {
      liveCodes.add(live.getAuthAttemptChallenge());
    }
    // Create the authorization attempt
    AuthAttempt authAttempt = new AuthAttempt();

    authAttempt.setEnrollmentId(enrollment.getEnrollmentId());
    authAttempt.setAuthAttemptStatus(AuthAttemptStatus.PENDING);

    // Every attempt carries a code (#1646, ADR-0021)
    authAttempt.setAuthAttemptChallenge(generateChallengeDistinctFrom(liveCodes));
    logger.debug("Generated challenge code for enrollment {}", authRequest.getEnrollmentId());
    authAttempt.setAuthAttemptProofToken(signatureService.generateProofToken());

    authAttempt.setWaiterSecretHash(authRequest.getWaiterSecretHash());

    // Every attempt gets a selector (#1892): only its hash is stored, the plaintext is returned
    // once. The Admin API never shows it, so an admin attempt can never be scanned.
    String selector = AuthAttemptSelector.generate(codeRandom);
    authAttempt.setAuthAttemptSelectorHash(AuthAttemptSelector.hash(selector));
    authAttempt.setAuthAttemptKnownBrowser(authRequest.isKnownBrowser());

    int ttlSeconds = resolveAppliedTtlSeconds(authRequest.getTtlSeconds());
    authAttempt.setCreatedAt(now);
    authAttempt.setExpiresAt(now.plusSeconds(ttlSeconds));

    // Save the authorization attempt
    AuthAttempt savedAuthAttempt = authAttemptRepository.save(authAttempt);

    // Create response — build the response
    AuthAttemptCreateResponse response = new AuthAttemptCreateResponse();
    response.setAuthAttemptId(savedAuthAttempt.getAuthAttemptId());
    response.setAuthAttemptChallenge(
        savedAuthAttempt.getAuthAttemptChallenge()); // Include challenge if generated
    response.setCreatedAt(savedAuthAttempt.getCreatedAt()); // Required for FK to partitioned table
    response.setTimeoutSeconds(ttlSeconds); // Applied TTL (request clamp or server default)
    response.setExpiresAt(savedAuthAttempt.getExpiresAt()); // Absolute expiration timestamp
    response.setAuthAttemptSelector(selector);
    response.setDevicePublicKeyHash(enrollment.getDevicePublicKeyHash());

    return response;
  }

  /**
   * Refuses creation while a recent run of device-signed attempts is still cooling down.
   *
   * <p>Only {@code REJECTED} and {@code INVALID} count, on every integration. Cancel and timeout
   * write {@code EXPIRED} and only from {@code PENDING} or {@code READ}, so those rows never carry
   * a counted status and never raise the enrollment alert. The window uses {@code createdAt} of the
   * counted rows. Scheduler-written {@code EXPIRED} is outside that set.
   *
   * @param enrollment enrollment being created against
   * @param now evaluation instant, shared with the attempt row
   */
  private void assertCooldownAllows(Enrollment enrollment, OffsetDateTime now) {
    EzkeyCoreProperties.AuthAttempt config = ezkeyCoreProperties.getAuthAttempt();
    int threshold = config.getCooldownThreshold();
    int windowSeconds = config.getCooldownWindowSeconds();
    int durationSeconds = config.getCooldownDurationSeconds();
    if (threshold <= 0 || windowSeconds <= 0 || durationSeconds <= 0) {
      return;
    }
    OffsetDateTime since = now.minusSeconds((long) windowSeconds + durationSeconds);
    List<OffsetDateTime> eventTimes =
        authAttemptRepository.findCreatedAtByEnrollmentIdAndStatusInSince(
            enrollment.getEnrollmentId(), COOLDOWN_STATUSES, since);
    OptionalLong remaining =
        AuthAttemptCooldown.remainingSeconds(
            eventTimes, now, threshold, windowSeconds, durationSeconds);
    if (remaining.isPresent()) {
      logger.info(
          "Auth attempt create suspended: enrollment {} cooldown retryAfterSeconds={}",
          enrollment.getEnrollmentId(),
          remaining.getAsLong());
      throw new AuthAttemptCreationCooldownException(remaining.getAsLong());
    }
  }

  /**
   * Maximum number of live attempts per enrollment (ADR-0021). The Admin API login decoy applies
   * the same cap so a username that does not exist behaves like one that does.
   *
   * @return the cap, at least 1
   */
  public int maxLivePerEnrollment() {
    return ezkeyCoreProperties.getAuthAttempt().getMaxLivePerEnrollment();
  }

  /**
   * Draws a challenge code that no live attempt of the enrollment holds (ADR-0021: live codes of an
   * enrollment are distinct, so a typed code selects one attempt). The pick is uniform among the
   * free codes, with no rejection loop; the cap bound keeps it below the number of codes.
   *
   * @param liveCodes codes held by the enrollment's live attempts
   * @return a code not in {@code liveCodes}
   */
  public Integer generateChallengeDistinctFrom(Set<Integer> liveCodes) {
    if (liveCodes.isEmpty()) {
      return generateChallenge();
    }
    int lowest = 1;
    for (int digit = 1; digit < effectiveChallengeDigits(); digit++) {
      lowest *= 10;
    }
    int highest = lowest * 10 - 1;
    int first = lowest;
    List<Integer> taken =
        liveCodes.stream()
            .filter(code -> code != null && code >= first && code <= highest)
            .sorted()
            .toList();
    int candidate = lowest + codeRandom.nextInt(highest - lowest + 1 - taken.size());
    for (int code : taken) {
      if (code <= candidate) {
        candidate++;
      }
    }
    return candidate;
  }

  /**
   * Resolves the applied attempt TTL for a create request (#895 Patrick M2).
   *
   * <p>Effective rule: {@code min(ttlSeconds ?? configuredDefault, 120)}.
   *
   * <ul>
   *   <li>Absent → {@code min(ezkey.core.auth-attempt.ttl-seconds, 120)}
   *   <li>{@code < 15} → {@link AuthAttemptCreateValidationException} (400)
   *   <li>{@code > 120} → clamped to 120
   * </ul>
   *
   * <p>Public so the Admin API login decoy expires on the same rule as a real admin login attempt
   * (#1586 A4).
   *
   * @param requestedTtlSeconds optional per-request TTL from the initiator
   * @return applied TTL in seconds
   * @throws AuthAttemptCreateValidationException when the requested TTL is below 15
   */
  public int resolveAppliedTtlSeconds(Integer requestedTtlSeconds) {
    if (requestedTtlSeconds != null && requestedTtlSeconds < REQUEST_TTL_MIN_SECONDS) {
      throw new AuthAttemptCreateValidationException(
          "ttlSeconds must be at least " + REQUEST_TTL_MIN_SECONDS);
    }
    int candidate =
        requestedTtlSeconds != null
            ? requestedTtlSeconds
            : ezkeyCoreProperties.getAuthAttempt().getTtlSeconds();
    return Math.min(candidate, REQUEST_TTL_MAX_SECONDS);
  }

  /**
   * Updates an authentication attempt.
   *
   * @param authAttempt the authentication attempt to update
   * @return the updated authentication attempt
   */
  @Transactional
  public AuthAttempt update(AuthAttempt authAttempt) {
    return authAttemptRepository.save(authAttempt);
  }

  /**
   * Cancels a pending or read authentication attempt by marking it as expired.
   *
   * <p>This method allows client applications to proactively cancel authentication requests that
   * are still waiting for user response. Only attempts in PENDING or READ status can be cancelled;
   * attempts that are already in a final state (ACCEPTED, REJECTED, INVALID, EXPIRED) cannot be
   * cancelled.
   *
   * <p><b>Use Case:</b> When a user decides to abort the authentication flow (e.g., clicks "Cancel"
   * or navigates away), the client application can call this endpoint to immediately mark the
   * attempt as expired, allowing any waiting threads to terminate promptly.
   *
   * @param authAttemptId the authentication attempt ID to cancel
   * @return the updated authentication attempt with EXPIRED status
   * @throws ResourceNotFoundException if the authentication attempt is not found
   * @throws AuthAttemptStateConflictException if the authentication attempt is already in a final
   *     state
   */
  // The conflict path writes nothing; without noRollbackFor it would mark a caller's transaction
  // rollback-only, and a caller that treats the conflict as success then fails on commit (#1586 R2)
  @Transactional(noRollbackFor = AuthAttemptStateConflictException.class)
  public AuthAttempt cancel(Integer authAttemptId) {
    // Conditional UPDATE — no read-modify-write race with approve/deny (#833 m1).
    int updated =
        authAttemptRepository.expireIfPendingOrRead(
            authAttemptId,
            List.of(AuthAttemptStatus.PENDING, AuthAttemptStatus.READ),
            AuthAttemptStatus.EXPIRED);
    if (updated == 1) {
      AuthAttempt updatedAttempt =
          authAttemptRepository
              .findById(authAttemptId)
              .orElseThrow(
                  () -> new ResourceNotFoundException("Authentication attempt", authAttemptId));
      logger.info(
          "Authentication attempt {} cancelled (marked as EXPIRED) by user request", authAttemptId);
      return updatedAttempt;
    }

    AuthAttempt authAttempt =
        authAttemptRepository
            .findById(authAttemptId)
            .orElseThrow(
                () -> new ResourceNotFoundException("Authentication attempt", authAttemptId));
    throw new AuthAttemptStateConflictException(
        "Cannot cancel authentication attempt with status: "
            + authAttempt.getAuthAttemptStatus()
            + ". Only PENDING or READ attempts can be cancelled.");
  }

  /**
   * Process pending authentication attempt request using secure enrollment proof token.
   *
   * <p>Security Enhancement: Validates enrollment ownership through cryptographic proof token
   * instead of relying on URL-based enrollment ID, preventing enumeration attacks.
   *
   * <p>This method implements the fundamental Ezkey security principle of read-once guarantee. It
   * validates the request completely before locking the authentication attempt to ensure that each
   * authentication attempt can only be read once by a legitimate device.
   *
   * <p><b>Security Principle - Read-Once Guarantee:</b>
   *
   * <ul>
   *   <li>Each authentication attempt can only be read once by a legitimate device
   *   <li>Once read, the attempt is marked as processed and cannot be read again
   *   <li>This prevents replay attacks and ensures proof-of-possession
   *   <li>The proof token returned can only be obtained by the legitimate reader
   * </ul>
   *
   * <p><b>Security Enhancement:</b> This method now uses enrollmentProofToken to find the
   * enrollment instead of relying on enrollmentId from the URL path. This prevents enumeration
   * attacks while maintaining the security of the authentication flow.
   *
   * <p><b>Implementation Strategy:</b>
   *
   * <ul>
   *   <li><b>Step 1:</b> Find enrollment by proof token and validate it's active
   *   <li><b>Step 2:</b> Validate enrollment ID matches the proof token
   *   <li><b>Step 3:</b> Complete validation before any database modification
   *   <li><b>Step 4:</b> Atomic lock and marking only if validation succeeds
   *   <li><b>Step 5:</b> Immediate marking to preserve read-once guarantee
   *   <li><b>Step 6:</b> Response generation with signed proof token
   * </ul>
   *
   * <p><b>Error Handling:</b>
   *
   * <ul>
   *   <li>Uses secure error messages to prevent information leakage
   *   <li>Logs detailed information for debugging purposes
   *   <li>Maintains read-once guarantee even in error scenarios
   * </ul>
   *
   * @param request the pending request with enrollment proof token
   * @return the pending authentication response with proof token
   * @throws org.ezkey.exception.auth.AuthAttemptRequestFailedException if enrollment proof token is
   *     invalid
   * @throws IllegalStateException if the authentication attempt is already processed
   * @throws NoPendingAuthAttemptException if no pending authentication attempt is found
   * @since 2025
   */
  /**
   * Process pending authentication attempt request using secure enrollment proof token.
   *
   * <p>This method delegates to the specialized AuthAttemptPendingService, so callers keep a single
   * authentication-attempt entry point.
   *
   * @param request the pending request with enrollment proof token
   * @return the pending authentication response with proof token
   * @throws org.ezkey.exception.auth.AuthAttemptRequestFailedException if enrollment proof token is
   *     invalid
   * @throws IllegalStateException if the authentication attempt is already processed
   * @throws NoPendingAuthAttemptException if no pending authentication attempt is found
   */
  public AuthAttemptPendingResponse pending(AuthAttemptPendingRequest request) {
    return pendingService.pending(request);
  }

  /**
   * Pending pull with the resolved client IP so a proven poll can refund the IP ceiling (#1124).
   *
   * @param request the pending request with enrollment proof token
   * @param clientContext optional resolved client IP and user agent
   * @return the pending authentication response with proof token
   * @throws org.ezkey.exception.auth.AuthAttemptRequestFailedException if enrollment proof token is
   *     invalid
   * @throws NoPendingAuthAttemptException if no pending authentication attempt is found
   */
  public AuthAttemptPendingResponse pending(
      AuthAttemptPendingRequest request, ClientContext clientContext) {
    return pendingService.pending(request, clientContext);
  }

  /**
   * Processes an authentication response from a mobile device.
   *
   * <p>This method handles the completion of an authentication attempt when a mobile device submits
   * its response (approve/deny) with cryptographic proof. It validates the device signature, checks
   * challenge responses if required, and updates the authentication attempt status accordingly.
   *
   * <p><b>Security Validations:</b>
   *
   * <ul>
   *   <li><b>Signature Verification:</b> Validates device signature using enrollment public key
   *   <li><b>Challenge Validation:</b> Verifies challenge response if required by enrollment
   *   <li><b>Status Validation:</b> Ensures authentication attempt is in PENDING status
   *   <li><b>Proof Token Validation:</b> Verifies authentication attempt proof token signature
   * </ul>
   *
   * <p><b>Response Processing:</b> Based on the user's decision (accept/reject) and validation
   * results, the method updates the authentication attempt status to ACCEPTED, REJECTED, or
   * INVALID.
   *
   * @param request the authentication response request from mobile device
   * @return the authentication response result with status and message
   * @see AuthAttemptRespondRequest
   * @see AuthAttemptRespondResponse
   * @see AuthenticationResult
   */
  /**
   * Processes an authentication response with optional client context for signature-reject audit
   * (#912). Controllers must pass {@link ClientContext}; tests may pass {@code null}.
   *
   * @param request the authentication response request from mobile device
   * @param clientContext client IP/UA for audit (may be null)
   * @return the authentication response result with status and message
   */
  public AuthAttemptRespondResponse respond(
      AuthAttemptRespondRequest request, ClientContext clientContext) {
    return respondService.respond(request, clientContext);
  }

  /**
   * Waits for authentication response completion with configurable timeout and polling.
   *
   * <p>This method delegates to the specialized AuthAttemptWaitService, so callers keep a single
   * authentication-attempt entry point.
   *
   * @param authAttemptId the ID of the authentication attempt to wait for
   * @param request the wait request containing timeout and polling configuration
   * @return the wait response with final status and metadata
   */
  public AuthAttemptWaitResponse waitForResponse(
      Integer authAttemptId, AuthAttemptWaitRequest request) {
    return waitService.waitForResponse(authAttemptId, request);
  }

  /**
   * Generates a challenge code with configurable number of digits using secure random generation.
   *
   * <p>This method generates a cryptographically secure challenge code based on the configured
   * number of digits. The default is 2 digits, with a maximum of 6 digits. If a value greater than
   * 6 is configured, it will be truncated to 6 with a trace log message. Challenge generation is
   * delegated to {@link SignatureService} to ensure cryptographic security using SecureRandom.
   *
   * <p>Public so the Admin API login decoy draws its code from the same generator and digit count
   * as a real attempt (#1586 A2).
   *
   * @return the generated challenge code as an integer
   * @since 2025
   */
  public Integer generateChallenge() {
    // Use SignatureService for cryptographically secure challenge generation
    return signatureService.generateSecureChallenge(effectiveChallengeDigits());
  }

  private int effectiveChallengeDigits() {
    int digits = ezkeyCoreProperties.getAuthAttempt().getChallengeDigits();
    if (digits > 6) {
      logger.trace(
          "Challenge digits configured as {} exceeds maximum of 6, truncating to 6", digits);
      return 6;
    }
    return Math.max(1, digits);
  }
}
