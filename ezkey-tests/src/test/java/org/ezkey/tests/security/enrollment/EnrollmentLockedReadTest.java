/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.tests.security.enrollment;

import static io.restassured.RestAssured.given;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.ezkey.tests.util.RestAssuredTestConfig.configureForAdminApi;
import static org.ezkey.tests.util.RestAssuredTestConfig.configureForAuthApi;

import io.restassured.http.ContentType;
import io.restassured.response.Response;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.ezkey.tests.security.AbstractSecurityTest;
import org.ezkey.tests.tags.TestTags;
import org.ezkey.tests.util.DatabaseHelper;
import org.ezkey.tests.util.EnrollmentVerifyDevicePayload;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Verifies locked enrollment reads against the running Auth API and PostgreSQL (#1793).
 *
 * @since 2026
 */
@Tag(TestTags.ENROLLMENT)
class EnrollmentLockedReadTest extends AbstractSecurityTest {

  private final DatabaseHelper database = new DatabaseHelper();

  @Test
  void bindUsesCommittedNameAndVersionAfterWaitingForRowLock() throws Exception {
    Invitation invitation = createInvitation();
    assertThat(
            postAfterConcurrentRename(
                invitation.id(),
                "/enrollments/bind",
                Map.of("enrollmentProofToken", invitation.token()),
                "CREATED",
                "BOUND"))
        .isEqualTo("After " + invitation.id());
  }

  @Test
  void verifyUsesCommittedNameAndVersionAfterWaitingForRowLock() throws Exception {
    Invitation invitation = createInvitation();
    postAfterConcurrentRename(
        invitation.id(), "/enrollments/verify", bindAndSignVerify(invitation), "BOUND", "VERIFIED");
  }

  @Test
  void verifyRefusesInvitationExpiredWhileWaitingForRowLock() throws Exception {
    Invitation invitation = createInvitation();
    WriteOutcome outcome =
        writeWhileRequestWaits(
            invitation.id(),
            "/enrollments/verify",
            bindAndSignVerify(invitation),
            "BOUND",
            "expires_at = now() - interval '1 minute'");

    assertThat(outcome.response().statusCode()).isEqualTo(400);
    assertThat(outcome.response().jsonPath().getString("type"))
        .isEqualTo("https://ezkey.io/problems/auth/enrollment-verify-failed");
    assertThat(
            database.executeQuerySingleValue(
                """
                SELECT enrollment_status || '|' || version || '|' || (expires_at < now())
                FROM ezkey_enrollment WHERE enrollment_id = %d
                """
                    .formatted(invitation.id())))
        .isEqualTo("BOUND|" + outcome.committedVersion() + "|true");
  }

  private Map<String, ?> bindAndSignVerify(Invitation invitation) {
    configureForAuthApi(dockerStackConfig);
    given()
        .contentType(ContentType.JSON)
        .body(Map.of("enrollmentProofToken", invitation.token()))
        .post("/enrollments/bind")
        .then()
        .statusCode(200);

    var keys = cryptoApiClient.generateKeyPair();
    String payload =
        EnrollmentVerifyDevicePayload.build(
            invitation.token(), invitation.id(), invitation.challenge(), keys.publicKey());
    String signature = cryptoApiClient.signData(payload, keys.privateKey());
    return Map.of(
        "enrollmentId", invitation.id(),
        "challengeResponse", invitation.challenge(),
        "devicePublicKey", keys.publicKey(),
        "deviceKeyAlgorithm",
            org.ezkey.tests.util.EnrollmentVerifyDevicePayload.DEVICE_KEY_ALGORITHM,
        "enrollmentProofTokenSigned", signature);
  }

  private Invitation createInvitation() {
    int integrationId = testDataFactory.createIntegration();
    int id = testDataFactory.createEnrollment(integrationId, "Before " + UUID.randomUUID());
    configureForAdminApi(dockerStackConfig);
    var json =
        given()
            .header("Authorization", "Bearer " + authTokenManager.getAdminToken())
            .get("/enrollments/" + id)
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    return new Invitation(
        id, json.getString("enrollmentProofToken"), json.getInt("enrollmentChallenge"));
  }

  private String postAfterConcurrentRename(
      int id, String route, Map<String, ?> body, String lockStatus, String finalStatus)
      throws Exception {
    String committedName = "After " + id;
    WriteOutcome outcome =
        writeWhileRequestWaits(
            id, route, body, lockStatus, "enrollment_name = '" + committedName + "'");
    Response response = outcome.response();
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(
            database.executeQuerySingleValue(
                """
                SELECT enrollment_name || '|' || enrollment_status || '|' || version
                FROM ezkey_enrollment WHERE enrollment_id = %d
                """
                    .formatted(id)))
        .isEqualTo(committedName + "|" + finalStatus + "|" + (outcome.committedVersion() + 1));
    return response.jsonPath().getString("enrollmentName");
  }

  private WriteOutcome writeWhileRequestWaits(
      int id, String route, Map<String, ?> body, String lockStatus, String setClause)
      throws Exception {
    Process writer = database.startPsqlSession();
    Response response;
    long committedVersion;
    try (var commands =
            new BufferedWriter(new OutputStreamWriter(writer.getOutputStream(), UTF_8));
        var replies = new BufferedReader(new InputStreamReader(writer.getInputStream(), UTF_8))) {
      commands.write(
          """
          SET lock_timeout = '3s';
          SET idle_in_transaction_session_timeout = '15s';
          BEGIN;
          SELECT pg_backend_pid();
          UPDATE ezkey_enrollment SET %s, version = version + 1
          WHERE enrollment_id = %d AND enrollment_status = '%s' RETURNING version;
          """
              .formatted(setClause, id, lockStatus));
      commands.flush();
      int writerPid = Integer.parseInt(replies.readLine());
      committedVersion = Long.parseLong(replies.readLine());

      configureForAuthApi(dockerStackConfig);
      var request = given().contentType(ContentType.JSON).body(body);
      var result = CompletableFuture.supplyAsync(() -> request.post(route));
      awaitAuthApiRowLock(writerPid);
      commands.write("COMMIT;\n\\q\n");
      commands.flush();
      assertThat(writer.waitFor(5, TimeUnit.SECONDS)).isTrue();
      assertThat(writer.exitValue()).isZero();
      response = result.get(15, TimeUnit.SECONDS);
    } finally {
      writer.destroyForcibly();
    }

    return new WriteOutcome(response, committedVersion);
  }

  private void awaitAuthApiRowLock(int writerPid) throws InterruptedException {
    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
    String query =
        """
        SELECT 'waiting' FROM pg_stat_activity
        WHERE %d = ANY(pg_blocking_pids(pid))
          AND query ILIKE '%%FOR NO KEY UPDATE%%'
          AND query ILIKE '%%ezkey_enrollment%%'
        """
            .formatted(writerPid);
    while (System.nanoTime() < deadline) {
      if (List.of("waiting").equals(database.executeQuery(query))) {
        return;
      }
      Thread.sleep(50);
    }
    throw new AssertionError("Auth API did not reach the enrollment row lock");
  }

  private record Invitation(int id, String token, int challenge) {}

  private record WriteOutcome(Response response, long committedVersion) {}
}
