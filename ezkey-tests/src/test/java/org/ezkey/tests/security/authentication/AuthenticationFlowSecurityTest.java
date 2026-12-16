/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuthenticationFlowSecurityTest
 * Description: End-to-end security tests for authentication flow
 */

package org.ezkey.tests.security.authentication;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.ezkey.tests.util.RestAssuredTestConfig.configureForAdminApi;
import static org.ezkey.tests.util.RestAssuredTestConfig.configureForAuthApi;
import static org.ezkey.tests.util.RestAssuredTestConfig.configureForIntegrationApi;

import io.restassured.http.ContentType;
import io.restassured.response.Response;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.ezkey.tests.config.GateC1RateLimitThresholds;
import org.ezkey.tests.security.AbstractSecurityTest;
import org.ezkey.tests.tags.TestTags;
import org.ezkey.tests.util.CryptoApiClient.EcP256KeyPair;
import org.ezkey.tests.util.DatabaseHelper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * End-to-end security tests for authentication flow.
 *
 * <p>Validates the complete authentication security flow:
 *
 * <ul>
 *   <li>Auth attempt creation via Admin API
 *   <li>Pending auth attempt retrieval via Auth API
 *   <li>Auth attempt response with signature
 *   <li>Wait API with polling security
 * </ul>
 *
 * <p>Note: These tests require admin token and a completed enrollment.
 *
 * @since 2025
 */
@Tag(TestTags.FAST)
@Tag(TestTags.SMOKE)
@Tag(TestTags.AUTHENTICATION)
@DisplayName("Authentication Flow Security Tests")
public class AuthenticationFlowSecurityTest extends AbstractSecurityTest {

  private final DatabaseHelper databaseHelper = new DatabaseHelper();

  @Test
  @DisplayName("Complete passwordless authentication flow")
  public void testCompleteAuthenticationFlow() {
    // Skip if admin token not available
    try {
      String adminToken = authTokenManager.getAdminToken();

      // Setup: Create integration, enrollment, and complete enrollment
      configureForAdminApi(dockerStackConfig);
      Integer integrationId = testDataFactory.createIntegration();
      Integer enrollmentId = testDataFactory.createEnrollment(integrationId);

      // Get enrollment proof token
      Response enrollmentResponse =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .when()
              .get("/enrollments/" + enrollmentId)
              .then()
              .statusCode(200)
              .extract()
              .response();

      String enrollmentProofToken = enrollmentResponse.jsonPath().getString("enrollmentProofToken");
      Integer challengeCode = enrollmentResponse.jsonPath().getInt("enrollmentChallenge");

      // Complete enrollment (bind + verify)
      EcP256KeyPair deviceKeyPair = cryptoApiClient.generateKeyPair();
      configureForAuthApi(dockerStackConfig);

      // Bind
      Map<String, Object> bindRequest = new HashMap<>();
      bindRequest.put("enrollmentProofToken", enrollmentProofToken);

      Response bindResponse =
          given()
              .contentType(ContentType.JSON)
              .body(bindRequest)
              .when()
              .post("/enrollments/bind")
              .then()
              .statusCode(200)
              .extract()
              .response();

      String bindProofToken = bindResponse.jsonPath().getString("enrollmentProofToken");
      String verifyPayload =
          org.ezkey.tests.util.EnrollmentVerifyDevicePayload.build(
              bindProofToken, enrollmentId, challengeCode, deviceKeyPair.publicKey());
      String signature = cryptoApiClient.signData(verifyPayload, deviceKeyPair.privateKey());

      // Reconfigure RestAssured for Auth API after Crypto API call
      configureForAuthApi(dockerStackConfig);

      // Verify - Fixed: use correct field names and include challengeResponse
      Map<String, Object> verifyRequest = new HashMap<>();
      verifyRequest.put("enrollmentId", enrollmentId);
      verifyRequest.put("challengeResponse", challengeCode);
      verifyRequest.put("devicePublicKey", deviceKeyPair.publicKey());
      verifyRequest.put(
          "deviceKeyAlgorithm",
          org.ezkey.tests.util.EnrollmentVerifyDevicePayload.DEVICE_KEY_ALGORITHM);
      verifyRequest.put("enrollmentProofTokenSigned", signature);

      given()
          .contentType(ContentType.JSON)
          .body(verifyRequest)
          .when()
          .post("/enrollments/verify")
          .then()
          .statusCode(200);

      // Step 1: Create auth attempt via Admin API
      configureForAdminApi(dockerStackConfig);
      Integer authAttemptId = testDataFactory.createAuthAttempt(enrollmentId);
      Integer attemptCode = testDataFactory.readAuthAttemptChallenge(authAttemptId, adminToken);

      // Step 2: Get pending auth attempt via Auth API
      // Generate device proof token and sign it (required for pending request)
      String deviceProofToken = cryptoApiClient.generateProofToken();
      String deviceProofTokenSigned =
          cryptoApiClient.signData(
              deviceProofToken + "|" + attemptCode, deviceKeyPair.privateKey());

      // Reconfigure RestAssured for Auth API after Crypto API calls
      configureForAuthApi(dockerStackConfig);

      Map<String, Object> pendingRequest = new HashMap<>();
      pendingRequest.put("enrollmentId", enrollmentId);
      pendingRequest.put("enrollmentProofToken", enrollmentProofToken);
      pendingRequest.put("deviceProofToken", deviceProofToken);
      pendingRequest.put("deviceProofTokenSigned", deviceProofTokenSigned);
      pendingRequest.put("authAttemptChallengeResponse", attemptCode);

      Response pendingResponse =
          given()
              .contentType(ContentType.JSON)
              .body(pendingRequest)
              .when()
              .post("/auth-attempts/pending")
              .then()
              .statusCode(200)
              .extract()
              .response();

      String authAttemptProofToken = pendingResponse.jsonPath().getString("authAttemptProofToken");
      assertThat(authAttemptProofToken).isNotNull().isNotEmpty();

      // Step 3: Sign canonical respond payload (proofToken|accepted) per
      // AUTH_ATTEMPT_SIGNATURE_PAYLOAD
      // Note: signData() configures RestAssured for Crypto API, so we need to reconfigure for Auth
      // API after
      boolean accepted = true;
      String respondPayload = authAttemptProofToken + "|" + (accepted ? "true" : "false");
      String authSignature = cryptoApiClient.signData(respondPayload, deviceKeyPair.privateKey());

      // Reconfigure RestAssured for Auth API after Crypto API call
      configureForAuthApi(dockerStackConfig);

      // Step 4: Respond to auth attempt - Fixed: use correct field names
      Map<String, Object> respondRequest = new HashMap<>();
      respondRequest.put("authAttemptId", authAttemptId);
      respondRequest.put("authAttemptAccepted", true);
      respondRequest.put("authAttemptProofTokenSignedByDevice", authSignature);
      respondRequest.put("authAttemptChallengeResponse", attemptCode);

      Response respondResponse =
          given()
              .contentType(ContentType.JSON)
              .body(respondRequest)
              .when()
              .post("/auth-attempts/respond")
              .then()
              .statusCode(200)
              .extract()
              .response();

      // Response contains authAttemptResult (APPROVED, DENIED, etc.) and integration signature
      assertThat(respondResponse.jsonPath().getString("authAttemptResult")).isEqualTo("APPROVED");
      assertThat(
              respondResponse
                  .jsonPath()
                  .getString("authAttemptProofTokenResultSignedByIntegration"))
          .isNotNull()
          .isNotEmpty();

      // Step 5: Verify completion via Admin API
      configureForAdminApi(dockerStackConfig);
      Response statusResponse =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .when()
              .get("/auth-attempts/" + authAttemptId)
              .then()
              .statusCode(200)
              .extract()
              .response();

      // AuthAttemptDto uses authAttemptStatus field (enum: PENDING, READ, INVALID, REJECTED,
      // ACCEPTED, EXPIRED)
      assertThat(statusResponse.jsonPath().getString("authAttemptStatus")).isEqualTo("ACCEPTED");
    } catch (IllegalStateException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
    }
  }

