/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.config;

import jakarta.annotation.PostConstruct;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Prevents a deployment declared as rate-limit-required from starting with throttles disabled. */
@Component
public class RateLimitDeploymentGuard {

  private final Environment environment;

  public RateLimitDeploymentGuard(Environment environment) {
    this.environment = environment;
  }

  @PostConstruct
  void validateRateLimits() {
    if (!environment.getProperty("ezkey.runtime.require-rate-limits", Boolean.class, false)) {
      return;
    }

    String application = environment.getProperty("spring.application.name", "");
    String[] properties =
        switch (application) {
          case "ezkey-admin-api" ->
              new String[] {
                "ezkey.admin.rate-limit.enabled", "ezkey.admin-operations.rate-limit.enabled"
              };
          case "ezkey-auth-api" -> new String[] {"ezkey.rate-limit.enabled"};
          case "ezkey-integration-api" -> new String[] {"ezkey.api-key.rate-limit.enabled"};
          default -> new String[0];
        };

    for (String property : properties) {
      if (!environment.getProperty(property, Boolean.class, true)) {
        throw new IllegalStateException(
            "Deployment requires rate limits, but " + property + " is false");
      }
    }
  }
}
