/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: DomainExceptionHandlerHeavyActionBusyTest
 * Description: Re-encryption trigger refused by a busy heavy-action slot maps to 409 (#791).
 */

package org.ezkey.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.ezkey.audit.exception.HeavyActionBusyException;
import org.ezkey.audit.integrity.IntegrityHeavyCryptoGate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Unit tests for {@link DomainExceptionHandler} handling of {@link HeavyActionBusyException}.
 *
 * @since 2026
 */
@DisplayName("DomainExceptionHandler HeavyActionBusyException")
class DomainExceptionHandlerHeavyActionBusyTest {

  @Test
  @DisplayName("busy maps to HTTP 409 heavy-action-busy with busyHolder and Retry-After")
  void busyMapsTo409() {
    DomainExceptionHandler handler = new DomainExceptionHandler();
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setRequestURI("/api/v1/encryption-keys/reencrypt/trigger");

    ResponseEntity<ProblemDetail> response =
        handler.handleHeavyActionBusyException(
            new HeavyActionBusyException(IntegrityHeavyCryptoGate.Holder.NIGHTLY), request);

    assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
    assertEquals(
        DomainExceptionHandler.INTEGRITY_BUSY_RETRY_AFTER_SECONDS,
        response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
    ProblemDetail body = response.getBody();
    assertNotNull(body);
    assertEquals("https://ezkey.io/problems/domain/heavy-action-busy", body.getType().toString());
    assertEquals("NIGHTLY", body.getProperties().get("busyHolder"));
  }
}