  @Test
  @DisplayName("Admin wait endpoint returns RFC 9457 for invalid wait parameters")
  public void testAdminWaitEndpointRejectsInvalidParameters() {
    try {
      String adminToken = authTokenManager.getAdminToken();

      configureForAdminApi(dockerStackConfig);
      Integer integrationId = testDataFactory.createIntegration();
      Integer enrollmentId = testDataFactory.createEnrollment(integrationId);

      Response enrollmentResponse =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .when()
              .get("/enrollments/" + enrollmentId)
              .then()
              .statusCode(200)
              .extract()
              .response();

      String enrollmentProofToken = enrollmentResponse.jsonPath().getString("enrollmentProofToken");
      Integer challengeCode = enrollmentResponse.jsonPath().getInt("enrollmentChallenge");

      EcP256KeyPair deviceKeyPair = cryptoApiClient.generateKeyPair();
      configureForAuthApi(dockerStackConfig);

      Map<String, Object> bindRequest = new HashMap<>();
      bindRequest.put("enrollmentProofToken", enrollmentProofToken);

      Response bindResponse =
          given()
              .contentType(ContentType.JSON)
              .body(bindRequest)
              .when()
              .post("/enrollments/bind")
              .then()
              .statusCode(200)
              .extract()
              .response();

      String bindProofToken = bindResponse.jsonPath().getString("enrollmentProofToken");
      String verifyPayload =
          org.ezkey.tests.util.EnrollmentVerifyDevicePayload.build(
              bindProofToken, enrollmentId, challengeCode, deviceKeyPair.publicKey());
      String signature = cryptoApiClient.signData(verifyPayload, deviceKeyPair.privateKey());

      configureForAuthApi(dockerStackConfig);

      Map<String, Object> verifyRequest = new HashMap<>();
      verifyRequest.put("enrollmentId", enrollmentId);
      verifyRequest.put("challengeResponse", challengeCode);
      verifyRequest.put("devicePublicKey", deviceKeyPair.publicKey());
      verifyRequest.put(
          "deviceKeyAlgorithm",
          org.ezkey.tests.util.EnrollmentVerifyDevicePayload.DEVICE_KEY_ALGORITHM);
      verifyRequest.put("enrollmentProofTokenSigned", signature);

      given()
          .contentType(ContentType.JSON)
          .body(verifyRequest)
          .when()
          .post("/enrollments/verify")
          .then()
          .statusCode(200);

      configureForAdminApi(dockerStackConfig);
      Integer authAttemptId = testDataFactory.createAuthAttempt(enrollmentId);

      Response response =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .queryParam("timeout", 30)
              .queryParam("polling", 30)
              .when()
              .get("/auth-attempts/" + authAttemptId + "/wait")
              .then()
              .statusCode(400)
              .extract()
              .response();

      assertThat(response.asString()).isNotBlank();
    } catch (IllegalStateException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
    }
  }

