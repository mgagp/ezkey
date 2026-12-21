package org.ezkey.demo.device.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Ensures {@link org.ezkey.demo.device.service.EnrollmentStoreService.Record} round-trips through
 * the same ObjectMapper configuration used by the store (demo enrollment JSON files).
 */
class EnrollmentStoreRecordJsonRoundtripTest {

  @Test
  void enrollmentProofToken_roundTrips() throws Exception {
    ObjectMapper mapper = new ObjectMapper();
    EnrollmentStoreService.Record original =
        new EnrollmentStoreService.Record(
            2,
            null,
            "Name",
            null,
            "integ-pk",
            "proof-token-value",
            "dev-pub",
            "dev-priv",
            "Device",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            "NONE");
    byte[] json = mapper.writeValueAsBytes(original);
    String asText = new String(json, java.nio.charset.StandardCharsets.UTF_8);
    assertThat(asText).contains("enrollmentProofToken");
    assertThat(asText).contains("proof-token-value");

    EnrollmentStoreService.Record back =
        mapper.readValue(json, EnrollmentStoreService.Record.class);
    assertThat(back.enrollmentProofToken()).isEqualTo("proof-token-value");
  }

  @Test
  void enrollmentUrl_roundTrips() throws Exception {
    ObjectMapper mapper = new ObjectMapper();
    EnrollmentStoreService.Record original =
        new EnrollmentStoreService.Record(
            3,
            null,
            "Name",
            "http://localhost:8080",
            "integ-pk",
            "proof-token-value",
            "dev-pub",
            "dev-priv",
            "Device",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            "NONE");
    byte[] json = mapper.writeValueAsBytes(original);
    String asText = new String(json, java.nio.charset.StandardCharsets.UTF_8);
    assertThat(asText).contains("enrollmentUrl");
    assertThat(asText).contains("http://localhost:8080");

    EnrollmentStoreService.Record back =
        mapper.readValue(json, EnrollmentStoreService.Record.class);
    assertThat(back.enrollmentUrl()).isEqualTo("http://localhost:8080");
  }

  @Test
  void autoSignIn_isOffByDefaultAndRoundTrips() throws Exception {
    ObjectMapper mapper = new ObjectMapper();
    EnrollmentStoreService.Record off =
        new EnrollmentStoreService.Record(
            4, null, "Name", null, "ik", "pt", "dp", "dk", "D", null, null, null, null, null, null,
            null, "NONE");
    assertThat(off.autoSignInEnabled()).isFalse();
    byte[] json = mapper.writeValueAsBytes(off.withAutoSignIn(true));
    assertThat(mapper.readValue(json, EnrollmentStoreService.Record.class).autoSignInEnabled())
        .isTrue();
    // A file written before the flag existed reads as off.
    byte[] legacy = mapper.writeValueAsBytes(off);
    String text = new String(legacy, java.nio.charset.StandardCharsets.UTF_8);
    String withoutFlag = text.replace(",\"autoSignInEnabled\":false", "");
    assertThat(
            mapper.readValue(withoutFlag, EnrollmentStoreService.Record.class).autoSignInEnabled())
        .isFalse();
  }

  @Test
  void legacyFileWithRemovedChallengeFlag_stillLoads() throws Exception {
    // Enrollment files written before #1646 carry authAttemptChallengeRequired; the flag is gone
    // (every attempt carries a code) and must be ignored, not fail the load.
    String legacy =
        "{\"enrollmentId\":4,\"enrollmentName\":\"Name\",\"devicePublicKey\":\"dev-pub\","
            + "\"authAttemptChallengeRequired\":true,\"deviceLabel\":\"Device\"}";
    EnrollmentStoreService.Record back =
        new ObjectMapper().readValue(legacy, EnrollmentStoreService.Record.class);
    assertThat(back.enrollmentId()).isEqualTo(4);
    assertThat(back.deviceLabel()).isEqualTo("Device");
    assertThat(new ObjectMapper().writeValueAsString(back))
        .doesNotContain("authAttemptChallengeRequired");
  }
}
