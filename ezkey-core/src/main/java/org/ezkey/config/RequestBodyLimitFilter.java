/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Rejects oversized request bodies (more than 256 KiB) before controller deserialization.
 *
 * <p>The cap applies to POST, PUT and PATCH whenever the body may reach a JSON reader: a JSON or
 * {@code +json} media type in any letter case, and also a missing or malformed {@code
 * Content-Type}, so a header trick never bypasses it (#1586 D1). A body without a declared length
 * (chunked) is read up to the cap plus one byte.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestBodyLimitFilter extends OncePerRequestFilter {

  private static final int MAX_BODY_BYTES = 256 * 1024;
  private static final Set<String> BODY_METHODS = Set.of("POST", "PUT", "PATCH");
  private static final ObjectMapper JSON = JsonMapper.builder().build();

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    if (!BODY_METHODS.contains(request.getMethod()) || !mayCarryJson(request)) {
      filterChain.doFilter(request, response);
      return;
    }

    if (request.getContentLengthLong() > MAX_BODY_BYTES) {
      writePayloadTooLarge(request, response);
      return;
    }

    byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
    if (body.length > MAX_BODY_BYTES) {
      writePayloadTooLarge(request, response);
      return;
    }
    filterChain.doFilter(new ReplayableRequest(request, body), response);
  }

  private static boolean mayCarryJson(HttpServletRequest request) {
    String contentType = request.getContentType();
    if (contentType == null || contentType.isBlank()) {
      return true;
    }
    MediaType mediaType;
    try {
      mediaType = MediaType.parseMediaType(contentType);
    } catch (InvalidMediaTypeException ex) {
      return true;
    }
    return mediaType.isCompatibleWith(MediaType.APPLICATION_JSON)
        || "json".equalsIgnoreCase(mediaType.getSubtypeSuffix());
  }

  private static void writePayloadTooLarge(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
    response.setContentType("application/problem+json");
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    Map<String, Object> problem = new LinkedHashMap<>();
    problem.put("status", HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
    problem.put("title", "Payload too large");
    problem.put("detail", "The request body must not exceed " + MAX_BODY_BYTES + " bytes.");
    problem.put("type", "https://ezkey.io/problems/resource/payload-too-large");
    problem.put("path", request.getRequestURI());
    JSON.writeValue(response.getWriter(), problem);
  }

  private static final class ReplayableRequest extends HttpServletRequestWrapper {

    private final byte[] body;

    private ReplayableRequest(HttpServletRequest request, byte[] body) {
      super(request);
      this.body = body;
    }

    @Override
    public int getContentLength() {
      return body.length;
    }

    @Override
    public long getContentLengthLong() {
      return body.length;
    }

    @Override
    public ServletInputStream getInputStream() {
      ByteArrayInputStream input = new ByteArrayInputStream(body);
      return new ServletInputStream() {
        @Override
        public int read() {
          return input.read();
        }

        @Override
        public boolean isFinished() {
          return input.available() == 0;
        }

        @Override
        public boolean isReady() {
          return true;
        }

        @Override
        public void setReadListener(ReadListener readListener) {
          // Byte-array request bodies are always ready.
        }
      };
    }

    @Override
    public BufferedReader getReader() {
      String encoding = getCharacterEncoding();
      return new BufferedReader(
          new InputStreamReader(
              getInputStream(),
              encoding == null
                  ? StandardCharsets.UTF_8
                  : java.nio.charset.Charset.forName(encoding)));
    }
  }
}
