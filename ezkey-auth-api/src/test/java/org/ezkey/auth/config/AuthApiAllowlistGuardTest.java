/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuthApiAllowlistGuardTest
 * Description: The auth-api permit-all list matches the controllers and the OpenAPI spec.
 */

package org.ezkey.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;
import org.ezkey.audit.integrity.AuditChainHeartbeatGuardService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.auth.controller.AuthAttemptController;
import org.ezkey.auth.controller.EnrollmentController;
import org.ezkey.auth.controller.PublicInstanceInfoController;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.mapper.AuthAttemptAuthApiMapper;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.enrollment.mapper.EnrollmentAuthMapper;
import org.ezkey.enrollment.service.EnrollmentInstanceInfoService;
import org.ezkey.enrollment.service.EnrollmentService;
import org.ezkey.exception.GlobalExceptionHandler;
import org.ezkey.instance.service.PublicInstanceInfoService;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.pattern.PathPattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Locks the Auth API permit-all list to the routes the mobile app calls (#1620).
 *
 * <p>A mapped route that is not allowlisted would answer 403 and the device would fail closed with
 * no code change to the controller. An allowlisted route that the controller or the OpenAPI spec no
 * longer has is a stale hole. Anything outside the list, including {@code /error}, answers 403.
 *
 * @since 2026
 */
@WebMvcTest(
    controllers = {
      AuthAttemptController.class,
      EnrollmentController.class,
      PublicInstanceInfoController.class
    })
@Import({SecurityConfig.class, TrustedProxyConfig.class, GlobalExceptionHandler.class})
@DisplayName("Auth API allowlist guard")
class AuthApiAllowlistGuardTest {

  /** Status of a route that is not permit-all ({@code anyRequest().authenticated()}). */
  private static final int OUTSIDE_ALLOWLIST = 403;

  /** Actuator and the generated docs. Not mobile routes, and not in the OpenAPI spec. */
  private static final Set<String> INFRASTRUCTURE =
      Set.of("/actuator/**", "/swagger-ui/**", "/api-docs/**");

  private static final Set<Class<?>> MOBILE_CONTROLLERS =
      Set.of(
          AuthAttemptController.class,
          EnrollmentController.class,
          PublicInstanceInfoController.class);

  private static final Set<String> HTTP_METHODS =
      Set.of("get", "post", "put", "patch", "delete", "head", "options");

  @Autowired private MockMvc mockMvc;

  @Autowired private RequestMappingHandlerMapping handlerMapping;

  @MockitoBean private AuthAttemptService authAttemptService;

  @MockitoBean private AuthAttemptAuthApiMapper authAttemptMapper;

  @MockitoBean private AuditLogService auditLogService;

  @MockitoBean private AuditChainHeartbeatGuardService auditChainHeartbeatGuardService;

  @MockitoBean private AuthAttemptRepository authAttemptRepository;

  @MockitoBean private EnrollmentRepository enrollmentRepository;

  @MockitoBean private IntegrationRepository integrationRepository;

  @MockitoBean private EzkeyAdminRepository adminRepository;

  @MockitoBean private EnrollmentService enrollmentService;

  @MockitoBean private EnrollmentInstanceInfoService enrollmentInstanceInfoService;

  @MockitoBean private EnrollmentAuthMapper enrollmentMapper;

  @MockitoBean private PublicInstanceInfoService publicInstanceInfoService;

  @Test
  @DisplayName("permit-all matches the mobile controllers and the OpenAPI spec, both ways")
  void allowlistMatchesControllersAndOpenApi() throws Exception {
    Set<String> controllerRoutes = controllerRoutes();
    Set<String> specRoutes = openApiRoutes();
    Set<String> patterns = new LinkedHashSet<>(SecurityConfig.permitAllPatterns());
    Set<String> wildcards = new TreeSet<>();
    Set<String> concrete = new TreeSet<>();
    for (String pattern : patterns) {
      if (pattern.indexOf('*') >= 0) {
        wildcards.add(pattern);
      } else {
        concrete.add(pattern);
      }
    }

    assertThat(wildcards)
        .as("infrastructure allowlist entries, not mobile routes")
        .containsExactlyInAnyOrderElementsOf(INFRASTRUCTURE);
    assertThat(controllerRoutes)
        .as("controller routes and the OpenAPI spec describe the same calls")
        .isEqualTo(specRoutes);
    assertThat(pathsOf(controllerRoutes))
        .as("a mapped route the mobile app uses is not allowlisted")
        .isEqualTo(concrete);
    assertThat(pathsOf(specRoutes))
        .as("an allowlisted route no longer exists on the controller or in the spec")
        .isEqualTo(concrete);
  }

  @Test
  @DisplayName("mobile routes pass the filter; anything else, including /error, is 403")
  void routesOutsideTheAllowlistAreForbidden() throws Exception {
    for (String route : controllerRoutes()) {
      int status = perform(route).getResponse().getStatus();
      assertThat(status)
          .as(route + " is a mobile route and must not be denied by the allowlist")
          .isNotEqualTo(OUTSIDE_ALLOWLIST);
    }

    assertThat(SecurityConfig.permitAllPatterns()).doesNotContain("/error");
    for (String denied :
        new String[] {
          "GET /error",
          "POST /error",
          "GET /api/v1/auth-attempts/cancel",
          "POST /api/v1/enrollments",
          "GET /not-a-route"
        }) {
      assertThat(perform(denied).getResponse().getStatus())
          .as(denied + " is outside the allowlist")
          .isEqualTo(OUTSIDE_ALLOWLIST);
    }
  }

  private Set<String> controllerRoutes() {
    Set<String> routes = new TreeSet<>();
    handlerMapping
        .getHandlerMethods()
        .forEach((RequestMappingInfo info, HandlerMethod handler) -> {
          if (!MOBILE_CONTROLLERS.contains(handler.getBeanType())) {
            return;
          }
          if (info.getPathPatternsCondition() == null) {
            throw new IllegalStateException("No path patterns on " + info);
          }
          for (PathPattern pattern : info.getPathPatternsCondition().getPatterns()) {
            if (info.getMethodsCondition().getMethods().isEmpty()) {
              throw new IllegalStateException("Unrestricted methods on " + pattern);
            }
            info.getMethodsCondition()
                .getMethods()
                .forEach(method -> routes.add(method.name() + " " + pattern.getPatternString()));
          }
        });
    assertThat(routes).as("the three mobile controllers").isNotEmpty();
    return routes;
  }

  private static Set<String> openApiRoutes() throws Exception {
    JsonNode paths = new ObjectMapper().readTree(Files.readString(openApiSpec())).get("paths");
    Set<String> routes = new TreeSet<>();
    paths
        .propertyNames()
        .forEach(path -> {
          JsonNode item = paths.get(path);
          item.propertyNames()
              .forEach(field -> {
                if (HTTP_METHODS.contains(field)) {
                  routes.add(field.toUpperCase() + " " + path);
                }
              });
        });
    return routes;
  }

  private static Set<String> pathsOf(Set<String> routes) {
    Set<String> paths = new TreeSet<>();
    for (String route : routes) {
      paths.add(route.substring(route.indexOf(' ') + 1));
    }
    return paths;
  }

  private MvcResult perform(String route) throws Exception {
    int space = route.indexOf(' ');
    String method = route.substring(0, space);
    String path = route.substring(space + 1);
    if ("GET".equals(method)) {
      return mockMvc.perform(get(path)).andReturn();
    }
    return mockMvc
        .perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andReturn();
  }

  private static Path openApiSpec() {
    Path dir = Path.of("").toAbsolutePath();
    for (int i = 0; i < 6 && dir != null; i++) {
      Path candidate = dir.resolve("specs/auth-api/openapi-spec.json");
      if (Files.isRegularFile(candidate)) {
        return candidate;
      }
      dir = dir.getParent();
    }
    throw new IllegalStateException(
        "Auth API OpenAPI spec not found from " + Path.of("").toAbsolutePath());
  }
}
