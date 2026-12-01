/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.servlet.http.HttpServletRequestWrapper;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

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

  @Test
  @DisplayName("mixed-case JSON content type does not bypass the cap (#1586 D1)")
  void rejectsOversizedBodyWithMixedCaseJsonContentType() throws Exception {
    MockHttpServletRequest request = jsonRequest(new byte[256 * 1024 + 1]);
    request.setContentType("Application/JSON");
    MockHttpServletResponse response = new MockHttpServletResponse();
    AtomicInteger calls = new AtomicInteger();

    filter.doFilter(request, response, (req, res) -> calls.incrementAndGet());

    assertEquals(413, response.getStatus());
    assertEquals(0, calls.get());
  }

  @ParameterizedTest(name = "Content-Type \"{0}\" is capped")
  @ValueSource(strings = {"application/problem+JSON", "APPLICATION/JSON; charset=UTF-8", "json"})
  @DisplayName("+json, upper-case and malformed content types are capped (#1586 D1)")
  void capsJsonSuffixUpperCaseAndMalformedContentTypes(String contentType) throws Exception {
    MockHttpServletRequest request = jsonRequest(new byte[256 * 1024 + 1]);
    request.setContentType(contentType);
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, new MockFilterChain());

    assertEquals(413, response.getStatus());
  }

  @Test
  @DisplayName("missing content type is capped (#1586 D1)")
  void capsMissingContentType() throws Exception {
    MockHttpServletRequest request = jsonRequest(new byte[256 * 1024 + 1]);
    request.setContentType(null);
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, new MockFilterChain());

    assertEquals(413, response.getStatus());
  }

  @Test
  @DisplayName("chunked body without a declared length is read up to the cap (#1586 D1)")
  void rejectsOversizedChunkedBody() throws Exception {
    MockHttpServletRequest declared = jsonRequest(new byte[256 * 1024 + 1]);
    HttpServletRequestWrapper chunked =
        new HttpServletRequestWrapper(declared) {
          @Override
          public int getContentLength() {
            return -1;
          }

          @Override
          public long getContentLengthLong() {
            return -1L;
          }
        };
    MockHttpServletResponse response = new MockHttpServletResponse();
    AtomicInteger calls = new AtomicInteger();

    filter.doFilter(chunked, response, (req, res) -> calls.incrementAndGet());

    assertEquals(413, response.getStatus());
    assertEquals(0, calls.get());
  }

  @Test
  @DisplayName("413 body is valid JSON when the path holds a quote and a backslash (#1586 D2)")
  void payloadTooLargeBodyEscapesPath() throws Exception {
    String path = "/probe/\"quoted\"/back\\slash";
    MockHttpServletRequest request = jsonRequest(new byte[256 * 1024 + 1]);
    request.setRequestURI(path);
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, new MockFilterChain());

    JsonNode body = JsonMapper.builder().build().readTree(response.getContentAsString());
    assertEquals(413, body.get("status").asInt());
    assertEquals("https://ezkey.io/problems/resource/payload-too-large", body.get("type").asText());
    assertEquals(path, body.get("path").asText());
    assertTrue(response.getContentType().startsWith("application/problem+json"));
  }

  @Test
  @DisplayName("well-formed non-JSON content type keeps its existing behaviour")
  void formBodyIsNotWrapped() throws Exception {
    MockHttpServletRequest request = jsonRequest(new byte[256 * 1024 + 1]);
    request.setContentType("application/x-www-form-urlencoded");
    MockHttpServletResponse response = new MockHttpServletResponse();
    AtomicInteger calls = new AtomicInteger();

    filter.doFilter(request, response, (req, res) -> calls.incrementAndGet());

    assertEquals(200, response.getStatus());
    assertEquals(1, calls.get());
  }

  private static MockHttpServletRequest jsonRequest(byte[] body) {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/probe");
    request.setContentType("application/json");
    request.setContent(body);
    return request;
  }
}
