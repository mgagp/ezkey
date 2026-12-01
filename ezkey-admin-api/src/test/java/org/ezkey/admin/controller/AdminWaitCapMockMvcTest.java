/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminWaitCapMockMvcTest
 * Description: The concurrent wait cap refuses decoy and real accounts alike, before any lookup,
 *   and frees its slots on every ending (#1603).
 */

package org.ezkey.admin.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.ezkey.admin.config.AdminBrowserSessionCookieProperties;
import org.ezkey.admin.config.AdminRateLimitProperties;
import org.ezkey.admin.config.AdminRecoveryProperties;
import org.ezkey.admin.config.AdminSecurityProperties;
import org.ezkey.admin.config.TrustedProxyProperties;
import org.ezkey.admin.dto.request.AdminLoginRequestDto;
import org.ezkey.admin.dto.response.AdminLoginResponseDto;
import org.ezkey.admin.exception.AdminAuthenticationExpiredException;
import org.ezkey.admin.exception.AdminAuthenticationTimeoutException;
import org.ezkey.admin.security.AdminCsrfTokenService;
import org.ezkey.admin.security.AdminLoginResponseFloor;
import org.ezkey.admin.security.AdminRateLimitFilter;
import org.ezkey.admin.security.AdminSessionCookieService;
import org.ezkey.admin.security.AdminWaitLimiter;
import org.ezkey.admin.service.AdminAuthService;
import org.ezkey.admin.service.AdminProvisioningService;
import org.ezkey.admin.service.AdminRecoveryService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.exception.AuthenticationExceptionHandler;
import org.ezkey.exception.GlobalExceptionHandler;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Drives {@code POST /login} and {@code POST /passwordless-wait} through the real controller,
 * limiter and exception handlers with a global cap of 3 and a per-IP cap of 2.
 *
 * <p>Waits are held open by the mocked service until the test releases them. A refused request
 * never reaches the service or the admin repository, which is what makes the refusal identical for
 * a decoy and a real account: nothing about the account is read before it.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Admin concurrent wait cap (#1603)")
class AdminWaitCapMockMvcTest {

  private static final int GLOBAL_CAP = 3;
  private static final int PER_IP_CAP = 2;
  private static final String REAL_USERNAME = "real.admin";
  private static final String DECOY_USERNAME = "nobody.here";
  private static final String BLOCKING_LOGIN = "{\"username\":\"%s\"}";
  private static final String WAIT_BODY =
      "{\"authAttemptId\":%d,\"challengeCode\":null,\"waiterSecret\":\"secret-%d\"}";

  @Mock private AdminAuthService authService;
  @Mock private AdminProvisioningService provisioningService;
  @Mock private AdminRecoveryService recoveryService;
  @Mock private AuditLogService auditLogService;
  @Mock private AdminRecoveryProperties recoveryProperties;
  @Mock private EzkeyAdminRepository adminRepository;
  @Mock private AdminBrowserSessionCookieProperties browserSessionCookieProperties;
  @Mock private AdminSessionCookieService sessionCookieService;
  @Mock private AdminCsrfTokenService csrfTokenService;

  private final List<Long> floorPauses = new CopyOnWriteArrayList<>();
  private final ExecutorService executor = Executors.newCachedThreadPool();
  private CountDownLatch release;
  private CountDownLatch entered;
  private AdminWaitLimiter limiter;
  private MockMvc mockMvc;

  @BeforeEach
  void setUp() {
    AdminSecurityProperties securityProperties = new AdminSecurityProperties();
    securityProperties.setMaxConcurrentWaits(GLOBAL_CAP);
    securityProperties.setMaxConcurrentWaitsPerIp(PER_IP_CAP);
    limiter = new AdminWaitLimiter(securityProperties, new SimpleMeterRegistry());

    AdminRateLimitProperties rateLimitProperties = new AdminRateLimitProperties();
    rateLimitProperties.setEnabled(false);
    AdminRateLimitFilter rateLimitFilter =
        new AdminRateLimitFilter(
            rateLimitProperties, new TrustedProxyProperties(), new SimpleMeterRegistry());

    AdminAuthController controller =
        new AdminAuthController(
            authService,
            provisioningService,
            recoveryService,
            auditLogService,
            rateLimitFilter,
            recoveryProperties,
            adminRepository,
            browserSessionCookieProperties,
            sessionCookieService,
            csrfTokenService,
            new org.ezkey.admin.service.QrCodePayloadService(
                new org.ezkey.config.QrCodeProperties()),
            new AdminLoginResponseFloor(
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
                floorPauses::add,
                new AdminSecurityProperties()),
            limiter);
    mockMvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new AuthenticationExceptionHandler(), new GlobalExceptionHandler())
            .build();

    EzkeyAdmin realAdmin = mock(EzkeyAdmin.class);
    when(adminRepository.findByUsername(REAL_USERNAME)).thenReturn(Optional.of(realAdmin));
    when(adminRepository.findByUsername(argThat(name -> !REAL_USERNAME.equals(name))))
        .thenReturn(Optional.empty());
    release = new CountDownLatch(1);
    entered = new CountDownLatch(0);
  }

  @AfterEach
  void tearDown() {
    release.countDown();
    executor.shutdownNow();
  }

  @Test
  @DisplayName("beyond the global cap, a decoy and a real login get the same 429 after the floor")
  void loginBeyondGlobalCapIsRefusedIdenticallyForDecoyAndRealAccount() throws Exception {
    holdLoginsOpen();
    List<Future<MockHttpServletResponse>> fillers = new ArrayList<>();
    for (int i = 0; i < GLOBAL_CAP; i++) {
      fillers.add(executor.submit(login("filler-" + i, "198.51.100." + i)));
    }
    assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(limiter.inFlight()).isEqualTo(GLOBAL_CAP);

    MockHttpServletResponse real = login(REAL_USERNAME, "203.0.113.10").call();
    MockHttpServletResponse decoy = login(DECOY_USERNAME, "203.0.113.11").call();

    assertThat(real.getStatus()).isEqualTo(429);
    assertSameRefusal(real, decoy);
    assertThat(real.getContentAsString())
        .contains("rate-limit-exceeded")
        .contains("/api/v1/admin/auth/login");
    assertThat(floorPauses)
        .as("both refusals waited out the login floor")
        .containsExactly(250L, 250L);
    verify(adminRepository, never()).findByUsername(REAL_USERNAME);
    verify(adminRepository, never()).findByUsername(DECOY_USERNAME);
    verify(authService, times(GLOBAL_CAP)).authenticate(any(), any());

    release.countDown();
    for (Future<MockHttpServletResponse> filler : fillers) {
      assertThat(filler.get(5, TimeUnit.SECONDS).getStatus()).isEqualTo(408);
    }
    assertThat(limiter.inFlight()).as("timeouts freed every slot").isZero();
  }

  @Test
  @DisplayName("beyond the cap, passwordless-wait refuses a real and an unknown attempt alike")
  void passwordlessWaitBeyondCapIsRefusedBeforeTheAttemptLookup() throws Exception {
    holdWaitsOpen();
    List<Future<MockHttpServletResponse>> fillers = new ArrayList<>();
    for (int i = 0; i < GLOBAL_CAP; i++) {
      fillers.add(executor.submit(passwordlessWait(100 + i, "198.51.100." + i)));
    }
    assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

    MockHttpServletResponse real = passwordlessWait(55, "203.0.113.10").call();
    MockHttpServletResponse decoy = passwordlessWait(999_999, "203.0.113.11").call();

    assertThat(real.getStatus()).isEqualTo(429);
    assertSameRefusal(real, decoy);
    verify(authService, never()).findAuditContextForAuthAttempt(55);
    verify(authService, never()).findAuditContextForAuthAttempt(999_999);

    release.countDown();
    for (Future<MockHttpServletResponse> filler : fillers) {
      assertThat(filler.get(5, TimeUnit.SECONDS).getStatus()).isEqualTo(408);
    }
    assertThat(limiter.inFlight()).isZero();
  }

  @Test
  @DisplayName("one IP is capped below the global cap while another IP still gets a slot")
  void perIpCapRefusesOneSourceWithoutBlockingOthers() throws Exception {
    holdLoginsOpen();
    List<Future<MockHttpServletResponse>> held = new ArrayList<>();
    held.add(executor.submit(login("a-0", "203.0.113.20")));
    held.add(executor.submit(login("a-1", "203.0.113.20")));
    held.add(executor.submit(login("b-0", "203.0.113.21")));
    assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

    // IP A is at its own cap; the global cap (3) is also reached now
    assertThat(limiter.inFlight("203.0.113.20")).isEqualTo(PER_IP_CAP);
    MockHttpServletResponse real = login(REAL_USERNAME, "203.0.113.20").call();
    MockHttpServletResponse decoy = login(DECOY_USERNAME, "203.0.113.20").call();
    assertThat(real.getStatus()).isEqualTo(429);
    assertSameRefusal(real, decoy);

    release.countDown();
    for (Future<MockHttpServletResponse> request : held) {
      assertThat(request.get(5, TimeUnit.SECONDS).getStatus()).isEqualTo(408);
    }
    assertThat(limiter.inFlight()).isZero();
    assertThat(limiter.inFlight("203.0.113.20")).isZero();
  }

  @Test
  @DisplayName("a two-call login takes no slot, so it still answers while the cap is full")
  void nonBlockingLoginIsNotCapped() throws Exception {
    holdLoginsOpen();
    for (int i = 0; i < GLOBAL_CAP; i++) {
      executor.submit(login("filler-" + i, "198.51.100." + i));
    }
    assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
    AdminLoginResponseDto pending =
        AdminLoginResponseDto.pendingPasswordless(
            7, null, REAL_USERNAME, "GLOBAL_ADMIN", "waiting", OffsetDateTime.now(), "secret");
    doReturn(pending)
        .when(authService)
        .authenticate(argThat(r -> r != null && Boolean.TRUE.equals(r.nonBlocking())), any());

    MockHttpServletResponse response =
        perform(
            "/api/v1/admin/auth/login",
            "{\"username\":\"" + REAL_USERNAME + "\",\"nonBlocking\":true}",
            "203.0.113.30");

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(limiter.inFlight()).isEqualTo(GLOBAL_CAP);
  }

  @Test
  @DisplayName("a timeout, a cancel and an unexpected exception each free their slot")
  void slotIsReleasedOnTimeoutCancelAndException() throws Exception {
    when(authService.authenticate(any(), any()))
        .thenThrow(new AdminAuthenticationTimeoutException("timeout"));
    assertThat(login(REAL_USERNAME, "203.0.113.40").call().getStatus()).isEqualTo(408);
    assertThat(limiter.inFlight()).as("after timeout").isZero();

    CountDownLatch cancelled = new CountDownLatch(1);
    CountDownLatch waiting = new CountDownLatch(1);
    when(authService.waitForPasswordlessAuth(eq(55), any(), anyString()))
        .thenAnswer(_ -> {
          waiting.countDown();
          cancelled.await(5, TimeUnit.SECONDS);
          throw new AdminAuthenticationExpiredException("cancelled");
        });
    doAnswer(
            _ -> {
              cancelled.countDown();
              return null;
            })
        .when(authService)
        .cancelPasswordlessAuth(eq(55), anyString());
    Future<MockHttpServletResponse> wait = executor.submit(passwordlessWait(55, "203.0.113.40"));
    assertThat(waiting.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(limiter.inFlight()).isEqualTo(1);
    MockHttpServletResponse cancel =
        perform(
            "/api/v1/admin/auth/passwordless-cancel",
            "{\"authAttemptId\":55,\"waiterSecret\":\"secret-55\"}",
            "203.0.113.40");
    assertThat(cancel.getStatus()).isEqualTo(204);
    assertThat(wait.get(5, TimeUnit.SECONDS).getStatus()).isEqualTo(400);
    assertThat(limiter.inFlight()).as("after cancel").isZero();

    doThrow(new IllegalStateException("boom"))
        .when(authService)
        .waitForPasswordlessAuth(eq(56), any(), anyString());
    assertThat(passwordlessWait(56, "203.0.113.40").call().getStatus()).isEqualTo(500);
    assertThat(limiter.inFlight()).as("after exception").isZero();
    assertThat(limiter.inFlight("203.0.113.40")).isZero();
  }

  private void holdLoginsOpen() {
    entered = new CountDownLatch(GLOBAL_CAP);
    when(authService.authenticate(any(AdminLoginRequestDto.class), any()))
        .thenAnswer(_ -> {
          entered.countDown();
          release.await(10, TimeUnit.SECONDS);
          throw new AdminAuthenticationTimeoutException("timeout");
        });
  }

  private void holdWaitsOpen() {
    entered = new CountDownLatch(GLOBAL_CAP);
    when(authService.findAuditContextForAuthAttempt(anyInt())).thenReturn(Optional.empty());
    when(authService.waitForPasswordlessAuth(anyInt(), any(), anyString()))
        .thenAnswer(_ -> {
          entered.countDown();
          release.await(10, TimeUnit.SECONDS);
          throw new AdminAuthenticationTimeoutException("timeout");
        });
  }

  private Callable<MockHttpServletResponse> login(String username, String clientIp) {
    return () -> perform("/api/v1/admin/auth/login", BLOCKING_LOGIN.formatted(username), clientIp);
  }

  private Callable<MockHttpServletResponse> passwordlessWait(int authAttemptId, String clientIp) {
    return () ->
        perform(
            "/api/v1/admin/auth/passwordless-wait",
            WAIT_BODY.formatted(authAttemptId, authAttemptId),
            clientIp);
  }

  private MockHttpServletResponse perform(String path, String body, String clientIp)
      throws Exception {
    return mockMvc
        .perform(
            post(path)
                .contentType(APPLICATION_JSON)
                .content(body)
                .with(request -> {
                  request.setRemoteAddr(clientIp);
                  return request;
                }))
        .andReturn()
        .getResponse();
  }

  private static void assertSameRefusal(MockHttpServletResponse real, MockHttpServletResponse decoy)
      throws Exception {
    assertThat(decoy.getStatus()).isEqualTo(real.getStatus());
    assertThat(decoy.getContentType()).isEqualTo(real.getContentType());
    assertThat(decoy.getHeader("Retry-After"))
        .isEqualTo(real.getHeader("Retry-After"))
        .isEqualTo(String.valueOf(AdminWaitLimiter.RETRY_AFTER_SECONDS));
    assertThat(decoy.getContentAsString()).isEqualTo(real.getContentAsString());
  }
}
