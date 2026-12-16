package org.ezkey.demo.device.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EnrollmentVerifyPayloadUtilTest {

  @Test
  void buildVerifyDevicePayload_matchesCanonicalFiveSegmentFormat() {
    assertThat(
            EnrollmentVerifyPayloadUtil.buildVerifyDevicePayload(
                "tok", 42, 123456, "spki", EnrollmentVerifyPayloadUtil.DEVICE_KEY_ALGORITHM))
        .isEqualTo("tok|42|123456|spki|ec-p256");
  }
}
