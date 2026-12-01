/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Configuration: SecurityConfig
 * Description: Spring Security configuration for auth API (public access).
 */

package org.ezkey.auth.config;

import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.savedrequest.NullRequestCache;

/**
 * Spring Security configuration for auth API.
 *
 * <p>This configuration allows only the explicitly documented auth-api routes and denies any
 * unexpected route by default. The auth API is designed for mobile device access and does not use
 * Spring user authentication for its core flows.
 *
 * <p><b>Security Model:</b>
 *
 * <ul>
 *   <li>Explicit allow-list for documented auth-api routes
 *   <li>Deny-by-default fallback for non-documented routes
 *   <li>Security is handled at the application level with cryptographic signatures
 *   <li>Rate limiting is configured separately in application properties
 * </ul>
 *
 * <p><b>Note:</b> Spring Security is included via ezkey-core dependency (for BCrypt in API keys)
 * but is not used for auth API authentication. This configuration disables the default security
 * behavior.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

  /**
   * Routes a device or an operator client may call without Spring authentication.
   *
   * <p>The concrete paths are the mobile and public routes. The three wildcard patterns are
   * actuator and the generated API docs. {@code AuthApiAllowlistGuardTest} compares this list with
   * the controllers and the OpenAPI spec (#1620). Any other path, including {@code /error}, is
   * denied.
   */
  private static final List<String> PERMIT_ALL_PATTERNS =
      List.of(
          "/api/v1/auth-attempts/pending",
          "/api/v1/auth-attempts/respond",
          "/api/v1/enrollments/bind",
          "/api/v1/enrollments/verify",
          "/api/v1/enrollments/instance-info",
          "/api/v1/public/instance-info",
          "/actuator/**",
          "/swagger-ui/**",
          "/api-docs/**");

  /**
   * Returns the permit-all patterns the filter chain uses.
   *
   * @return the patterns, in match order
   */
  public static List<String> permitAllPatterns() {
    return PERMIT_ALL_PATTERNS;
  }

  /**
   * Security filter chain configuration with explicit route allow-list.
   *
   * <p>This configuration:
   *
   * <ul>
   *   <li>Disables CSRF protection (not needed for mobile API)
   *   <li>Permits only documented auth-api routes and docs/actuator routes
   *   <li>Requires authentication for any other route (deny-by-default in this service)
   *   <li>Disables HTTP Basic authentication
   *   <li>Disables form login
   * </ul>
   *
   * @param http the HttpSecurity configuration
   * @return SecurityFilterChain
   * @throws Exception if configuration fails
   */
  @Bean
  public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
    http.csrf(csrf -> csrf.disable())
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .requestCache(cache -> cache.requestCache(new NullRequestCache()))
        .authorizeHttpRequests(authz ->
            authz
                .requestMatchers(permitAllPatterns().toArray(String[]::new))
                .permitAll()
                .anyRequest()
                .authenticated())
        .httpBasic(httpBasic -> httpBasic.disable())
        .formLogin(formLogin -> formLogin.disable());

    return http.build();
  }
}
