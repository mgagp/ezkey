/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

import java.net.URI;
import org.ezkey.audit.integrity.AuditChainHeartbeatGuardService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.context.request.ServletWebRequest;

@DisplayName("GlobalExceptionHandler unsupported media type")
class GlobalExceptionHandlerUnsupportedMediaTypeTest {

  @Test
  @DisplayName("XML or other unsupported media maps to 415 instead of 500")
  void unsupportedMediaTypeMapsTo415() {
    GlobalExceptionHandler handler =
        new GlobalExceptionHandler(mock(AuditChainHeartbeatGuardService.class));
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setRequestURI("/api/v1/enrollments/bind");

    HttpMediaTypeNotSupportedException ex =
        new HttpMediaTypeNotSupportedException(
            MediaType.APPLICATION_XML, java.util.List.of(MediaType.APPLICATION_JSON));

    ResponseEntity<ProblemDetail> response =
        handler.handleUnsupportedMediaType(ex, new ServletWebRequest(request));

    assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, response.getStatusCode());
    ProblemDetail body = response.getBody();
    assertNotNull(body);
    assertEquals(415, body.getStatus());
    assertEquals(URI.create(AuthApiProblemCatalog.TYPE_UNSUPPORTED_MEDIA_TYPE), body.getType());
    assertEquals(AuthApiProblemCatalog.TITLE_UNSUPPORTED_MEDIA_TYPE, body.getTitle());
    assertEquals(AuthApiProblemCatalog.DETAIL_UNSUPPORTED_MEDIA_TYPE, body.getDetail());
  }
}
