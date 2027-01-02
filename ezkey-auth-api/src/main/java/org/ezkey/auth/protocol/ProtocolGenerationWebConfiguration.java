/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Configuration: ProtocolGenerationWebConfiguration
 * Description: Wires the protocol generation check in front of the device operations.
 */

package org.ezkey.auth.protocol;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Registers {@link ProtocolGenerationInterceptor} on the device operations and documents its
 * header.
 *
 * <p>The whole enrollment and auth-attempt prefixes are covered, so a new device operation is
 * checked by default. Public instance metadata is not part of the device protocol.
 *
 * @since 2026
 */
@Configuration
public class ProtocolGenerationWebConfiguration {

  private static final List<String> DEVICE_PREFIXES =
      List.of("/api/v1/enrollments/", "/api/v1/auth-attempts/");

  /** Ahead of the audit-chain heartbeat (order 0): a permanent refusal beats a "retry later". */
  private static final int BEFORE_OTHER_INTERCEPTORS = -100;

  static boolean isDevicePath(String path) {
    return DEVICE_PREFIXES.stream().anyMatch(path::startsWith);
  }

  /**
   * MVC registrar for the generation check.
   *
   * @param meterRegistry registry for the generation counter
   * @return WebMvcConfigurer hook
   */
  @Bean
  public WebMvcConfigurer protocolGenerationInterceptorRegistration(MeterRegistry meterRegistry) {
    return new WebMvcConfigurer() {
      @Override
      public void addInterceptors(InterceptorRegistry registry) {
        registry
            .addInterceptor(new ProtocolGenerationInterceptor(meterRegistry))
            .addPathPatterns(DEVICE_PREFIXES.stream().map(prefix -> prefix + "**").toList())
            .order(BEFORE_OTHER_INTERCEPTORS);
      }
    };
  }

  /**
   * Documents the optional header on the device operations.
   *
   * @return OpenAPI customizer
   */
  @Bean
  public OpenApiCustomizer protocolGenerationOpenApiCustomizer() {
    return new ProtocolGenerationOpenApiCustomizer();
  }
}
