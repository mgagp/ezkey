/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.integration.repository;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.lang.reflect.Method;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.QueryHints;

/**
 * The auto-accept switch locks the integration row with a bounded wait (#1922).
 *
 * @since 2026
 */
@DisplayName("IntegrationRepository findByIdForUpdate lock hints (#1922)")
class IntegrationRepositoryLockHintsTest {

  @Test
  @DisplayName("the locked read is a pessimistic write that gives up after 5 seconds")
  void findByIdForUpdate_locksWithBoundedWait() throws Exception {
    Method method = IntegrationRepository.class.getMethod("findByIdForUpdate", Integer.class);

    Lock lock = method.getAnnotation(Lock.class);
    assertThat(lock).isNotNull();
    assertThat(lock.value()).isEqualTo(LockModeType.PESSIMISTIC_WRITE);

    QueryHints hints = method.getAnnotation(QueryHints.class);
    assertThat(hints).isNotNull();
    assertThat(hints.value()).hasSize(1);
    QueryHint hint = hints.value()[0];
    assertThat(hint.name()).isEqualTo("jakarta.persistence.lock.timeout");
    assertThat(hint.value()).isEqualTo("5000");
  }
}
