/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: IntegrationOpenInViewRoutesTest
 * Description: The open-in-view exclusion matches the real Integration API wait route.
 */

package org.ezkey.integration.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import org.ezkey.integration.api.controller.IntegrationApiAuthAttemptController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.server.PathContainer;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Ties {@link IntegrationOpenInViewConfig#WAIT_PATTERN} to the controller mapping (#1603 N1):
 * renaming the wait route without its pattern would put the long poll back under open-in-view.
 *
 * @since 2026
 */
class IntegrationOpenInViewRoutesTest {

  private static final PathPattern WAIT =
      PathPatternParser.defaultInstance.parse(IntegrationOpenInViewConfig.WAIT_PATTERN);

  @Test
  @DisplayName("the wait handler's route is excluded from open-in-view")
  void waitRouteMatchesThePattern() {
    String route = concreteRoute(handler("waitForResponse"));

    assertThat(WAIT.matches(PathContainer.parsePath(route))).as(route).isTrue();
  }

  @Test
  @DisplayName("no other auth-attempt route is excluded")
  void otherAuthAttemptRoutesStayUnderOpenInView() {
    List<String> others =
        Arrays.stream(IntegrationApiAuthAttemptController.class.getDeclaredMethods())
            .filter(m -> AnnotatedElementUtils.hasAnnotation(m, RequestMapping.class))
            .filter(m -> !m.getName().equals("waitForResponse"))
            .map(IntegrationOpenInViewRoutesTest::concreteRoute)
            .toList();

    assertThat(others).isNotEmpty();
    assertThat(others).noneMatch(r -> WAIT.matches(PathContainer.parsePath(r)));
  }

  private static Method handler(String name) {
    List<Method> matches =
        Arrays.stream(IntegrationApiAuthAttemptController.class.getDeclaredMethods())
            .filter(m -> m.getName().equals(name))
            .filter(m -> AnnotatedElementUtils.hasAnnotation(m, RequestMapping.class))
            .toList();
    assertThat(matches).as("%s is a single mapped handler", name).hasSize(1);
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
