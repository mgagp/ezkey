/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: LogIpTruncatorTest
 * Description: Client IP truncation for application logs (#1722).
 */

package org.ezkey.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("LogIpTruncator (#1722)")
class LogIpTruncatorTest {

  @ParameterizedTest
  @CsvSource({
    "203.0.113.77, 203.0.113.0/24",
    "' 203.0.113.77 ', 203.0.113.0/24",
    "127.0.0.1, 127.0.0.0/24",
    "2001:db8:abcd:12:34:56:78:9a, 2001:db8:abcd::/48",
    "2001:0DB8:ABCD::1, 2001:db8:abcd::/48",
    "::1, ::/48",
    "0:0:0:0:0:0:0:1, ::/48",
    "::ffff:203.0.113.77, 203.0.113.0/24",
    "::ffff:cb00:714d, 203.0.113.0/24",
    "fe80::1234:5678%eth0, fe80::/48",
    "fe80::1234:5678%12, fe80::/48",
    "2002:cb00:714d::1, 2002:cb00:7100::/40"
  })
  void truncates(String input, String expected) {
    assertThat(LogIpTruncator.truncateForLog(input)).isEqualTo(expected);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "localhost",
        "client.example.com",
        "203.0.113.77:443",
        "[2001:db8::1]:443",
        "203.0.113.0/24",
        "203.0.113.*",
        "3405803853",
        "0xcb.0.113.77",
        "203.0.113.77, 198.51.100.1",
        "203.0.113.77\r\ninjected",
        "%eth0"
      })
  @DisplayName("anything but a single IP literal is not echoed")
  void unparseableIsNotEchoed(String input) {
    assertThat(LogIpTruncator.truncateForLog(input)).isEqualTo("invalid");
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = "   ")
  void absentIsUnknown(String input) {
    assertThat(LogIpTruncator.truncateForLog(input)).isEqualTo("unknown");
  }

  @Test
  @DisplayName("text after a zone id is dropped, control characters included")
  void zoneTextIsDropped() {
    assertThat(LogIpTruncator.truncateForLog("fe80::1%eth0\r\ninjected")).isEqualTo("fe80::/48");
  }
}
