/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@DisplayName("Request body limit filter")
class RequestBodyLimitFilterTest {

  private final RequestBodyLimitFilter filter = new RequestBodyLimitFilter();

  @Test
  @DisplayName("content below limit is replayable by controller layer")
  void belowLimitPassesThrough() throws Exception {
    MockHttpServletRequest request =
        jsonRequest(
            "{\"enrollmentProofToken\":\"bounded-canary\"}".getBytes(StandardCharsets.UTF_8));
    MockHttpServletResponse response = new MockHttpServletResponse();
    AtomicInteger calls = new AtomicInteger();

    filter.doFilter(request, response, (req, res) -> calls.incrementAndGet());

    assertEquals(200, response.getStatus());
    assertEquals(1, calls.get());
  }

  @Test
  @DisplayName("declared body above limit returns 413")
  void declaredOversizeReturns413() throws Exception {
    MockHttpServletRequest request = jsonRequest(new byte[256 * 1024 + 1]);
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, new MockFilterChain());

    assertEquals(413, response.getStatus());
    assertTrue(response.getContentAsString().contains("payload-too-large"));
  }

  private static MockHttpServletRequest jsonRequest(byte[] body) {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/probe");
    request.setContentType("application/json");
    request.setContent(body);
    return request;
  }
}
