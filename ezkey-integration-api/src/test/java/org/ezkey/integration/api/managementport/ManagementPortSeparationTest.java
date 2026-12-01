/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: ManagementPortSeparationTest
 * Description: Dual-port Actuator + JavaMelody separation for Integration API (minimal security).
 */

package org.ezkey.integration.api.managementport;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.DispatcherType;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.ezkey.integration.api.config.JavaMelodyStartupGuardConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.test.context.TestPropertySource;

/**
 * Minimal Integration-shaped security chain mirroring production {@code /actuator/**} permitAll.
 *
 * <p><b>Documented result:</b> management-port {@code /actuator/monitoring} returns 200 without
 * credentials. Business {@code /actuator/health} is exact <b>404</b>. Business {@code /monitoring}
 * is <b>401</b> (production LIVE — Security, not JavaMelody 403).
 *
 * <p>Test-only: {@code DispatcherType.ERROR} permitAll so Boot's {@code /error} after a missing
 * handler is not turned into 401 (production exception handling returns 404 directly).
 */
@SpringBootTest(
    classes = ManagementPortSeparationTest.TestApp.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(
    properties = {
      "server.port=0",
      "management.server.port=0",
      "management.endpoints.web.base-path=/actuator",
      "management.endpoints.web.exposure.include=health,monitoring",
      "management.endpoint.health.show-details=never",
      "management.endpoint.monitoring.access=unrestricted",
      "javamelody.enabled=true",
      "javamelody.management-endpoint-monitoring-enabled=true",
      "spring.main.banner-mode=off",
      "spring.autoconfigure.exclude="
          + "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,"
          + "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration,"
          + "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration"
    })
class ManagementPortSeparationTest {

  /**
   * JavaMelody writes {@code javamelody.disabled} onto the JVM when an earlier Spring test loads
   * {@code javamelody.enabled=false}. That flag outlives the context and skips filter init here, so
   * {@code /actuator/monitoring} returns 500. Isolate it for this class.
   */
  private static final String JAVAMELODY_DISABLED = "javamelody.disabled";

  private static String previousJavaMelodyDisabled;

  @BeforeAll
  static void clearStickyJavaMelodyDisabledFlag() {
    previousJavaMelodyDisabled = System.getProperty(JAVAMELODY_DISABLED);
    System.clearProperty(JAVAMELODY_DISABLED);
  }

  @AfterAll
  static void restoreJavaMelodyDisabledFlag() {
    if (previousJavaMelodyDisabled == null) {
      System.clearProperty(JAVAMELODY_DISABLED);
    } else {
      System.setProperty(JAVAMELODY_DISABLED, previousJavaMelodyDisabled);
    }
  }

  @LocalServerPort private int businessPort;

  @LocalManagementPort private int managementPort;

  private final HttpClient http = HttpClient.newHttpClient();

  @Test
  void healthAndMonitoringRespectManagementPortSeparationAndActuatorPermitAll() throws Exception {
    assertThat(managementPort).isNotEqualTo(businessPort);

    assertThat(status("http://127.0.0.1:" + managementPort + "/actuator/health")).isEqualTo(200);
    assertThat(status("http://127.0.0.1:" + businessPort + "/actuator/health")).isEqualTo(404);

    assertThat(status("http://127.0.0.1:" + businessPort + "/monitoring")).isEqualTo(401);

    assertThat(status("http://127.0.0.1:" + managementPort + "/actuator/monitoring"))
        .isEqualTo(200);
  }

  private int status(String url) throws Exception {
    HttpRequest request = HttpRequest.newBuilder(URI.create(url)).GET().build();
    HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
    return response.statusCode();
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration(exclude = UserDetailsServiceAutoConfiguration.class)
  @Import({ActuatorPermitAllSecurityConfig.class, JavaMelodyStartupGuardConfig.class})
  static class TestApp {}

  /**
   * String matchers (Security 7 → PathPatternRequestMatcher) plus test-only ERROR permitAll for
   * native 404 on missing business-port Actuator handlers.
   */
  @Configuration
  @EnableWebSecurity
  static class ActuatorPermitAllSecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
      // CSRF left enabled: this test only issues GET (no state-changing calls).
      http.sessionManagement(
              session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
          .requestCache(cache -> cache.requestCache(new NullRequestCache()))
          .authorizeHttpRequests(authz ->
              authz
                  .dispatcherTypeMatchers(DispatcherType.ERROR)
                  .permitAll()
                  .requestMatchers("/actuator/**")
                  .permitAll()
                  .anyRequest()
                  .authenticated())
          .exceptionHandling(exceptions ->
              exceptions.authenticationEntryPoint(
                  new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
          .httpBasic(httpBasic -> httpBasic.disable())
          .formLogin(formLogin -> formLogin.disable());
      return http.build();
    }
  }
}
