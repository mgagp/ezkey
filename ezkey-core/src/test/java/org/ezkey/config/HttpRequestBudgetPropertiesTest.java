/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: HttpRequestBudgetPropertiesTest
 * Description: The wait slice is the budget minus a margin, never above the wait service limit.
 */

package org.ezkey.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link HttpRequestBudgetProperties}.
 *
 * @since 2026
 */
@DisplayName("HttpRequestBudgetProperties")
class HttpRequestBudgetPropertiesTest {

  @Test
  @DisplayName("default budget is 90 s and the wait slice 80 s")
  void defaults() {
    HttpRequestBudgetProperties properties = new HttpRequestBudgetProperties();
    assertThat(properties.getRequestBudgetSeconds()).isEqualTo(90);
    assertThat(properties.maxWaitSeconds()).isEqualTo(80);
  }

  @Test
  @DisplayName("the slice never exceeds the 300 s the wait service accepts")
  void sliceIsClampedAtWaitServiceLimit() {
    HttpRequestBudgetProperties properties = new HttpRequestBudgetProperties();
    properties.setRequestBudgetSeconds(3600);
    assertThat(properties.maxWaitSeconds()).isEqualTo(300);
    properties.setRequestBudgetSeconds(20);
    assertThat(properties.maxWaitSeconds()).isEqualTo(10);
  }
}
