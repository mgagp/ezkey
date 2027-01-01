/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Class: ProtocolGenerationInterceptor
 * Description: Refuses unsupported protocol generations before the request body is read.
 */

package org.ezkey.auth.protocol;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Reads the protocol generation of a device request and refuses an unsupported one (#2036).
 *
 * <p>It runs before the body is read, so a refusal comes before any proof check, database access or
 * attempt claim. A missing header means generation 1. The rate-limit filter runs earlier, so
 * refused requests still spend the client-IP budget.
 *
 * <p>Each request is counted in {@value #METRIC} with a bounded {@code generation} tag: {@code
 * absent}, a supported generation, or {@code unsupported}. The raw value is never logged or tagged.
 *
 * @since 2026
 */
public class ProtocolGenerationInterceptor implements HandlerInterceptor {

  /** Counter of device requests by protocol generation. */
  public static final String METRIC = "ezkey.auth.protocol.generation.requests";

  private static final String TAG = "generation";

  private final MeterRegistry meterRegistry;

  /**
   * Creates the interceptor.
   *
   * @param meterRegistry registry for the generation counter
   */
  public ProtocolGenerationInterceptor(MeterRegistry meterRegistry) {
    this.meterRegistry = meterRegistry;
  }

  @Override
  public boolean preHandle(
      @NonNull HttpServletRequest request,
      @NonNull HttpServletResponse response,
      @NonNull Object handler) {
    List<String> values = Collections.list(request.getHeaders(ProtocolGenerations.HEADER));
    if (values.isEmpty()) {
      count("absent");
      return true;
    }
    if (values.size() == 1 && ProtocolGenerations.isSupported(values.getFirst())) {
      count(values.getFirst());
      return true;
    }
    count("unsupported");
    throw new UnsupportedProtocolGenerationException();
  }

  private void count(String generation) {
    meterRegistry.counter(METRIC, TAG, generation).increment();
  }
}