  @Test
  @DisplayName("Admin create auth attempt rejects missing identifiers with RFC 9457 ProblemDetail")
  public void testAdminCreateAuthAttemptRejectsMissingIdentifiers() {
    try {
      String adminToken = authTokenManager.getAdminToken();
      configureForAdminApi(dockerStackConfig);

      Map<String, Object> request = new HashMap<>();

      Response response =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .body(request)
              .when()
              .post("/auth-attempts")
              .then()
              .statusCode(400)
              .extract()
              .response();

      assertThat(response.jsonPath().getString("type"))
          .isEqualTo("https://ezkey.io/problems/validation/auth-attempt-create-invalid");
      assertThat(response.jsonPath().getString("title"))
          .isEqualTo("Invalid Auth Attempt Create Request");
      assertThat(response.jsonPath().getString("detail"))
          .contains("Either enrollmentId or userIdentifier is required");
    } catch (IllegalStateException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
    }
  }

  @Test
  @DisplayName(
      "Integration create auth attempt rejects missing identifiers with RFC 9457 ProblemDetail")
  public void testIntegrationCreateAuthAttemptRejectsMissingIdentifiers() {
    try {
      String adminToken = authTokenManager.getAdminToken();
      configureForAdminApi(dockerStackConfig);

      Integer integrationId = testDataFactory.createIntegration();
      String apiKeyCredentials =
          testDataFactory.createApiKeyForIntegration(integrationId, adminToken);

      Map<String, Object> request = new HashMap<>();

      configureForIntegrationApi(dockerStackConfig);
      Response response =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", createBasicAuthHeader(apiKeyCredentials))
              .body(request)
              .when()
              .post("/auth-attempts")
              .then()
              .statusCode(400)
              .extract()
              .response();

      assertThat(response.jsonPath().getString("type"))
          .isEqualTo("https://ezkey.io/problems/validation/auth-attempt-create-invalid");
      assertThat(response.jsonPath().getString("title"))
          .isEqualTo("Invalid Auth Attempt Create Request");
      assertThat(response.jsonPath().getString("detail"))
          .contains("Either enrollmentId or userIdentifier is required");
    } catch (IllegalStateException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
    }
  }

  @Test
  @DisplayName("Pending rejects invalid device signature with safe RFC 9457 ProblemDetail")
  public void testPendingRejectsInvalidDeviceSignature() {
    try {
      String adminToken = authTokenManager.getAdminToken();
      configureForAdminApi(dockerStackConfig);

      Integer integrationId = testDataFactory.createIntegration();
      VerifiedEnrollmentFixture fixture = createVerifiedEnrollment(integrationId, adminToken);
      Integer attemptId = testDataFactory.createAuthAttempt(fixture.enrollmentId());
      Integer attemptCode = testDataFactory.readAuthAttemptChallenge(attemptId, adminToken);

      String deviceProofToken = cryptoApiClient.generateProofToken();
      String invalidSignature =
          cryptoApiClient.signData(
              deviceProofToken + "|" + attemptCode + "-tampered",
              fixture.deviceKeyPair().privateKey());

      configureForAuthApi(dockerStackConfig);
      Map<String, Object> pendingRequest = new HashMap<>();
      pendingRequest.put("enrollmentId", fixture.enrollmentId());
      pendingRequest.put("enrollmentProofToken", fixture.enrollmentProofToken());
      pendingRequest.put("deviceProofToken", deviceProofToken);
      pendingRequest.put("deviceProofTokenSigned", invalidSignature);
      pendingRequest.put("authAttemptChallengeResponse", attemptCode);

      Response response =
          given()
              .contentType(ContentType.JSON)
              .body(pendingRequest)
              .when()
              .post("/auth-attempts/pending")
              .then()
              .statusCode(400)
              .extract()
              .response();

      assertThat(response.jsonPath().getString("type")).endsWith("/auth-attempt-binding-failed");
      assertThat(response.jsonPath().getString("title")).isEqualTo("Request not acceptable");
      assertThat(response.jsonPath().getString("detail"))
          .isEqualTo("The authentication request could not be processed.");
      assertThat(response.jsonPath().getString("detail")).doesNotContain("signature");
    } catch (IllegalStateException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
    }
  }

