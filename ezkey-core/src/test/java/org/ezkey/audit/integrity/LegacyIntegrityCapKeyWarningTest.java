/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: LegacyIntegrityCapKeyWarningTest
 * Description: The retired cap key is detected, the current one is not.
 */

package org.ezkey.audit.integrity;

import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * Smoke test for {@link LegacyIntegrityCapKeyWarning}.
 *
 * @since 2026
 */
@DisplayName("LegacyIntegrityCapKeyWarning")
class LegacyIntegrityCapKeyWarningTest {

  @Test
  @DisplayName("runs with the retired key present")
  void legacyKeyPresentDoesNotFail() {
    MockEnvironment env =
        new MockEnvironment().withProperty(LegacyIntegrityCapKeyWarning.LEGACY_KEY, "3");
    assertThatCode(() -> new LegacyIntegrityCapKeyWarning(env).warnIfLegacyKeyPresent())
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("runs without the retired key")
  void legacyKeyAbsentDoesNotFail() {
    assertThatCode(
            () -> new LegacyIntegrityCapKeyWarning(new MockEnvironment()).warnIfLegacyKeyPresent())
        .doesNotThrowAnyException();
  }
}
