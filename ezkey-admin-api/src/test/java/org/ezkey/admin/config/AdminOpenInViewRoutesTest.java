/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminOpenInViewRoutesTest
 * Description: The open-in-view exclusions match the real routes that wait or call out.
 */

package org.ezkey.admin.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.ezkey.admin.controller.AdminAuthController;
import org.ezkey.admin.controller.AuthAttemptController;
import org.ezkey.admin.controller.EnrollmentQrDeliveryController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.server.PathContainer;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Ties {@link AdminOpenInViewConfig}'s exclusions to the controller mappings (#1603 N1): renaming a
 * waiting route without its pattern would silently put it back under open-in-view, where the
 * request's session holds a connection for the whole wait.
 *
 * @since 2026
 */
class AdminOpenInViewRoutesTest {

  /** Handlers that wait (long poll, decoy timer, response floor) or call an external service. */
  private static final List<Method> EXCLUDED_HANDLERS =
      List.of(
          handler(AdminAuthController.class, "login"),
          handler(AdminAuthController.class, "passwordlessWait"),
          handler(AdminAuthController.class, "passwordlessCancel"),
          handler(AuthAttemptController.class, "waitForResponse"),
          handler(EnrollmentQrDeliveryController.class, "send"));

  @Test
  @DisplayName("every waiting or calling-out route is excluded from open-in-view")
  void everyExcludedHandlerRouteMatchesAPattern() {
    List<PathPattern> patterns = patterns();
    for (Method handler : EXCLUDED_HANDLERS) {
      String route = concreteRoute(handler);
      assertThat(patterns)
          .as("%s.%s (%s) is excluded", handler.getDeclaringClass().getSimpleName(), handler, route)
          .anyMatch(p -> p.matches(PathContainer.parsePath(route)));
    }
  }

  @Test
  @DisplayName("every open-in-view exclusion matches a real route")
  void everyPatternMatchesAHandlerRoute() {
    List<String> routes =
        EXCLUDED_HANDLERS.stream().map(AdminOpenInViewRoutesTest::concreteRoute).toList();
    for (PathPattern pattern : patterns()) {
      assertThat(routes)
          .as("pattern %s matches a controller route", pattern)
          .anyMatch(r -> pattern.matches(PathContainer.parsePath(r)));
    }
  }

  @Test
  @DisplayName("ordinary routes stay under open-in-view")
  void ordinaryRoutesAreNotExcluded() {
    assertThat(patterns())
        .noneMatch(p -> p.matches(PathContainer.parsePath("/api/v1/auth-attempts/42")))
        .noneMatch(p -> p.matches(PathContainer.parsePath("/api/v1/admin/auth/me")));
  }

  private static List<PathPattern> patterns() {
    PathPatternParser parser = PathPatternParser.defaultInstance;
    return Stream.concat(
            Arrays.stream(AdminOpenInViewConfig.WAITING_PATTERNS),
            Stream.of(AdminOpenInViewConfig.QR_DELIVERY_SEND_PATTERN))
        .map(parser::parse)
        .toList();
  }

  private static Method handler(Class<?> controller, String name) {
    List<Method> matches =
        Arrays.stream(controller.getDeclaredMethods())
            .filter(m -> m.getName().equals(name))
            .filter(m -> AnnotatedElementUtils.hasAnnotation(m, RequestMapping.class))
            .toList();
    assertThat(matches).as("%s.%s is a single mapped handler", controller, name).hasSize(1);
    return matches.getFirst();
  }

  /** Class and method mapping joined, with each path variable replaced by a sample id. */
  private static String concreteRoute(Method handler) {
    RequestMapping base =
        AnnotatedElementUtils.findMergedAnnotation(
            handler.getDeclaringClass(), RequestMapping.class);
    RequestMapping mapping =
        AnnotatedElementUtils.findMergedAnnotation(handler, RequestMapping.class);
    String prefix = base == null || base.path().length == 0 ? "" : base.path()[0];
    String suffix = mapping == null || mapping.path().length == 0 ? "" : mapping.path()[0];
    return (prefix + suffix).replaceAll("\\{[^}]+}", "42");
  }
}