  /**
   * #912 security property: device B (separate enrollment, same integration/tenant) responds to
   * device A's READ, non-expired attempt with a signature that cannot verify against A's device
   * public key. A's attempt must remain READ; B must receive generic 409 state-conflict (not signed
   * FAILED). Sequential attempt ids aggravate enumeration but are not required once the id is
   * known.
   */
  @Test
  @DisplayName(
      "Non-owner invalid signature on READ non-expired attempt must leave status READ (#912)")
  public void testNonOwnerInvalidSignatureOnReadAttemptLeavesStatusRead() {
    try {
      String adminToken = authTokenManager.getAdminToken();
      configureForAdminApi(dockerStackConfig);

      Integer integrationId = testDataFactory.createIntegration();
      String suffix = String.valueOf(System.nanoTime());
      VerifiedEnrollmentFixture owner =
          createVerifiedEnrollment(integrationId, adminToken, "Owner Device " + suffix);
      VerifiedEnrollmentFixture otherDevice =
          createVerifiedEnrollment(integrationId, adminToken, "Other Device " + suffix);
      Integer authAttemptId = testDataFactory.createAuthAttempt(owner.enrollmentId());
      PendingAttemptFixture pendingAttempt = claimPendingAttempt(owner, authAttemptId);

      // Device B signs A's proof token with B's private key — fails ownership vs A's public key.
      String foreignSignature =
          cryptoApiClient.signData(
              pendingAttempt.authAttemptProofToken() + "|true",
              otherDevice.deviceKeyPair().privateKey());

      configureForAuthApi(dockerStackConfig);
      Map<String, Object> respondRequest = new HashMap<>();
      respondRequest.put("authAttemptId", authAttemptId);
      respondRequest.put("authAttemptAccepted", true);
      respondRequest.put("authAttemptProofTokenSignedByDevice", foreignSignature);

      Response response =
          given()
              .contentType(ContentType.JSON)
              .body(respondRequest)
              .when()
              .post("/auth-attempts/respond")
              .then()
              .extract()
              .response();

      configureForAdminApi(dockerStackConfig);
      Response statusResponse =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .when()
              .get("/auth-attempts/" + authAttemptId)
              .then()
              .statusCode(200)
              .extract()
              .response();

      String ownerStatus = statusResponse.jsonPath().getString("authAttemptStatus");
      int bStatus = response.statusCode();
      String bResult = response.jsonPath().getString("authAttemptResult");
      String bMessage = response.jsonPath().getString("authAttemptMessage");
      String bType = response.jsonPath().getString("type");

      assertThat(ownerStatus)
          .as(
              "A must stay READ after B's invalid signature (B HTTP %s result=%s message=%s"
                  + " type=%s)",
              bStatus, bResult, bMessage, bType)
          .isEqualTo("READ");
      assertThat(bStatus)
          .as("B must get generic 409 (got result=%s message=%s type=%s)", bResult, bMessage, bType)
          .isEqualTo(409);
      assertThat(bType).endsWith("/auth-attempt-state-conflict");
      assertThat(response.jsonPath().getString("detail"))
          .isEqualTo(
              "The authentication request is in a state that does not allow this operation.");
    } catch (IllegalStateException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
    }
  }

