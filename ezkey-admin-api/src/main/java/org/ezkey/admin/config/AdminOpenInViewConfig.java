/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 *
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Configuration: AdminOpenInViewConfig
 */

package org.ezkey.admin.config;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Open-in-view as before on every route, except the QR delivery send and the routes that wait.
 *
 * <p>With open-in-view, the session holds its database connection until the response. A send calls
 * a slow external service, so it must not hold one. The login, {@code passwordless-wait} and auth
 * attempt wait routes wait for a device (or run out a decoy timer) and the login and cancel routes
 * wait out the response floor: under open-in-view each held a connection for that whole time, and
 * anonymous decoy waits exhausted the pool (#1603). {@code spring.jpa.open-in-view=false} turns off
 * Spring Boot's own interceptor, and this registers the same interceptor with those exclusions.
 *
 * @since 2026
 */
@Configuration
public class AdminOpenInViewConfig implements WebMvcConfigurer {

  /** Routes that call an external service and must not hold a database connection. */
  static final String QR_DELIVERY_SEND_PATTERN = "/api/v1/enrollments/*/qr-delivery";

  /** Routes that wait (long-poll, decoy timer, response floor) and must not hold a connection. */
  static final String[] WAITING_PATTERNS = {
    "/api/v1/admin/auth/login",
    "/api/v1/admin/auth/passwordless-wait",
    "/api/v1/admin/auth/passwordless-cancel",
    "/api/v1/auth-attempts/*/wait"
  };

  private final ObjectProvider<EntityManagerFactory> entityManagerFactory;

  /**
   * Builds the configuration.
   *
   * @param entityManagerFactory absent in web-only test slices
   */
  public AdminOpenInViewConfig(ObjectProvider<EntityManagerFactory> entityManagerFactory) {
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
    registry
        .addWebRequestInterceptor(interceptor)
        .excludePathPatterns(QR_DELIVERY_SEND_PATTERN)
        .excludePathPatterns(WAITING_PATTERNS);
  }
}
