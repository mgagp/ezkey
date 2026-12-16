/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EnrollmentRevocationSecurityTest
 * Description: Functional E2E tests for enrollment revocation lifecycle security.
 */

package org.ezkey.tests.security.enrollment;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.ezkey.tests.util.RestAssuredTestConfig.configureForAdminApi;
import static org.ezkey.tests.util.RestAssuredTestConfig.configureForAuthApi;

import io.restassured.http.ContentType;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.ezkey.tests.security.AbstractSecurityTest;
import org.ezkey.tests.tags.TestTags;
import org.ezkey.tests.util.CryptoApiClient.EcP256KeyPair;
import org.ezkey.tests.util.DatabaseHelper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Functional E2E tests for enrollment revocation lifecycle.
 *
 * <p>Validates the critical security path: revoked or deactivated enrollments must not accept new
 * authentication attempts. Also verifies self-revocation guard, system integration bulk-revocation
 * guard, and reversible deactivate/reactivate flow.
 *
 * <p><b>Scenarios covered:</b>
 *
 * <ul>
 *   <li>Revoke enrollment → create auth attempt → 403 with enrollment-inactive ProblemDetail
 *   <li>Deactivate → auth attempt 403 → Reactivate → auth attempt 201 (reversible path)
 *   <li>Revoke-all on normal integration → enrollments cannot create auth attempts
 *   <li>Revoke-all on system integration → 403 with system-integration-revocation ProblemDetail
 *   <li>Deactivate-all then reactivate-all: bulk reversible lockdown and restore
 *   <li>Deactivate-all on system integration → 403 with system-integration-revocation ProblemDetail
 * </ul>
 *
 * <p><b>Prerequisites:</b> Docker stack with Admin API, Auth API, Crypto API.
 *
 * @author Ezkey contributors
 * @since 2025
 */
@Tag(TestTags.FAST)
@Tag(TestTags.ENROLLMENT)
@Tag(TestTags.SECURITY)
@DisplayName("Enrollment Revocation Security Tests")
public class EnrollmentRevocationSecurityTest extends AbstractSecurityTest {

  private static final Logger log = LoggerFactory.getLogger(EnrollmentRevocationSecurityTest.class);

  private static final String REASON_MIN_10 = "Security incident validation test";

  private record CreatedEnrollmentContext(int enrollmentId, String enrollmentProofToken) {}

  private record BoundEnrollmentContext(
      int enrollmentId,
      String bindProofToken,
      Integer challengeCode,
      EcP256KeyPair deviceKeyPair) {}

  /**
   * Creates a fully verified enrollment (bind + verify) for use in revocation tests.
   *
   * @param integrationId integration ID
   * @param enrollmentName unique name (required for VERIFIED uniqueness: one per integration+name)
   * @return Enrollment ID of the verified enrollment
   */
  private int createVerifiedEnrollment(int integrationId, String enrollmentName) {
    configureForAdminApi(dockerStackConfig);
    String adminToken = authTokenManager.getAdminToken();

    int enrollmentId =
        testDataFactory.createEnrollment(
            integrationId, enrollmentName != null ? enrollmentName : "Test Device");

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
    assertThat(enrollmentProofToken).isNotNull().isNotEmpty();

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
    assertThat(bindProofToken).isNotNull().isNotEmpty();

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
    log.debug("Created verified enrollment {} for integration {}", enrollmentId, integrationId);
    return enrollmentId;
  }

  private CreatedEnrollmentContext createCreatedEnrollment(
      int integrationId, String enrollmentName) {
    configureForAdminApi(dockerStackConfig);
    String adminToken = authTokenManager.getAdminToken();

    int enrollmentId =
        testDataFactory.createEnrollment(
            integrationId, enrollmentName != null ? enrollmentName : "Created Test Device");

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

    return new CreatedEnrollmentContext(
        enrollmentId, enrollmentResponse.jsonPath().getString("enrollmentProofToken"));
  }

  private BoundEnrollmentContext createBoundEnrollment(int integrationId, String enrollmentName) {
    configureForAdminApi(dockerStackConfig);
    String adminToken = authTokenManager.getAdminToken();

    int enrollmentId =
        testDataFactory.createEnrollment(
            integrationId, enrollmentName != null ? enrollmentName : "Bound Test Device");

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

    configureForAdminApi(dockerStackConfig);
    return new BoundEnrollmentContext(
        enrollmentId,
        bindResponse.jsonPath().getString("enrollmentProofToken"),
        challengeCode,
        deviceKeyPair);
  }