  /**
   * #912 C1: Auth respond rate-limit ownership isolation (quality-gate {@code gate-c1} overlay).
   *
   * <p>Third party and owner share the same source IP / network path; they differ only by device
   * identity/key. Thresholds come from {@code ezkey-tests/gate-c1/rate-limit-thresholds.properties}
   * (no magic numbers). With the limiter disabled this test must FAIL on the 429 proof — never
   * skip/assume success.
   *
   * <p>Asserts both: (1) third-party invalid responds through {@code ownership429ProbeAttempts()}
   * (replicas × respondRequests + 1) stay 409 — covering HA in-memory buckets — then A's legitimate
   * respond on the same challenge succeeds; (2) after that debit, a further ownership-proven
   * respond reaches HTTP 429 with {@code Retry-After} inside the configured window (limiter
   * actually ON).
   */
  @Test
  @Tag(TestTags.GATE_C1)
  @DisplayName("Invalid third-party respond must not exhaust owner per-id rate limit (#912 C1)")
  public void testInvalidThirdPartyRespondDoesNotExhaustOwnerRateLimit() {
    GateC1RateLimitThresholds thresholds = GateC1RateLimitThresholds.load();
    final String adminToken;
    try {
      adminToken = authTokenManager.getAdminToken();
    } catch (IllegalStateException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
      return;
    }

    configureForAdminApi(dockerStackConfig);

    Integer integrationId = testDataFactory.createIntegration();
    String suffix = String.valueOf(System.nanoTime());
    VerifiedEnrollmentFixture owner =
        createVerifiedEnrollment(integrationId, adminToken, "Owner RL " + suffix);
    VerifiedEnrollmentFixture otherDevice =
        createVerifiedEnrollment(integrationId, adminToken, "Other RL " + suffix);
    Integer authAttemptId = testDataFactory.createAuthAttempt(owner.enrollmentId());
    PendingAttemptFixture pendingAttempt = claimPendingAttempt(owner, authAttemptId);

    String foreignSignature =
        cryptoApiClient.signData(
            pendingAttempt.authAttemptProofToken() + "|true",
            otherDevice.deviceKeyPair().privateKey());

    configureForAuthApi(dockerStackConfig);
    Map<String, Object> bRequest = new HashMap<>();
    bRequest.put("authAttemptId", authAttemptId);
    bRequest.put("authAttemptAccepted", true);
    bRequest.put("authAttemptProofTokenSignedByDevice", foreignSignature);

    // HA in-memory buckets: fire replicas×respondRequests+1 third-party invalids (same IP as
    // owner). Ownership isolation keeps these at 409; a shared pre-ownership bucket would 429.
    int bAttempts = thresholds.ownership429ProbeAttempts();
    for (int i = 1; i <= bAttempts; i++) {
      Response bResponse =
          given()
              .contentType(ContentType.JSON)
              .body(bRequest)
              .when()
              .post("/auth-attempts/respond")
              .then()
              .extract()
              .response();

      assertThat(bResponse.statusCode())
          .as(
              "B invalid signature #%s/%s must be 409 before ownership (got %s Retry-After=%s)."
                  + " Same source IP as owner; fail-ip ceiling=%s/%s min;"
                  + " authApiReplicas=%s respondRequests=%s",
              i,
              bAttempts,
              bResponse.statusCode(),
              bResponse.getHeader("Retry-After"),
              thresholds.failIpRequests(),
              thresholds.failIpWindowMinutes(),
              thresholds.authApiReplicas(),
              thresholds.respondRequests())
          .isEqualTo(409);
      assertThat(bResponse.jsonPath().getString("type")).endsWith("/auth-attempt-state-conflict");
    }

    String ownerSignature =
        cryptoApiClient.signData(
            pendingAttempt.authAttemptProofToken() + "|true", owner.deviceKeyPair().privateKey());

    Map<String, Object> aRequest = new HashMap<>();
    aRequest.put("authAttemptId", authAttemptId);
    aRequest.put("authAttemptAccepted", true);
    aRequest.put("authAttemptProofTokenSignedByDevice", ownerSignature);
    aRequest.put(
        "authAttemptChallengeResponse",
        testDataFactory.readAuthAttemptChallenge(authAttemptId, adminToken));
    configureForAuthApi(dockerStackConfig);

    Response aResponse =
        given()
            .contentType(ContentType.JSON)
            .body(aRequest)
            .when()
            .post("/auth-attempts/respond")
            .then()
            .extract()
            .response();

    assertThat(aResponse.statusCode())
        .as(
            "A valid respond must succeed after B's %s invalids"
                + " (got HTTP %s body=%s Retry-After=%s)",
            bAttempts,
            aResponse.statusCode(),
            aResponse.asString(),
            aResponse.getHeader("Retry-After"))
        .isEqualTo(200);
    assertThat(aResponse.jsonPath().getString("authAttemptResult")).isEqualTo("APPROVED");

    // Prove rate-limit is actually on (negative control when overlay absent → FAIL here).
    // First valid respond consumed one per-id token on whichever HA replica handled it.
    // Probe until 429 (in-memory buckets are per replica — see thresholds.authApiReplicas).
    Response a2Response = null;
    int probes = thresholds.ownership429ProbeAttempts();
    for (int probe = 1; probe <= probes; probe++) {
      boolean reset =
          databaseHelper.executeUpdate(
              "UPDATE ezkey_auth_attempt SET auth_attempt_status = 'READ'"
                  + " WHERE auth_attempt_id = "
                  + authAttemptId);
      assertThat(reset)
          .as("DB reset to READ for rate-limit proof (probe %s/%s)", probe, probes)
          .isTrue();

      a2Response =
          given()
              .contentType(ContentType.JSON)
              .body(aRequest)
              .when()
              .post("/auth-attempts/respond")
              .then()
              .extract()
              .response();

      if (a2Response.statusCode() == 429) {
        break;
      }
      assertThat(a2Response.statusCode())
          .as(
              "Ownership probe %s/%s: expected 429 (limiter on) or 200 (other HA replica"
                  + " still has budget); got HTTP %s body=%s Retry-After=%s. Apply"
                  + " ezkey-tests/gate-c1 overlay (quality-gate c1-rate-limit phase).",
              probe,
              probes,
              a2Response.statusCode(),
              a2Response.asString(),
              a2Response.getHeader("Retry-After"))
          .isEqualTo(200);
    }

    assertThat(a2Response).as("ownership 429 probe must produce a response").isNotNull();
    assertThat(a2Response.statusCode())
        .as(
            "Rate-limit must be active: ownership-proven respond on same id → 429 within"
                + " %s probes (got HTTP %s body=%s Retry-After=%s). Without the gate-c1"
                + " overlay this assertion must FAIL (never skip).",
            probes,
            a2Response.statusCode(),
            a2Response.asString(),
            a2Response.getHeader("Retry-After"))
        .isEqualTo(429);
    assertThat(a2Response.asString()).isEmpty();
    long retryAfter = Long.parseLong(a2Response.getHeader("Retry-After"));
    assertThat(retryAfter)
        .as(
            "Retry-After must be a positive refill delay within respond.window-minutes=%s",
            thresholds.respondWindowMinutes())
        .isBetween(1L, thresholds.respondWindowSeconds());
  }

