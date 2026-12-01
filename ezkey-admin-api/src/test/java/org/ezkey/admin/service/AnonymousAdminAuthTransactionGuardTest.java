/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AnonymousAdminAuthTransactionGuardTest
 * Description: Anonymous admin auth entry points carry no @Transactional (annotation only).
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.ezkey.admin.controller.AdminAuthController;
import org.ezkey.audit.service.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Annotation-only guard for #1603 N3. When a {@code REQUIRES_NEW} bean is reachable through the
 * constructor dependencies of an anonymous admin auth entry point, neither that class nor the entry
 * point may carry {@code @Transactional}: that annotation would hold one pooled connection while
 * the nested transaction asks for a second.
 *
 * <p>It reads annotations only. A {@code REQUIRES_NEW} call nested inside {@code inTransaction} or
 * a {@code TransactionTemplate} carries no annotation, so this guard stays green for it. That
 * nesting is caught at runtime by {@link AdminLoginBurstPostgresTest}, which drives three times the
 * pool through a barrier on login and on {@code passwordless-wait} and records every request for a
 * second connection.
 *
 * @since 2026
 */
class AnonymousAdminAuthTransactionGuardTest {

  /** Anonymous paths of {@link AdminAuthController} that log in, wait or cancel. */
  private static final Set<String> ANONYMOUS_LOGIN_PATHS =
      Set.of(
          "/api/v1/admin/auth/login",
          "/api/v1/admin/auth/passwordless-wait",
          "/api/v1/admin/auth/passwordless-cancel");

  /** {@link AdminAuthService} methods those paths delegate to. */
  private static final Set<String> SERVICE_ENTRY_POINTS =
      Set.of("authenticate", "waitForPasswordlessAuth", "cancelPasswordlessAuth");

  @Test
  @DisplayName("the guard sees the REQUIRES_NEW beans the login path reaches")
  void requiresNewBeansAreDetected() {
    assertThat(opensRequiresNew(AdminAuthAttemptTxHelper.class)).isTrue();
    assertThat(opensRequiresNew(AuditLogService.class)).isTrue();
    assertThat(reachableRequiresNewBeans(AdminAuthController.class))
        .contains(AuditLogService.class, AdminAuthAttemptTxHelper.class);
    assertThat(reachableRequiresNewBeans(AdminAuthService.class))
        .contains(AdminAuthAttemptTxHelper.class);
  }

  @Test
  @DisplayName("anonymous login, wait and cancel endpoints open no transaction")
  void anonymousControllerEntryPointsAreNotTransactional() {
    List<Method> entryPoints =
        Arrays.stream(AdminAuthController.class.getDeclaredMethods())
            .filter(m -> ANONYMOUS_LOGIN_PATHS.contains(pathOf(m)))
            .toList();

    assertThat(entryPoints).hasSize(ANONYMOUS_LOGIN_PATHS.size());
    assertNoTransactionAroundRequiresNew(AdminAuthController.class, entryPoints);
  }

  @Test
  @DisplayName("the service methods behind those endpoints open no transaction")
  void anonymousServiceEntryPointsAreNotTransactional() {
    List<Method> entryPoints =
        Arrays.stream(AdminAuthService.class.getDeclaredMethods())
            .filter(m -> SERVICE_ENTRY_POINTS.contains(m.getName()))
            .filter(m -> Modifier.isPublic(m.getModifiers()))
            .toList();

    assertThat(entryPoints).extracting(Method::getName).containsAll(SERVICE_ENTRY_POINTS);
    assertNoTransactionAroundRequiresNew(AdminAuthService.class, entryPoints);
  }

  private static void assertNoTransactionAroundRequiresNew(Class<?> owner, List<Method> methods) {
    Set<Class<?>> reachable = reachableRequiresNewBeans(owner);
    if (reachable.isEmpty()) {
      return;
    }
    assertThat(isTransactional(owner))
        .as("%s reaches REQUIRES_NEW beans %s: no class-level @Transactional", owner, reachable)
        .isFalse();
    for (Method method : methods) {
      assertThat(isTransactional(method))
          .as(
              "%s.%s is an anonymous entry point and reaches REQUIRES_NEW beans %s: @Transactional"
                  + " here would hold a connection while they ask for a second (#1603 N3;"
                  + " inTransaction nesting is AdminLoginBurstPostgresTest)",
              owner.getSimpleName(), method.getName(), reachable)
          .isFalse();
    }
  }

  private static String pathOf(Method method) {
    RequestMapping mapping =
        AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
    RequestMapping base =
        AnnotatedElementUtils.findMergedAnnotation(
            method.getDeclaringClass(), RequestMapping.class);
    if (mapping == null || mapping.path().length == 0 || base == null) {
      return "";
    }
    return base.path()[0] + mapping.path()[0];
  }

  private static boolean isTransactional(AnnotatedElement element) {
    return AnnotatedElementUtils.hasAnnotation(element, Transactional.class)
        || AnnotatedElementUtils.hasAnnotation(element, jakarta.transaction.Transactional.class);
  }

  /** Project beans reachable through constructor injection that open a REQUIRES_NEW transaction. */
  private static Set<Class<?>> reachableRequiresNewBeans(Class<?> root) {
    Set<Class<?>> visited = new LinkedHashSet<>();
    Set<Class<?>> found = new LinkedHashSet<>();
    Deque<Class<?>> queue = new ArrayDeque<>(dependencies(root));
    while (!queue.isEmpty()) {
      Class<?> type = queue.poll();
      if (!type.getName().startsWith("org.ezkey.") || !visited.add(type)) {
        continue;
      }
      if (opensRequiresNew(type)) {
        found.add(type);
      }
      queue.addAll(dependencies(type));
    }
    return found;
  }

  private static List<Class<?>> dependencies(Class<?> type) {
    return Arrays.stream(type.getDeclaredConstructors())
        .max(Comparator.comparingInt(Constructor::getParameterCount))
        .map(c -> List.of(c.getParameterTypes()))
        .orElse(List.of());
  }

  /**
   * Whether the bean opens a REQUIRES_NEW transaction: declaratively, or programmatically for
   * {@link AuditLogService#log}, which runs every audit write in its own transaction.
   */
  private static boolean opensRequiresNew(Class<?> type) {
    if (type == AuditLogService.class) {
      return true;
    }
    return Arrays.stream(type.getDeclaredMethods())
        .map(m -> AnnotatedElementUtils.findMergedAnnotation(m, Transactional.class))
        .anyMatch(t -> t != null && t.propagation() == Propagation.REQUIRES_NEW);
  }
}