  @Test
  @DisplayName("Revoked enrollment rejects new auth attempts with 403 enrollment-inactive")
  public void revokeEnrollment_thenCreateAuthAttempt_returns403WithEnrollmentInactive() {
    try {
      configureForAdminApi(dockerStackConfig);
      String adminToken = authTokenManager.getAdminToken();

      int integrationId = testDataFactory.createIntegration();
      int enrollmentId = createVerifiedEnrollment(integrationId, "Revoke Test Device");

      given()
          .header("Authorization", "Bearer " + adminToken)
          .queryParam("reason", REASON_MIN_10)
          .when()
          .post("/enrollments/" + enrollmentId + "/revoke")
          .then()
          .statusCode(204);

      Map<String, Object> authRequest = new HashMap<>();
      authRequest.put("enrollmentId", enrollmentId);

      Response authResponse =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .body(authRequest)
              .when()
              .post("/auth-attempts")
              .then()
              .extract()
              .response();

      assertThat(authResponse.getStatusCode()).isEqualTo(403);
      assertThat(authResponse.jsonPath().getString("type")).contains("enrollment-inactive");
      assertThat(authResponse.jsonPath().getInt("status")).isEqualTo(403);
    } catch (IllegalStateException e) {
      Assumptions.assumeTrue(false, "Admin token not available: " + e.getMessage());
    }
  }

  @Test
  @DisplayName(
      "Deactivate then reactivate: auth attempts fail when inactive, succeed after reactivate")
  public void deactivateThenReactivate_authAttemptFailsWhenInactive_succeedsAfterReactivate() {
    try {
      configureForAdminApi(dockerStackConfig);
      String adminToken = authTokenManager.getAdminToken();

      int integrationId = testDataFactory.createIntegration();
      int enrollmentId = createVerifiedEnrollment(integrationId, "Deactivate Test Device");

      given()
          .header("Authorization", "Bearer " + adminToken)
          .queryParam("reason", "Temporary lockdown for test")
          .when()
          .post("/enrollments/" + enrollmentId + "/deactivate")
          .then()
          .statusCode(204);

      Map<String, Object> authRequest = new HashMap<>();
      authRequest.put("enrollmentId", enrollmentId);

      Response authAfterDeactivate =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .body(authRequest)
              .when()
              .post("/auth-attempts")
              .then()
              .extract()
              .response();

      assertThat(authAfterDeactivate.getStatusCode()).isEqualTo(403);

      given()
          .header("Authorization", "Bearer " + adminToken)
          .queryParam("reason", "Restored after test")
          .when()
          .post("/enrollments/" + enrollmentId + "/reactivate")
          .then()
          .statusCode(204);

      Response authAfterReactivate =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .body(authRequest)
              .when()
              .post("/auth-attempts")
              .then()
              .extract()
              .response();

      assertThat(authAfterReactivate.getStatusCode()).isEqualTo(201);
      assertThat(authAfterReactivate.jsonPath().getInt("authAttemptId")).isNotNull();
    } catch (IllegalStateException e) {
      Assumptions.assumeTrue(false, "Admin token not available: " + e.getMessage());
    }
  }

