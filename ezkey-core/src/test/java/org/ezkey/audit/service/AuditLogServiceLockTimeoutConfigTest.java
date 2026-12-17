/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuditLogServiceLockTimeoutConfigTest
 * Description: ezkey.audit.write.lock-timeout outside the range PostgreSQL accepts stops startup.
 */

package org.ezkey.audit.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import org.ezkey.audit.domain.repository.AuditLogRepository;
import org.ezkey.audit.integrity.AuditChainCheckpointRepository;
import org.ezkey.audit.integrity.AuditHmacService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Bounds of {@code ezkey.audit.write.lock-timeout} (#1767).
 *
 * @since 2026
 */
class AuditLogServiceLockTimeoutConfigTest {

  @SuppressWarnings("unchecked")
  private static AuditLogService service(Duration lockTimeout) {
    return new AuditLogService(
        mock(AuditLogRepository.class),
        mock(AuditChainCheckpointRepository.class),
        mock(AuditHmacService.class),
        mock(PlatformTransactionManager.class),
        mock(ObjectProvider.class),
        lockTimeout);
  }

  @Test
  @DisplayName("outside 1 ms .. 2147483647 ms the service refuses to start")
  void outOfRange_isRejected() {
    for (Duration bad :
        new Duration[] {Duration.ZERO, Duration.ofSeconds(-1), Duration.ofDays(30)}) {
      assertThatThrownBy(() -> service(bad))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("ezkey.audit.write.lock-timeout");
    }
  }

  @Test
  @DisplayName("the default and the edges are accepted")
  void inRange_isAccepted() {
    assertThatCode(() -> service(AuditLogService.DEFAULT_LOCK_TIMEOUT)).doesNotThrowAnyException();
    assertThatCode(() -> service(Duration.ofMillis(1))).doesNotThrowAnyException();
    assertThatCode(() -> service(Duration.ofMillis(Integer.MAX_VALUE))).doesNotThrowAnyException();
  }
}
