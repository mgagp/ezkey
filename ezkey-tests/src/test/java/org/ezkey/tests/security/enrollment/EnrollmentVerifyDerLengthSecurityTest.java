/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EnrollmentVerifyDerLengthSecurityTest
 * Description: End-to-end regression for F-6cced8319c (CWE-789): an unauthenticated
 * POST /api/v1/enrollments/verify whose enrollmentProofTokenSigned carries a crafted DER length
 * must be refused promptly, not drive a multi-gigabyte allocation on the Auth API process.
 */

package org.ezkey.tests.security.enrollment;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.ezkey.tests.util.RestAssuredTestConfig.configureForAdminApi;
import static org.ezkey.tests.util.RestAssuredTestConfig.configureForAuthApi;

import io.restassured.http.ContentType;
import io.restassured.response.Response;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.ezkey.tests.security.AbstractSecurityTest;
import org.ezkey.tests.tags.TestTags;
import org.ezkey.tests.util.CryptoApiClient.EcP256KeyPair;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

/**
 * Regression test for F-6cced8319c: before the fix, {@code EcdsaDerCodec.decodeSignature} honored
 * an attacker-chosen DER {@code INTEGER} length with no bound check, and {@code Arrays.copyOfRange}
 * zero-padded past the end of the real buffer to satisfy it. A caller with no device key, no proof,
 * and no authentication could drive a multi-gigabyte allocation per request, once an enrollment
 * exists in {@code BOUND} state (one has to exist for the system integration or any tenant, which
 * is the normal operating state — not a precondition the attacker must create).
 *
 * <p>This test runs the real HTTP path end to end against the local stack: Admin API creates the
 * enrollment, Auth API binds it (CREATED to BOUND), then verify is called with a syntactically
 * valid but adversarial {@code enrollmentProofTokenSigned} — the exact bytes of F-6cced8319c — in
 * place of a real device signature. The attacker needs no secret to reach this: the device public
 * key is self-generated, and the crafted signature bytes are fixed and public (this file).
 *
 * <p>{@code @Timeout} bounds the whole test, not only the HTTP call: on the pre-fix code, in an
 * unconstrained dev container, a few requests can still inflate JVM heap by multiple gigabytes per
 * call without necessarily throwing {@code OutOfMemoryError} (unlike the production community-host
 * container, which runs at 768 MB with {@code -XX:+ExitOnOutOfMemoryError} — reproduced in
 * isolation in {@code EcdsaDerCodecTest}). The bound here catches a hang or a severe slowdown
 * either way, without relying on the dev container actually crashing.
 *
 * @since 2026
 */
@Tag(TestTags.FAST)
@Tag(TestTags.SECURITY)
@Tag(TestTags.ENROLLMENT)
@Execution(ExecutionMode.SAME_THREAD) // Shares the dev stack's JVM heap; do not run alongside
// other memory-sensitive tests in the same process.
@DisplayName("Enrollment Verify DER Length Security Tests (F-6cced8319c)")
public class EnrollmentVerifyDerLengthSecurityTest extends AbstractSecurityTest {

  /**
   * SEQUENCE(6) {@code { INTEGER, long-form 4-byte length = 0x7FFFFFF0 (~2 GB), no value bytes
   * follow }}. Identical to the bytes in {@code EcdsaDerCodecTest.refusesOverrunRLength}: the
   * declared {@code r} length overruns the 8-byte buffer by design.
   */
  private static final byte[] MALICIOUS_DER_SIGNATURE = {
    0x30, 0x06, 0x02, (byte) 0x84, 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xF0
  };

  @Test
  @DisplayName(
      "F-6cced8319c: verify refuses a crafted DER signature length promptly, with no device proof")
  @Timeout(
      value = 30,
      unit = java.util.concurrent.TimeUnit.SECONDS,
      threadMode = ThreadMode.SEPARATE_THREAD)
  public void verifyRejectsCraftedDerLengthWithoutHangingOrCrashing() {
    try {
      String adminToken = authTokenManager.getAdminToken();

      // Step 1: Create an integration and an enrollment via Admin API (ordinary setup; the
      // attacker needs no part in this — it models the system simply having a pending
      // enrollment, which is the normal operating state).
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
      assertThat(enrollmentProofToken).isNotNull().isNotEmpty();

      // Step 2: Bind the enrollment to a device (CREATED -> BOUND). The attacker does not need to
      // be this caller in a real attack (binding to their own throwaway invite is enough), but
      // using the same invite keeps the test self-contained.
      configureForAuthApi(dockerStackConfig);
      Map<String, Object> bindRequest = new HashMap<>();
      bindRequest.put("enrollmentProofToken", enrollmentProofToken);
      given()
          .contentType(ContentType.JSON)
          .body(bindRequest)
          .when()
          .post("/enrollments/bind")
          .then()
          .statusCode(200);

      // Step 3: Generate a throwaway EC P-256 key pair. No secret from the server is needed: the
      // attacker runs this step on their own machine.
      EcP256KeyPair attackerKeyPair = cryptoApiClient.generateKeyPair();
      configureForAuthApi(dockerStackConfig);

      // Step 4: Call verify with the crafted signature in place of a real device proof. This is
      // the exact request an unauthenticated attacker sends: they supply enrollmentId (public,
      // sequential), a public-key-shaped value they generated themselves, and the fixed
      // malicious bytes above as enrollmentProofTokenSigned (no secret, no real signature).
      Map<String, Object> verifyRequest = new HashMap<>();
      verifyRequest.put("enrollmentId", enrollmentId);
      verifyRequest.put("challengeResponse", 0);
      verifyRequest.put("devicePublicKey", attackerKeyPair.publicKey());
      verifyRequest.put("deviceKeyAlgorithm", "ec-p256");
      verifyRequest.put(
          "enrollmentProofTokenSigned",
          Base64.getEncoder().encodeToString(MALICIOUS_DER_SIGNATURE));

      long startNanos = System.nanoTime();
      Response verifyResponse =
          given()
              .contentType(ContentType.JSON)
              .body(verifyRequest)
              .when()
              .post("/enrollments/verify");
      long elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000;

      // Before the fix: the request either hangs/slows under allocation pressure (caught by
      // @Timeout) or the Auth API process is killed (ExitOnOutOfMemoryError in production;
      // locally, the next line fails to connect). After the fix: a normal, fast refusal.
      assertThat(verifyResponse.statusCode())
          .as(
              "verify must refuse the crafted signature with an ordinary client error, not a"
                  + " server error from an exhausted heap")
          .isIn(400, 409);
      assertThat(elapsedMillis)
          .as("verify must reject the crafted length promptly, with no large allocation attempt")
          .isLessThan(5000);

      // Step 5: Confirm the Auth API is still healthy and the enrollment was not silently
      // activated or corrupted by the crafted request.
      dockerStackConfig.verifyServicesHealthy();
      configureForAdminApi(dockerStackConfig);
      Response afterAttack =
          given()
              .contentType(ContentType.JSON)
              .header("Authorization", "Bearer " + adminToken)
              .when()
              .get("/enrollments/" + enrollmentId)
              .then()
              .statusCode(200)
              .extract()
              .response();
      assertThat(afterAttack.jsonPath().getString("status"))
          .as("the crafted request must not have advanced the enrollment to VERIFIED")
          .isNotEqualTo("VERIFIED");
    } catch (IllegalStateException e) {
      Assumptions.assumeTrue(
          false, "Admin token not available. Set EZKEY_ADMIN_TOKEN environment variable.");
    }
  }
}
