/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: RateLimitIpv6ScopeTest
 * Description: Per-endpoint IPv6 key scope (pending/respond /64, verify/bind /128) and its counters
 *   (#1361).
 */

package org.ezkey.auth.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Filter-chain proof of the per-endpoint IPv6 policy documented in {@code SECURITY_POSTURE.md}:
 * pending and respond group a client by its /64, verify and bind keep the full address.
 *
 * @since 2026
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RateLimitFilter IPv6 key scope per endpoint (#1361)")
class RateLimitIpv6ScopeTest {

  private static final String VERIFY_PATH = "/api/v1/enrollments/verify";
  private static final String BIND_PATH = "/api/v1/enrollments/bind";
  private static final String PENDING_PATH = "/api/v1/auth-attempts/pending";
  private static final String RESPOND_PATH = "/api/v1/auth-attempts/respond";

  private static final String HOST_A = "2001:db8:5:6::1";
  private static final String HOST_B = "2001:db8:5:6::2";

  @Mock private FilterChain filterChain;

  private SimpleMeterRegistry meterRegistry;
  private RateLimitFilter filter;

  @BeforeEach
  void setUp() {
    RateLimitProperties properties = new RateLimitProperties();
    properties.setEnabled(true);
    properties.getVerify().setRequests(1);
    properties.getVerify().setWindowMinutes(5);
    properties.getBind().setRequests(1);
    properties.getBind().setWindowMinutes(5);
    properties.getBackstop().setEnabled(false);
    properties.getPending().setKeyStrategy("enrollment-id");
    properties.getPending().setFailIpRequests(1);
    properties.getPending().setFailIpWindowMinutes(1);
    properties.getRespond().setKeyStrategy("auth-attempt-id");
    properties.getRespond().setFailIpRequests(1);
    properties.getRespond().setFailIpWindowMinutes(1);
    meterRegistry = new SimpleMeterRegistry();
    RateLimitTelemetry telemetry = new RateLimitTelemetry(meterRegistry);
    filter =
        new RateLimitFilter(
            properties,
            new TrustedProxyProperties(),
            meterRegistry,
            new AuthRespondRateLimitService(properties, telemetry),
            new AuthPendingRateLimitService(properties, telemetry));
  }

  @Test
  @DisplayName("Verify keys on /128: a neighbour in the same /64 keeps its own budget")
  void verify_keysOnFullAddress() throws Exception {
    assertThat(post(VERIFY_PATH, HOST_A).getStatus()).isEqualTo(200);
    assertThat(post(VERIFY_PATH, HOST_A).getStatus()).isEqualTo(429);
    assertThat(post(VERIFY_PATH, HOST_B).getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName("Bind keys on /128: a neighbour in the same /64 keeps its own budget")
  void bind_keysOnFullAddress() throws Exception {
    assertThat(post(BIND_PATH, HOST_A).getStatus()).isEqualTo(200);
    assertThat(post(BIND_PATH, HOST_A).getStatus()).isEqualTo(429);
    assertThat(post(BIND_PATH, HOST_B).getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName("Pending groups by /64 and counts the charge as ipv6-64")
  void pending_groupsByPrefix64_andCounts() throws Exception {
    assertThat(post(PENDING_PATH, HOST_A).getStatus()).isEqualTo(200);
    assertThat(post(PENDING_PATH, HOST_B).getStatus()).isEqualTo(429);
    assertThat(post(PENDING_PATH, "203.0.113.7").getStatus()).isEqualTo(200);

    assertThat(charged("pending", "ipv6-64")).isEqualTo(2);
    assertThat(rejected("pending", "ipv6-64")).isEqualTo(1);
    assertThat(charged("pending", "ipv4")).isEqualTo(1);
  }

  @Test
  @DisplayName("Respond groups by /64 and counts the charge as ipv6-64")
  void respond_groupsByPrefix64_andCounts() throws Exception {
    assertThat(post(RESPOND_PATH, HOST_A).getStatus()).isEqualTo(200);
    assertThat(post(RESPOND_PATH, HOST_B).getStatus()).isEqualTo(429);

    assertThat(charged("respond", "ipv6-64")).isEqualTo(2);
    assertThat(rejected("respond", "ipv6-64")).isEqualTo(1);
  }

  private double charged(String endpoint, String key) {
    return meterRegistry
        .counter(RateLimitTelemetry.FAIL_IP_CHARGED_METRIC, "endpoint", endpoint, "key", key)
        .count();
  }

  private double rejected(String endpoint, String key) {
    return meterRegistry
        .counter(RateLimitTelemetry.FAIL_IP_REJECTED_METRIC, "endpoint", endpoint, "key", key)
        .count();
  }

  private MockHttpServletResponse post(String path, String ip) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
    request.setRemoteAddr(ip);
    request.setContentType("application/json");
    request.setContent("{}".getBytes());
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter(request, response, filterChain);
    return response;
  }
}