  @Test
  @DisplayName(
      "Respond invalid signature returns 409 state-conflict and leaves attempt READ (#912)")
  public void testRespondInvalidSignatureReturnsStateConflictLeavesRead() {
    try {
      String adminToken = authTokenManager.getAdminToken();
      configureForAdminApi(dockerStackConfig);

      Integer integrationId = testDataFactory.createIntegration();
      VerifiedEnrollmentFixture fixture = createVerifiedEnrollment(integrationId, adminToken);
      Integer authAttemptId = testDataFactory.createAuthAttempt(fixture.enrollmentId());
      PendingAttemptFixture pendingAttempt = claimPendingAttempt(fixture, authAttemptId);

      String invalidRespondSignature =
          cryptoApiClient.signData(
              pendingAttempt.authAttemptProofToken() + "|false",
              fixture.deviceKeyPair().privateKey());

      configureForAuthApi(dockerStackConfig);
      Map<String, Object> respondRequest = new HashMap<>();
      respondRequest.put("authAttemptId", authAttemptId);
      respondRequest.put("authAttemptAccepted", true);
      respondRequest.put("authAttemptProofTokenSignedByDevice", invalidRespondSignature);

      Response response =
          given()
              .contentType(ContentType.JSON)
              .body(respondRequest)
              .when()
              .post("/auth-attempts/respond")
              .then()
              .statusCode(409)
              .extract()
              .response();

      assertThat(response.jsonPath().getString("type")).endsWith("/auth-attempt-state-conflict");
      assertThat(response.jsonPath().getString("detail"))
          .isEqualTo(
              "The authentication request is in a state that does not allow this operation.");

      configureForAdminApi(dockerStackConfig);
      Response statusResponse =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .when()
              .get("/auth-attempts/" + authAttemptId)
              .then()
              .statusCode(200)
              .extract()
              .response();

      assertThat(statusResponse.jsonPath().getString("authAttemptStatus")).isEqualTo("READ");
    } catch (IllegalStateException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
    }
  }

  @Test
  @DisplayName(
      "Respond unknown authAttemptId with signature returns generic 409 state-conflict (#912)")
  public void testRespondUnknownAttemptIdWithSignatureReturnsSafeStateConflict() {
    try {
      authTokenManager.getAdminToken();
      configureForAuthApi(dockerStackConfig);

      Map<String, Object> respondRequest = new HashMap<>();
      respondRequest.put("authAttemptId", 9_999_999);
      respondRequest.put("authAttemptAccepted", true);
      respondRequest.put(
          "authAttemptProofTokenSignedByDevice",
          "MEUCIQDjunkSignatureForUnknownAttemptIdAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");

      Response response =
          given()
              .contentType(ContentType.JSON)
              .body(respondRequest)
              .when()
              .post("/auth-attempts/respond")
              .then()
              .statusCode(409)
              .extract()
              .response();

      assertThat(response.jsonPath().getString("type")).endsWith("/auth-attempt-state-conflict");
      assertThat(response.jsonPath().getString("detail"))
          .isEqualTo(
              "The authentication request is in a state that does not allow this operation.");
      assertThat(response.jsonPath().getString("detail")).doesNotContain("not found");
      assertThat(response.jsonPath().getString("detail")).doesNotContain("signature");
    } catch (IllegalStateException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
    }
  }

  @Test
  @DisplayName(
      "Respond expired attempt (owner, valid signature) returns 409 auth-attempt-expired (#895)")
  public void testRespondExpiredAttemptReturnsAuthAttemptExpired() {
    try {
      String adminToken = authTokenManager.getAdminToken();
      configureForAdminApi(dockerStackConfig);

      Integer integrationId = testDataFactory.createIntegration();
      VerifiedEnrollmentFixture fixture = createVerifiedEnrollment(integrationId, adminToken);
      Integer authAttemptId = testDataFactory.createAuthAttempt(fixture.enrollmentId());
      PendingAttemptFixture pendingAttempt = claimPendingAttempt(fixture, authAttemptId);

      boolean updated =
          databaseHelper.executeUpdate(
              "UPDATE ezkey_auth_attempt SET expires_at = NOW() - INTERVAL '5 minutes' "
                  + "WHERE auth_attempt_id = "
                  + authAttemptId);
      assertThat(updated).isTrue();

      String respondSignature =
          cryptoApiClient.signData(
              pendingAttempt.authAttemptProofToken() + "|true",
              fixture.deviceKeyPair().privateKey());

      configureForAuthApi(dockerStackConfig);
      Map<String, Object> respondRequest = new HashMap<>();
      respondRequest.put("authAttemptId", authAttemptId);
      respondRequest.put("authAttemptAccepted", true);
      respondRequest.put("authAttemptProofTokenSignedByDevice", respondSignature);

      Response response =
          given()
              .contentType(ContentType.JSON)
              .body(respondRequest)
              .when()
              .post("/auth-attempts/respond")
              .then()
              .statusCode(409)
              .extract()
              .response();

      assertThat(response.jsonPath().getString("type")).endsWith("/auth-attempt-expired");
      assertThat(response.jsonPath().getString("title")).isEqualTo("Request cannot be completed");
      assertThat(response.jsonPath().getString("detail"))
          .isEqualTo("This authentication request has expired.");
    } catch (IllegalStateException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
    }
  }

