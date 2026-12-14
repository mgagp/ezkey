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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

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

  @Test
  @DisplayName("a budget at or above the 95 s proxy timeout warns; one second under does not")
  void warnsWhenBudgetIsNotBelowTheReferenceProxy() {
    assertThat(warningsFor(90)).isEmpty();
    assertThat(warningsFor(94)).isEmpty();
    assertThat(warningsFor(95))
        .singleElement()
        .satisfies(event ->
            assertThat(event.getFormattedMessage())
                .contains("request-budget-seconds=95")
                .contains("reference proxy timeout (95 s)"));
    assertThat(warningsFor(96))
        .singleElement()
        .satisfies(
            event -> assertThat(event.getFormattedMessage()).contains("request-budget-seconds=96"));
  }

  private static List<ILoggingEvent> warningsFor(int budgetSeconds) {
    HttpRequestBudgetProperties properties = new HttpRequestBudgetProperties();
    properties.setRequestBudgetSeconds(budgetSeconds);
    Logger logger = (Logger) LoggerFactory.getLogger(HttpRequestBudgetProperties.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      properties.logEffectiveBudget();
    } finally {
      logger.detachAppender(appender);
    }
    return appender.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
  }
}
