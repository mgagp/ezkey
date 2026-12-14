/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminAuthAttemptWaitRequestFactoryTest
 * Description: Unit tests for {@link AdminAuthAttemptWaitRequestFactory}.
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link AdminAuthAttemptWaitRequestFactory}.
 *
 * @since 2025
 */
@DisplayName("AdminAuthAttemptWaitRequestFactory")
class AdminAuthAttemptWaitRequestFactoryTest {

  private static final int MAX_WAIT = 80;

  @Test
  @DisplayName("forNewAttempt adds slack below the slice")
  void forNewAttempt_addsSlack() {
    var req = AdminAuthAttemptWaitRequestFactory.forNewAttempt(30, MAX_WAIT);
    assertThat(req.getTimeout()).isEqualTo(45);
    assertThat(req.getPolling()).isEqualTo(AdminAuthAttemptWaitRequestFactory.POLLING_SECONDS);
  }

  @Test
  @DisplayName("forNewAttempt caps a long TTL at the wait slice")
  void forNewAttempt_capsLargeTtlAtSlice() {
    var req = AdminAuthAttemptWaitRequestFactory.forNewAttempt(600, MAX_WAIT);
    assertThat(req.getTimeout()).isEqualTo(MAX_WAIT);
  }

  @Test
  @DisplayName("forNewAttempt uses the slice when ttl null")
  void forNewAttempt_usesSliceWhenTtlNull() {
    var req = AdminAuthAttemptWaitRequestFactory.forNewAttempt(null, MAX_WAIT);
    assertThat(req.getTimeout()).isEqualTo(MAX_WAIT);
  }

  @Test
  @DisplayName("forNewAttempt treats zero and negative ttl as missing and uses the slice")
  void forNewAttempt_nonPositiveTtlUsesSlice() {
    assertThat(AdminAuthAttemptWaitRequestFactory.forNewAttempt(0, MAX_WAIT).getTimeout())
        .isEqualTo(MAX_WAIT);
    assertThat(AdminAuthAttemptWaitRequestFactory.forNewAttempt(-5, MAX_WAIT).getTimeout())
        .isEqualTo(MAX_WAIT);
  }

  @Test
  @DisplayName("forLoadedAttempt uses remaining time plus slack under the slice")
  void forLoadedAttempt_usesRemainingPlusSlack() {
    AuthAttempt attempt = new AuthAttempt();
    attempt.setExpiresAt(OffsetDateTime.now().plusSeconds(40));
    var req = AdminAuthAttemptWaitRequestFactory.forLoadedAttempt(attempt, MAX_WAIT);
    assertThat(req.getTimeout()).isBetween(40, 56);
    assertThat(req.getPolling()).isEqualTo(AdminAuthAttemptWaitRequestFactory.POLLING_SECONDS);
  }

  @Test
  @DisplayName("forLoadedAttempt never exceeds the slice, even for a 120 s attempt")
  void forLoadedAttempt_neverExceedsSlice() {
    AuthAttempt attempt = new AuthAttempt();
    attempt.setExpiresAt(OffsetDateTime.now().plusSeconds(120));
    var req = AdminAuthAttemptWaitRequestFactory.forLoadedAttempt(attempt, MAX_WAIT);
    assertThat(req.getTimeout()).isEqualTo(MAX_WAIT);
  }

  @Test
  @DisplayName("forLoadedAttempt uses the slice when expiresAt null")
  void forLoadedAttempt_usesSliceWhenExpiresAtNull() {
    var req = AdminAuthAttemptWaitRequestFactory.forLoadedAttempt(new AuthAttempt(), MAX_WAIT);
    assertThat(req.getTimeout()).isEqualTo(MAX_WAIT);
  }
}