  @Test
  @DisplayName(
      "Non-owner respond on expired attempt returns generic state-conflict (no typed expiry)"
          + " (#895 Christophe)")
  public void testRespondExpiredAttemptByNonOwnerReturnsSafeStateConflict() {
    try {
      String adminToken = authTokenManager.getAdminToken();
      configureForAdminApi(dockerStackConfig);

      Integer integrationId = testDataFactory.createIntegration();
      VerifiedEnrollmentFixture owner = createVerifiedEnrollment(integrationId, adminToken);
      Integer authAttemptId = testDataFactory.createAuthAttempt(owner.enrollmentId());
      PendingAttemptFixture pendingAttempt = claimPendingAttempt(owner, authAttemptId);

      boolean updated =
          databaseHelper.executeUpdate(
              "UPDATE ezkey_auth_attempt SET expires_at = NOW() - INTERVAL '5 minutes' "
                  + "WHERE auth_attempt_id = "
                  + authAttemptId);
      assertThat(updated).isTrue();

      // Foreign key pair signs the owner's proof token — ownership check fails (non-owner).
      EcP256KeyPair foreignDeviceKeyPair = cryptoApiClient.generateKeyPair();
      String foreignSignature =
          cryptoApiClient.signData(
              pendingAttempt.authAttemptProofToken() + "|true", foreignDeviceKeyPair.privateKey());

      configureForAuthApi(dockerStackConfig);
      Map<String, Object> respondRequest = new HashMap<>();
      respondRequest.put("authAttemptId", authAttemptId);
      respondRequest.put("authAttemptAccepted", true);
      respondRequest.put("authAttemptProofTokenSignedByDevice", foreignSignature);

      Response response =
          given()
              .contentType(ContentType.JSON)
              .body(respondRequest)
              .when()
              .post("/auth-attempts/respond")
              .then()
              .statusCode(409)
              .extract()
              .response();

      assertThat(response.jsonPath().getString("type")).endsWith("/auth-attempt-state-conflict");
      assertThat(response.jsonPath().getString("title")).isEqualTo("Request cannot be completed");
      assertThat(response.jsonPath().getString("detail"))
          .isEqualTo(
              "The authentication request is in a state that does not allow this operation.");
      assertThat(response.jsonPath().getString("type")).doesNotContain("auth-attempt-expired");
      assertThat(response.jsonPath().getString("detail")).doesNotContain("expired");
    } catch (IllegalStateException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
    }
  }

  /**
   * Sixteen signed responds to one claimed attempt, released together (#1586 C5).
   *
   * <p>Respond locks the enrollment row, so the calls serialise: the first approves, the others see
   * a finalized attempt. Exactly one 200 and fifteen 409 per round; never 401 nor 5xx. The default
   * functional stack runs without rate limits; with them on, the per-attempt respond budget answers
   * 429 after ownership instead of 409.
   */
  @Test
  @DisplayName("16 parallel signed responds: one 200, fifteen 409, no 401 nor 5xx (#1586 C5)")
  public void testParallelSignedRespondsApproveExactlyOnce() throws Exception {
    final int rounds = 3;
    final int parallel = 16;
    try {
      String adminToken = authTokenManager.getAdminToken();
      configureForAdminApi(dockerStackConfig);
      Integer integrationId = testDataFactory.createIntegration();
      VerifiedEnrollmentFixture fixture = createVerifiedEnrollment(integrationId, adminToken);

      HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
      ExecutorService pool = Executors.newFixedThreadPool(parallel);
      try {
        for (int round = 0; round < rounds; round++) {
          configureForAdminApi(dockerStackConfig);
          Integer authAttemptId = testDataFactory.createAuthAttempt(fixture.enrollmentId());
          Integer challengeCode =
              testDataFactory.readAuthAttemptChallenge(authAttemptId, adminToken);
          PendingAttemptFixture pending = claimPendingAttempt(fixture, authAttemptId);
          String signature =
              cryptoApiClient.signData(
                  pending.authAttemptProofToken() + "|true", fixture.deviceKeyPair().privateKey());
          HttpRequest respond =
              HttpRequest.newBuilder(
                      URI.create(
                          dockerStackConfig.getAuthApiUrl() + "/api/v1/auth-attempts/respond"))
                  .timeout(Duration.ofSeconds(30))
                  .header("Content-Type", "application/json")
                  .POST(
                      HttpRequest.BodyPublishers.ofString(
                          "{\"authAttemptId\":"
                              + authAttemptId
                              + ",\"authAttemptAccepted\":true"
                              + ",\"authAttemptChallengeResponse\":"
                              + challengeCode
                              + ",\"authAttemptProofTokenSignedByDevice\":\""
                              + signature
                              + "\"}"))
                  .build();

          CountDownLatch start = new CountDownLatch(1);
          List<Future<Integer>> results = new ArrayList<>();
          for (int i = 0; i < parallel; i++) {
            results.add(
                pool.submit(() -> {
                  start.await();
                  return client.send(respond, HttpResponse.BodyHandlers.discarding()).statusCode();
                }));
          }
          start.countDown();
          Map<Integer, Integer> statusCounts = new TreeMap<>();
          for (Future<Integer> result : results) {
            statusCounts.merge(result.get(60, TimeUnit.SECONDS), 1, Integer::sum);
          }

          assertThat(statusCounts)
              .as("round %s status distribution", round)
              .isEqualTo(Map.of(200, 1, 409, parallel - 1));
        }
      } finally {
        pool.shutdownNow();
      }
    } catch (IllegalStateException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
    }
  }

