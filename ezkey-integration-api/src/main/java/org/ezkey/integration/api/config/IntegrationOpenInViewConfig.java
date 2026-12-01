/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 *
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Configuration: IntegrationOpenInViewConfig
 */

package org.ezkey.integration.api.config;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Open-in-view as before on every route, except the long-poll wait.
 *
 * <p>With open-in-view, the session holds its database connection until the response. {@code GET
 * /api/v1/auth-attempts/{id}/wait} waits up to 300 seconds for a device, so under open-in-view more
 * concurrent waits than the pool size exhausted it (#1603). {@code spring.jpa.open-in-view=false}
 * turns off Spring Boot's own interceptor, and this registers the same interceptor with that one
 * exclusion.
 *
 * @since 2026
 */
@Configuration
public class IntegrationOpenInViewConfig implements WebMvcConfigurer {

  /** The long-poll wait, which must not hold a database connection. */
  static final String WAIT_PATTERN = "/api/v1/auth-attempts/*/wait";

  private final ObjectProvider<EntityManagerFactory> entityManagerFactory;

  /**
   * Builds the configuration.
   *
   * @param entityManagerFactory absent in web-only test slices
   */
  public IntegrationOpenInViewConfig(ObjectProvider<EntityManagerFactory> entityManagerFactory) {
    this.entityManagerFactory = entityManagerFactory;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    EntityManagerFactory factory = entityManagerFactory.getIfAvailable();
    if (factory == null) {
      return;
    }
    OpenEntityManagerInViewInterceptor interceptor = new OpenEntityManagerInViewInterceptor();
    interceptor.setEntityManagerFactory(factory);
    registry.addWebRequestInterceptor(interceptor).excludePathPatterns(WAIT_PATTERN);
  }
}