  @Test
  @DisplayName("Revoke-all on normal integration: all enrollments reject new auth attempts")
  public void revokeAllOnNormalIntegration_allEnrollmentsRejectAuthAttempts() {
    try {
      configureForAdminApi(dockerStackConfig);
      String adminToken = authTokenManager.getAdminToken();

      int integrationId = testDataFactory.createIntegration();
      int enrollment1 = createVerifiedEnrollment(integrationId, "RevokeAll Device A");
      int enrollment2 = createVerifiedEnrollment(integrationId, "RevokeAll Device B");

      Response bulkRevokeResponse =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .queryParam("reason", REASON_MIN_10)
              .when()
              .post("/integrations/" + integrationId + "/enrollments/revoke-all")
              .then()
              .statusCode(200)
              .extract()
              .response();

      assertThat(bulkRevokeResponse.jsonPath().getInt("affectedCount")).isEqualTo(2);
      assertThat(bulkRevokeResponse.jsonPath().getInt("skippedCount")).isZero();
      assertThat(bulkRevokeResponse.jsonPath().getBoolean("noOp")).isFalse();

      Map<String, Object> authRequest = new HashMap<>();

      for (int enrollmentId : new int[] {enrollment1, enrollment2}) {
        authRequest.put("enrollmentId", enrollmentId);
        Response resp =
            given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + adminToken)
                .body(authRequest)
                .when()
                .post("/auth-attempts")
                .then()
                .extract()
                .response();
        assertThat(resp.getStatusCode())
            .as("Enrollment %d must reject auth attempt", enrollmentId)
            .isEqualTo(403);
      }
    } catch (IllegalStateException e) {
      Assumptions.assumeTrue(false, "Admin token not available: " + e.getMessage());
    }
  }

  @Test
  @DisplayName("Revoke-all on system integration returns 403 system-integration-revocation")
  public void revokeAllOnSystemIntegration_returns403SystemIntegrationRevocation() {
    try {
      configureForAdminApi(dockerStackConfig);
      String adminToken = authTokenManager.getAdminToken();

      Integer systemIntegrationId = new DatabaseHelper().getSystemIntegrationId();
      Assumptions.assumeTrue(
          systemIntegrationId != null, "System integration not found (bootstrap may not have run)");

      Response response =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .queryParam("reason", REASON_MIN_10)
              .when()
              .post("/integrations/" + systemIntegrationId + "/enrollments/revoke-all")
              .then()
              .extract()
              .response();

      assertThat(response.getStatusCode()).isEqualTo(403);
      assertThat(response.jsonPath().getString("type")).contains("system-integration-revocation");
      assertThat(response.jsonPath().getInt("status")).isEqualTo(403);
    } catch (IllegalStateException e) {
      Assumptions.assumeTrue(false, "Admin token not available: " + e.getMessage());
    }
  }

  @Test
  @DisplayName(
      "Deactivate-all then reactivate-all: auth attempts blocked when inactive, succeed after"
          + " reactivate-all")
  public void deactivateAllThenReactivateAll_authAttemptsBlockedThenRestored() {
    try {
      configureForAdminApi(dockerStackConfig);
      String adminToken = authTokenManager.getAdminToken();

      int integrationId = testDataFactory.createIntegration();
      int enrollment1 = createVerifiedEnrollment(integrationId, "DeactivateAll Device A");
      int enrollment2 = createVerifiedEnrollment(integrationId, "DeactivateAll Device B");

      Response bulkDeactivateResponse =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .queryParam("reason", "Emergency lockdown for functional test")
              .when()
              .post("/integrations/" + integrationId + "/enrollments/deactivate-all")
              .then()
              .statusCode(200)
              .extract()
              .response();

      assertThat(bulkDeactivateResponse.jsonPath().getInt("affectedCount")).isEqualTo(2);
      assertThat(bulkDeactivateResponse.jsonPath().getInt("skippedCount")).isZero();
      assertThat(bulkDeactivateResponse.jsonPath().getBoolean("noOp")).isFalse();

      Map<String, Object> authRequest = new HashMap<>();

      for (int enrollmentId : new int[] {enrollment1, enrollment2}) {
        authRequest.put("enrollmentId", enrollmentId);
        Response resp =
            given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + adminToken)
                .body(authRequest)
                .when()
                .post("/auth-attempts")
                .then()
                .extract()
                .response();
        assertThat(resp.getStatusCode())
            .as("Enrollment %d must reject auth attempt after deactivate-all", enrollmentId)
            .isEqualTo(403);
      }

      Response bulkReactivateResponse =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .queryParam("reason", "Threat cleared - restoring access")
              .when()
              .post("/integrations/" + integrationId + "/enrollments/reactivate-all")
              .then()
              .statusCode(200)
              .extract()
              .response();

      assertThat(bulkReactivateResponse.jsonPath().getInt("affectedCount")).isEqualTo(2);
      assertThat(bulkReactivateResponse.jsonPath().getInt("skippedCount")).isZero();
      assertThat(bulkReactivateResponse.jsonPath().getBoolean("noOp")).isFalse();

      for (int enrollmentId : new int[] {enrollment1, enrollment2}) {
        authRequest.put("enrollmentId", enrollmentId);
        Response resp =
            given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + adminToken)
                .body(authRequest)
                .when()
                .post("/auth-attempts")
                .then()
                .extract()
                .response();
        assertThat(resp.getStatusCode())
            .as("Enrollment %d must accept auth attempt after reactivate-all", enrollmentId)
            .isEqualTo(201);
        assertThat(resp.jsonPath().getInt("authAttemptId")).as("authAttemptId").isNotNull();
      }
    } catch (IllegalStateException e) {
      Assumptions.assumeTrue(false, "Admin token not available: " + e.getMessage());
    }
  }

  @Test
  @DisplayName(
      "Deactivate-all then revoke-all: inactive verified enrollments are revoked without"
          + " reactivate")
  public void deactivateAllThenRevokeAll_revokesInactiveVerifiedEnrollmentsWithoutReactivate() {
    try {
      configureForAdminApi(dockerStackConfig);
      String adminToken = authTokenManager.getAdminToken();

      int integrationId = testDataFactory.createIntegration();
      int enrollment1 = createVerifiedEnrollment(integrationId, "DeactivateThenRevoke Device A");
      int enrollment2 = createVerifiedEnrollment(integrationId, "DeactivateThenRevoke Device B");

      given()
          .header("Authorization", "Bearer " + adminToken)
          .queryParam("reason", "Temporary containment before confirmed compromise")
          .when()
          .post("/integrations/" + integrationId + "/enrollments/deactivate-all")
          .then()
          .statusCode(200);

      Response bulkRevokeResponse =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .queryParam("reason", REASON_MIN_10)
              .when()
              .post("/integrations/" + integrationId + "/enrollments/revoke-all")
              .then()
              .statusCode(200)
              .extract()
              .response();

      assertThat(bulkRevokeResponse.jsonPath().getInt("affectedCount")).isEqualTo(2);
      assertThat(bulkRevokeResponse.jsonPath().getBoolean("noOp")).isFalse();

      Map<String, Object> authRequest = new HashMap<>();

      for (int enrollmentId : new int[] {enrollment1, enrollment2}) {
        authRequest.put("enrollmentId", enrollmentId);
        Response resp =
            given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + adminToken)
                .body(authRequest)
                .when()
                .post("/auth-attempts")
                .then()
                .extract()
                .response();
        assertThat(resp.getStatusCode()).isEqualTo(403);
      }
    } catch (IllegalStateException e) {
      Assumptions.assumeTrue(false, "Admin token not available: " + e.getMessage());
    }
  }

  @Test
  @DisplayName("Revoke-all revokes CREATED and BOUND enrollments so onboarding cannot continue")
  public void revokeAllOnCreatedAndBoundEnrollments_blocksFurtherOnboardingProgress() {
    try {
      configureForAdminApi(dockerStackConfig);
      String adminToken = authTokenManager.getAdminToken();

      int integrationId = testDataFactory.createIntegration();
      CreatedEnrollmentContext created =
          createCreatedEnrollment(integrationId, "Created Pending Device");
      BoundEnrollmentContext bound = createBoundEnrollment(integrationId, "Bound Pending Device");

      Response bulkRevokeResponse =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .queryParam("reason", REASON_MIN_10)
              .when()
              .post("/integrations/" + integrationId + "/enrollments/revoke-all")
              .then()
              .statusCode(200)
              .extract()
              .response();

      assertThat(bulkRevokeResponse.jsonPath().getInt("affectedCount")).isEqualTo(2);

      Response createdAfterRevoke =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .when()
              .get("/enrollments/" + created.enrollmentId())
              .then()
              .statusCode(200)
              .extract()
              .response();
      assertThat(createdAfterRevoke.jsonPath().getString("enrollmentStatus")).isEqualTo("REVOKED");

      Response boundAfterRevoke =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .when()
              .get("/enrollments/" + bound.enrollmentId())
              .then()
              .statusCode(200)
              .extract()
              .response();
      assertThat(boundAfterRevoke.jsonPath().getString("enrollmentStatus")).isEqualTo("REVOKED");

      configureForAuthApi(dockerStackConfig);
      Map<String, Object> bindRequest = new HashMap<>();
      bindRequest.put("enrollmentProofToken", created.enrollmentProofToken());
      Response bindAfterRevoke =
          given()
              .contentType(ContentType.JSON)
              .body(bindRequest)
              .when()
              .post("/enrollments/bind")
              .then()
              .extract()
              .response();
      // Revoked CREATED enrollments are rejected as not-CREATED (409 already-bound ProblemDetail).
      assertThat(bindAfterRevoke.getStatusCode()).isEqualTo(409);
      assertThat(bindAfterRevoke.jsonPath().getString("type"))
          .endsWith("/enrollment-already-bound");
      assertThat(bindAfterRevoke.jsonPath().getInt("status")).isEqualTo(409);

      String verifyPayload =
          org.ezkey.tests.util.EnrollmentVerifyDevicePayload.build(
              bound.bindProofToken(),
              bound.enrollmentId(),
              bound.challengeCode(),
              bound.deviceKeyPair().publicKey());
      String signature =
          cryptoApiClient.signData(verifyPayload, bound.deviceKeyPair().privateKey());
      // CryptoApiClient uses an isolated RequestSpecification; still pin Auth API explicitly
      // so this security assertion cannot silently target crypto-api again (#748).
      configureForAuthApi(dockerStackConfig);
      Map<String, Object> verifyRequest = new HashMap<>();
      verifyRequest.put("enrollmentId", bound.enrollmentId());
      verifyRequest.put("challengeResponse", bound.challengeCode());
      verifyRequest.put("devicePublicKey", bound.deviceKeyPair().publicKey());
      verifyRequest.put(
          "deviceKeyAlgorithm",
          org.ezkey.tests.util.EnrollmentVerifyDevicePayload.DEVICE_KEY_ALGORITHM);
      verifyRequest.put("enrollmentProofTokenSigned", signature);
      Response verifyAfterRevoke =
          given()
              .contentType(ContentType.JSON)
              .body(verifyRequest)
              .when()
              .post("/enrollments/verify")
              .then()
              .extract()
              .response();
      // Auth API: REVOKED (not BOUND) → EnrollmentVerifyStateConflictException → 409.
      assertThat(verifyAfterRevoke.getStatusCode()).isEqualTo(409);
      assertThat(verifyAfterRevoke.jsonPath().getString("type"))
          .endsWith("/enrollment-state-conflict");
      assertThat(verifyAfterRevoke.jsonPath().getInt("status")).isEqualTo(409);
    } catch (IllegalStateException e) {
      Assumptions.assumeTrue(false, "Admin token not available: " + e.getMessage());
    }
  }

  @Test
  @DisplayName("Deactivate-all on system integration returns 403 system-integration-revocation")
  public void deactivateAllOnSystemIntegration_returns403SystemIntegrationRevocation() {
    try {
      configureForAdminApi(dockerStackConfig);
      String adminToken = authTokenManager.getAdminToken();

      Integer systemIntegrationId = new DatabaseHelper().getSystemIntegrationId();
      Assumptions.assumeTrue(
          systemIntegrationId != null, "System integration not found (bootstrap may not have run)");

      Response response =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .queryParam("reason", "Emergency lockdown attempt on system integration")
              .when()
              .post("/integrations/" + systemIntegrationId + "/enrollments/deactivate-all")
              .then()
              .extract()
              .response();

      assertThat(response.getStatusCode()).isEqualTo(403);
      assertThat(response.jsonPath().getString("type")).contains("system-integration-revocation");
      assertThat(response.jsonPath().getInt("status")).isEqualTo(403);
    } catch (IllegalStateException e) {
      Assumptions.assumeTrue(false, "Admin token not available: " + e.getMessage());
    }
  }

  @Test
  @DisplayName("T19: a CREATED enrollment revoked before bind stays dead after re-enroll (#1788)")
  public void revokeThenReenroll_issuesNewCredentialAndLinksTheSource() {
    try {
      configureForAdminApi(dockerStackConfig);
      String adminToken = authTokenManager.getAdminToken();
      int integrationId = testDataFactory.createIntegration();
      int sourceId =
          testDataFactory.createEnrollment(integrationId, "Reenroll source " + System.nanoTime());
      Response createdEnrollment =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .when()
              .get("/enrollments/" + sourceId)
              .then()
              .statusCode(200)
              .extract()
              .response();
      assertThat(createdEnrollment.jsonPath().getString("enrollmentStatus")).isEqualTo("CREATED");
      String oldToken = createdEnrollment.jsonPath().getString("enrollmentProofToken");
      assertThat(oldToken).isNotBlank();
      DatabaseHelper database = new DatabaseHelper();
      String oldPublicKey =
          database.executeQuerySingleValue(
              "SELECT integration_public_key FROM ezkey_enrollment WHERE enrollment_id = "
                  + sourceId);
      assertThat(oldPublicKey).isNotBlank();

      given()
          .header("Authorization", "Bearer " + adminToken)
          .queryParam("reason", REASON_MIN_10)
          .when()
          .post("/enrollments/" + sourceId + "/revoke")
          .then()
          .statusCode(204);

      configureForAuthApi(dockerStackConfig);
      Map<String, Object> oldBind = new HashMap<>();
      oldBind.put("enrollmentProofToken", oldToken);
      Response bindBefore =
          given()
              .contentType(ContentType.JSON)
              .body(oldBind)
              .when()
              .post("/enrollments/bind")
              .then()
              .extract()
              .response();
      assertOldBindRefused(bindBefore);

      configureForAdminApi(dockerStackConfig);
      String reason = "New phone after a loss";
      Map<String, Object> reenroll = new HashMap<>();
      reenroll.put("name", "Reenroll replacement " + System.nanoTime());
      reenroll.put("reason", reason);
      Response created =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .body(reenroll)
              .when()
              .post("/enrollments/" + sourceId + "/reenroll")
              .then()
              .statusCode(201)
              .extract()
              .response();
      int newId = created.jsonPath().getInt("enrollmentId");
      assertThat(newId).isNotEqualTo(sourceId);

      configureForAuthApi(dockerStackConfig);
      Response bindAfter =
          given()
              .contentType(ContentType.JSON)
              .body(oldBind)
              .when()
              .post("/enrollments/bind")
              .then()
              .extract()
              .response();
      assertOldBindRefused(bindAfter);
      assertThat(bindAfter.getStatusCode()).isEqualTo(bindBefore.getStatusCode());

      configureForAdminApi(dockerStackConfig);
      Response fresh =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .when()
              .get("/enrollments/" + newId)
              .then()
              .statusCode(200)
              .extract()
              .response();
      assertThat(fresh.jsonPath().getString("enrollmentStatus")).isEqualTo("CREATED");
      assertThat(fresh.jsonPath().getInt("replacesEnrollmentId")).isEqualTo(sourceId);
      String newToken = fresh.jsonPath().getString("enrollmentProofToken");
      Integer newChallenge = fresh.jsonPath().getInt("enrollmentChallenge");
      assertThat(newToken).isNotBlank().isNotEqualTo(oldToken);
      assertThat(newChallenge).isNotNull();
      String newPublicKey =
          database.executeQuerySingleValue(
              "SELECT integration_public_key FROM ezkey_enrollment WHERE enrollment_id = " + newId);
      assertThat(newPublicKey).isNotBlank().isNotEqualTo(oldPublicKey);
      assertThat(database.getEnrollmentProofTokenHash(newId))
          .isNotBlank()
          .isNotEqualTo(database.getEnrollmentProofTokenHash(sourceId));

      Response oldRow =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .when()
              .get("/enrollments/" + sourceId)
              .then()
              .statusCode(200)
              .extract()
              .response();
      assertThat(oldRow.jsonPath().getString("enrollmentProofToken")).isNullOrEmpty();
      given()
          .header("Authorization", "Bearer " + adminToken)
          .when()
          .get("/enrollments/" + sourceId + "/qrcode")
          .then()
          .statusCode(409);

      Map<String, Object> authRequest = new HashMap<>();
      authRequest.put("enrollmentId", sourceId);
      Response authResponse =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .body(authRequest)
              .when()
              .post("/auth-attempts")
              .then()
              .extract()
              .response();
      assertThat(authResponse.getStatusCode()).isEqualTo(403);
      assertThat(authResponse.jsonPath().getString("type")).contains("enrollment-inactive");

      Response auditResponse =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .queryParam("eventType", "ENROLLMENT_CREATED")
              .queryParam("enrollmentId", newId)
              .queryParam("page", 0)
              .queryParam("size", 50)
              .when()
              .get("/audit-logs")
              .then()
              .statusCode(200)
              .extract()
              .response();
      List<Map<String, Object>> auditContent = auditResponse.jsonPath().getList("content");
      assertThat(auditContent)
          .anySatisfy(entry -> {
            assertThat(entry.get("eventAction")).isEqualTo("enrollment_reenrolled");
            assertThat(entry.get("reason")).isEqualTo(reason);
            assertThat(replacesEnrollmentId(entry.get("eventDetails"))).isEqualTo(sourceId);
          });

      EcP256KeyPair deviceKeyPair = cryptoApiClient.generateKeyPair();
      configureForAuthApi(dockerStackConfig);
      Map<String, Object> bindRequest = new HashMap<>();
      bindRequest.put("enrollmentProofToken", newToken);
      String bindProofToken =
          given()
              .contentType(ContentType.JSON)
              .body(bindRequest)
              .when()
              .post("/enrollments/bind")
              .then()
              .statusCode(200)
              .extract()
              .jsonPath()
              .getString("enrollmentProofToken");
      assertThat(bindProofToken).isNotBlank().isNotEqualTo(oldToken);
      String verifyPayload =
          org.ezkey.tests.util.EnrollmentVerifyDevicePayload.build(
              bindProofToken, newId, newChallenge, deviceKeyPair.publicKey());
      Map<String, Object> verifyRequest = new HashMap<>();
      verifyRequest.put("enrollmentId", newId);
      verifyRequest.put("challengeResponse", newChallenge);
      verifyRequest.put("devicePublicKey", deviceKeyPair.publicKey());
      verifyRequest.put(
          "deviceKeyAlgorithm",
          org.ezkey.tests.util.EnrollmentVerifyDevicePayload.DEVICE_KEY_ALGORITHM);
      verifyRequest.put(
          "enrollmentProofTokenSigned",
          cryptoApiClient.signData(verifyPayload, deviceKeyPair.privateKey()));
      given()
          .contentType(ContentType.JSON)
          .body(verifyRequest)
          .when()
          .post("/enrollments/verify")
          .then()
          .statusCode(200);
    } catch (IllegalStateException e) {
      throw new AssertionError("Live re-enrollment setup or execution failed", e);
    }
  }

  @Test
  @DisplayName(
      "T19c: a BOUND enrollment that was never verified stays dead after re-enroll (#1788)")
  public void revokeBoundNeverVerifiedThenReenroll_oldTokenStaysDead() {
    try {
      configureForAdminApi(dockerStackConfig);
      String adminToken = authTokenManager.getAdminToken();
      int integrationId = testDataFactory.createIntegration();
      CreatedEnrollmentContext created =
          createCreatedEnrollment(integrationId, "Bound never verified " + System.nanoTime());
      int sourceId = created.enrollmentId();
      String oldToken = created.enrollmentProofToken();
      assertThat(oldToken).isNotBlank();

      configureForAuthApi(dockerStackConfig);
      Map<String, Object> bindRequest = new HashMap<>();
      bindRequest.put("enrollmentProofToken", oldToken);
      given()
          .contentType(ContentType.JSON)
          .body(bindRequest)
          .when()
          .post("/enrollments/bind")
          .then()
          .statusCode(200);

      configureForAdminApi(dockerStackConfig);
      given()
          .header("Authorization", "Bearer " + adminToken)
          .when()
          .get("/enrollments/" + sourceId)
          .then()
          .statusCode(200)
          .body("enrollmentStatus", org.hamcrest.Matchers.equalTo("BOUND"));
      given()
          .header("Authorization", "Bearer " + adminToken)
          .queryParam("reason", REASON_MIN_10)
          .when()
          .post("/enrollments/" + sourceId + "/revoke")
          .then()
          .statusCode(204);

      configureForAuthApi(dockerStackConfig);
      Map<String, Object> oldBind = new HashMap<>();
      oldBind.put("enrollmentProofToken", oldToken);
      assertOldBindRefused(
          given().contentType(ContentType.JSON).body(oldBind).when().post("/enrollments/bind"));

      configureForAdminApi(dockerStackConfig);
      Map<String, Object> reenroll = new HashMap<>();
      reenroll.put("name", "Bound replacement " + System.nanoTime());
      reenroll.put("reason", "New phone after a loss");
      given()
          .contentType(ContentType.JSON)
          .header("Authorization", "Bearer " + adminToken)
          .body(reenroll)
          .when()
          .post("/enrollments/" + sourceId + "/reenroll")
          .then()
          .statusCode(201);

      configureForAuthApi(dockerStackConfig);
      assertOldBindRefused(
          given().contentType(ContentType.JSON).body(oldBind).when().post("/enrollments/bind"));
    } catch (IllegalStateException e) {
      throw new AssertionError("Live re-enrollment setup or execution failed", e);
    }
  }

  @Test
  @DisplayName(
      "T19b: a VERIFIED enrollment revoked after a lost phone stays dead, and one double submit"
          + " wins (#1788)")
  public void revokeVerifiedThenReenroll_oldTokenStaysDeadAndOneDoubleSubmitWins()
      throws Exception {
    try {
      configureForAdminApi(dockerStackConfig);
      String adminToken = authTokenManager.getAdminToken();
      int integrationId = testDataFactory.createIntegration();
      String reason = "New phone after a loss";
      CreatedEnrollmentContext created =
          createCreatedEnrollment(integrationId, "Lost phone " + System.nanoTime());
      int sourceId = created.enrollmentId();
      String oldToken = created.enrollmentProofToken();
      assertThat(oldToken).isNotBlank();

      Response createdRow =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .when()
              .get("/enrollments/" + sourceId)
              .then()
              .statusCode(200)
              .extract()
              .response();
      Integer challengeCode = createdRow.jsonPath().getInt("enrollmentChallenge");
      EcP256KeyPair deviceKeyPair = cryptoApiClient.generateKeyPair();
      configureForAuthApi(dockerStackConfig);
      Map<String, Object> bindRequest = new HashMap<>();
      bindRequest.put("enrollmentProofToken", oldToken);
      String bindProofToken =
          given()
              .contentType(ContentType.JSON)
              .body(bindRequest)
              .when()
              .post("/enrollments/bind")
              .then()
              .statusCode(200)
              .extract()
              .jsonPath()
              .getString("enrollmentProofToken");
      String verifyPayload =
          org.ezkey.tests.util.EnrollmentVerifyDevicePayload.build(
              bindProofToken, sourceId, challengeCode, deviceKeyPair.publicKey());
      Map<String, Object> verifyRequest = new HashMap<>();
      verifyRequest.put("enrollmentId", sourceId);
      verifyRequest.put("challengeResponse", challengeCode);
      verifyRequest.put("devicePublicKey", deviceKeyPair.publicKey());
      verifyRequest.put(
          "deviceKeyAlgorithm",
          org.ezkey.tests.util.EnrollmentVerifyDevicePayload.DEVICE_KEY_ALGORITHM);
      verifyRequest.put(
          "enrollmentProofTokenSigned",
          cryptoApiClient.signData(verifyPayload, deviceKeyPair.privateKey()));
      configureForAuthApi(dockerStackConfig);
      given()
          .contentType(ContentType.JSON)
          .body(verifyRequest)
          .when()
          .post("/enrollments/verify")
          .then()
          .statusCode(200);

      configureForAdminApi(dockerStackConfig);
      given()
          .header("Authorization", "Bearer " + adminToken)
          .when()
          .get("/enrollments/" + sourceId)
          .then()
          .statusCode(200)
          .body("enrollmentStatus", org.hamcrest.Matchers.equalTo("VERIFIED"));
      given()
          .header("Authorization", "Bearer " + adminToken)
          .queryParam("reason", REASON_MIN_10)
          .when()
          .post("/enrollments/" + sourceId + "/revoke")
          .then()
          .statusCode(204);

      configureForAuthApi(dockerStackConfig);
      Map<String, Object> oldBind = new HashMap<>();
      oldBind.put("enrollmentProofToken", oldToken);
      assertOldBindRefused(
          given().contentType(ContentType.JSON).body(oldBind).when().post("/enrollments/bind"));

      configureForAdminApi(dockerStackConfig);
      String replacementName = "Lost phone replacement " + System.nanoTime();
      ExecutorService pool = Executors.newFixedThreadPool(2);
      List<Response> responses = new ArrayList<>();
      try {
        List<Future<Response>> futures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
          futures.add(
              pool.submit(() -> {
                Map<String, Object> reenroll = new HashMap<>();
                reenroll.put("name", replacementName);
                reenroll.put("reason", reason);
                return given()
                    .contentType(ContentType.JSON)
                    .header("Authorization", "Bearer " + adminToken)
                    .body(reenroll)
                    .when()
                    .post("/enrollments/" + sourceId + "/reenroll")
                    .then()
                    .extract()
                    .response();
              }));
        }
        for (Future<Response> future : futures) {
          responses.add(future.get(30, TimeUnit.SECONDS));
        }
      } finally {
        pool.shutdownNow();
      }
      assertThat(responses.stream().map(Response::getStatusCode).toList())
          .containsExactlyInAnyOrder(201, 409);
      Response conflict =
          responses.stream()
              .filter(response -> response.getStatusCode() == 409)
              .findFirst()
              .orElseThrow();
      assertThat(conflict.jsonPath().getString("type")).contains("reenroll-replacement-pending");
      int newId =
          responses.stream()
              .filter(response -> response.getStatusCode() == 201)
              .findFirst()
              .orElseThrow()
              .jsonPath()
              .getInt("enrollmentId");

      configureForAuthApi(dockerStackConfig);
      assertOldBindRefused(
          given().contentType(ContentType.JSON).body(oldBind).when().post("/enrollments/bind"));

      configureForAdminApi(dockerStackConfig);
      given()
          .header("Authorization", "Bearer " + adminToken)
          .when()
          .get("/enrollments/" + newId)
          .then()
          .statusCode(200)
          .body("enrollmentStatus", org.hamcrest.Matchers.equalTo("CREATED"))
          .body("replacesEnrollmentId", org.hamcrest.Matchers.equalTo(sourceId));

      Response auditResponse =
          given()
              .header("Authorization", "Bearer " + adminToken)
              .queryParam("eventType", "ENROLLMENT_CREATED")
              .queryParam("enrollmentId", newId)
              .queryParam("page", 0)
              .queryParam("size", 50)
              .when()
              .get("/audit-logs")
              .then()
              .statusCode(200)
              .extract()
              .response();
      List<Map<String, Object>> auditContent = auditResponse.jsonPath().getList("content");
      assertThat(auditContent)
          .anySatisfy(entry -> {
            assertThat(entry.get("eventAction")).isEqualTo("enrollment_reenrolled");
            assertThat(entry.get("reason")).isEqualTo(reason);
            assertThat(replacesEnrollmentId(entry.get("eventDetails"))).isEqualTo(sourceId);
          });
    } catch (IllegalStateException e) {
      throw new AssertionError("Live re-enrollment setup or execution failed", e);
    }
  }

  private static void assertOldBindRefused(Response response) {
    int status = response.getStatusCode();
    assertThat(status).isIn(400, 409);
    assertThat(response.jsonPath().getString("type"))
        .endsWith(status == 400 ? "/enrollment-binding-failed" : "/enrollment-already-bound");
  }

  private static int replacesEnrollmentId(Object details) {
    if (details instanceof Map<?, ?> map) {
      return ((Number) map.get("replacesEnrollmentId")).intValue();
    }
    return io.restassured.path.json.JsonPath.from(String.valueOf(details))
        .getInt("replacesEnrollmentId");
  }
}