  private VerifiedEnrollmentFixture createVerifiedEnrollment(
      Integer integrationId, String adminToken) {
    return createVerifiedEnrollment(integrationId, adminToken, "Test Device");
  }

  private VerifiedEnrollmentFixture createVerifiedEnrollment(
      Integer integrationId, String adminToken, String enrollmentName) {
    Integer enrollmentId = testDataFactory.createEnrollment(integrationId, enrollmentName);

    Response enrollmentResponse =
        given()
            .contentType(ContentType.JSON)
            .header("Authorization", "Bearer " + adminToken)
            .when()
            .get("/enrollments/" + enrollmentId)
            .then()
            .statusCode(200)
            .extract()
            .response();

    String enrollmentProofToken = enrollmentResponse.jsonPath().getString("enrollmentProofToken");
    Integer challengeCode = enrollmentResponse.jsonPath().getInt("enrollmentChallenge");

    EcP256KeyPair deviceKeyPair = cryptoApiClient.generateKeyPair();
    configureForAuthApi(dockerStackConfig);

    Map<String, Object> bindRequest = new HashMap<>();
    bindRequest.put("enrollmentProofToken", enrollmentProofToken);

    Response bindResponse =
        given()
            .contentType(ContentType.JSON)
            .body(bindRequest)
            .when()
            .post("/enrollments/bind")
            .then()
            .statusCode(200)
            .extract()
            .response();

    String bindProofToken = bindResponse.jsonPath().getString("enrollmentProofToken");
    String verifyPayload =
        org.ezkey.tests.util.EnrollmentVerifyDevicePayload.build(
            bindProofToken, enrollmentId, challengeCode, deviceKeyPair.publicKey());
    String signature = cryptoApiClient.signData(verifyPayload, deviceKeyPair.privateKey());
    configureForAuthApi(dockerStackConfig);

    Map<String, Object> verifyRequest = new HashMap<>();
    verifyRequest.put("enrollmentId", enrollmentId);
    verifyRequest.put("challengeResponse", challengeCode);
    verifyRequest.put("devicePublicKey", deviceKeyPair.publicKey());
    verifyRequest.put(
        "deviceKeyAlgorithm",
        org.ezkey.tests.util.EnrollmentVerifyDevicePayload.DEVICE_KEY_ALGORITHM);
    verifyRequest.put("enrollmentProofTokenSigned", signature);

    given()
        .contentType(ContentType.JSON)
        .body(verifyRequest)
        .when()
        .post("/enrollments/verify")
        .then()
        .statusCode(200);

    configureForAdminApi(dockerStackConfig);
    return new VerifiedEnrollmentFixture(enrollmentId, enrollmentProofToken, deviceKeyPair);
  }

  private PendingAttemptFixture claimPendingAttempt(
      VerifiedEnrollmentFixture fixture, Integer authAttemptId) {
    Integer attemptCode =
        testDataFactory.readAuthAttemptChallenge(authAttemptId, authTokenManager.getAdminToken());
    String deviceProofToken = cryptoApiClient.generateProofToken();
    String deviceProofTokenSigned =
        cryptoApiClient.signData(
            deviceProofToken + "|" + attemptCode, fixture.deviceKeyPair().privateKey());

    configureForAuthApi(dockerStackConfig);
    Map<String, Object> pendingRequest = new HashMap<>();
    pendingRequest.put("enrollmentId", fixture.enrollmentId());
    pendingRequest.put("enrollmentProofToken", fixture.enrollmentProofToken());
    pendingRequest.put("deviceProofToken", deviceProofToken);
    pendingRequest.put("deviceProofTokenSigned", deviceProofTokenSigned);
    pendingRequest.put("authAttemptChallengeResponse", attemptCode);

    Response pendingResponse =
        given()
            .contentType(ContentType.JSON)
            .body(pendingRequest)
            .when()
            .post("/auth-attempts/pending")
            .then()
            .statusCode(200)
            .extract()
            .response();

    return new PendingAttemptFixture(
        authAttemptId, pendingResponse.jsonPath().getString("authAttemptProofToken"));
  }

  private String createBasicAuthHeader(String credentials) {
    return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes());
  }

  private record VerifiedEnrollmentFixture(
      Integer enrollmentId, String enrollmentProofToken, EcP256KeyPair deviceKeyPair) {}

  private record PendingAttemptFixture(Integer authAttemptId, String authAttemptProofToken) {}
}
