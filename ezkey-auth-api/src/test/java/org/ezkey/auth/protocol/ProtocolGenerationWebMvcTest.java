/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: ProtocolGenerationWebMvcTest
 * Description: An unsupported protocol generation is refused before any device operation runs.
 */

package org.ezkey.auth.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.stream.Stream;
import org.ezkey.audit.integrity.AuditChainHeartbeatGuardService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.auth.config.AuditChainHeartbeatAuthWebConfiguration;
import org.ezkey.auth.config.SecurityConfig;
import org.ezkey.auth.config.TrustedProxyConfig;
import org.ezkey.auth.controller.AuthAttemptController;
import org.ezkey.auth.controller.EnrollmentController;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.mapper.AuthAttemptAuthApiMapper;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.enrollment.mapper.EnrollmentAuthMapper;
import org.ezkey.enrollment.service.EnrollmentInstanceInfoService;
import org.ezkey.enrollment.service.EnrollmentService;
import org.ezkey.exception.GlobalExceptionHandler;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Proves the generation check on the five device operations (#2036): absent and {@code 1} reach the
 * controller, anything else is a 400 problem with no service, repository or audit call.
 *
 * @since 2026
 */
@WebMvcTest(controllers = {AuthAttemptController.class, EnrollmentController.class})
@Import({
  SecurityConfig.class,
  TrustedProxyConfig.class,
  GlobalExceptionHandler.class,
  AuditChainHeartbeatAuthWebConfiguration.class,
  ProtocolGenerationWebConfiguration.class,
  ProtocolGenerationWebMvcTest.Metrics.class
})
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Protocol generation check on the device operations (#2036)")
class ProtocolGenerationWebMvcTest {

  private static final String PENDING = "/api/v1/auth-attempts/pending";
  private static final String VALID_PENDING_BODY = "{\"authAttemptChallengeResponse\":42}";
  private static final String TYPE =
      "https://ezkey.io/problems/auth/unsupported-protocol-generation";

  @Autowired private MockMvc mockMvc;
  @Autowired private MeterRegistry meterRegistry;

  @MockitoBean private AuthAttemptService authAttemptService;
  @MockitoBean private AuthAttemptAuthApiMapper authAttemptMapper;
  @MockitoBean private EnrollmentService enrollmentService;
  @MockitoBean private EnrollmentInstanceInfoService enrollmentInstanceInfoService;
  @MockitoBean private EnrollmentAuthMapper enrollmentMapper;
  @MockitoBean private AuditLogService auditLogService;
  @MockitoBean private AuditChainHeartbeatGuardService auditChainHeartbeatGuardService;
  @MockitoBean private AuthAttemptRepository authAttemptRepository;
  @MockitoBean private EnrollmentRepository enrollmentRepository;
  @MockitoBean private IntegrationRepository integrationRepository;
  @MockitoBean private EzkeyAdminRepository adminRepository;

  @BeforeEach
  void clearMetrics() {
    meterRegistry.clear();
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = "1")
  @DisplayName("an absent header and generation 1 reach the controller")
  void supportedGenerationReachesTheController(String generation) throws Exception {
    MockHttpServletRequestBuilder request =
        post(PENDING).contentType(MediaType.APPLICATION_JSON).content(VALID_PENDING_BODY);
    if (generation != null) {
      request.header(ProtocolGenerations.HEADER, generation);
    }

    mockMvc.perform(request);

    verify(authAttemptMapper).toAuthAttemptPendingRequest(any());
    assertEquals(1, count(generation == null ? "absent" : generation));
  }

  static Stream<Arguments> refusedValuesOnEveryOperation() {
    return Stream.of(
            EnrollmentController.FULL_PATH_BIND,
            EnrollmentController.FULL_PATH_VERIFY,
            EnrollmentController.FULL_PATH_INSTANCE_INFO,
            AuthAttemptController.FULL_PATH_PENDING,
            AuthAttemptController.FULL_PATH_RESPOND)
        .flatMap(path ->
            Stream.of("2", "0", "-1", "", "01", "+1", "1.0", "1, 1", "one", "99999999999999999999")
                .map(value -> Arguments.of(path, value)));
  }

  @ParameterizedTest(name = "{0} refuses \"{1}\"")
  @MethodSource("refusedValuesOnEveryOperation")
  @DisplayName("any other value is refused before the body is read")
  void unsupportedGenerationIsRefused(String path, String value) throws Exception {
    // The body is not JSON: a generation problem here proves the check comes before parsing.
    mockMvc
        .perform(
            post(path)
                .header(ProtocolGenerations.HEADER, value)
                .contentType(MediaType.APPLICATION_JSON)
                .content("not json"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value(TYPE))
        .andExpect(jsonPath("$.path").value(path))
        .andExpect(jsonPath("$.supportedGenerations.length()").value(1))
        .andExpect(jsonPath("$.supportedGenerations[0]").value(1));

    verifyNothingHappened();
    assertEquals(1, count("unsupported"));
  }

  @Test
  @DisplayName("a repeated header is refused")
  void repeatedHeaderIsRefused() throws Exception {
    mockMvc
        .perform(
            post(PENDING)
                .header(ProtocolGenerations.HEADER, "1", "1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_PENDING_BODY))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value(TYPE));

    verifyNothingHappened();
  }

  @Test
  @DisplayName("the refusal wins over the audit-chain heartbeat 503")
  void refusalComesBeforeTheHeartbeatGate() throws Exception {
    when(auditChainHeartbeatGuardService.shouldFailClosedPeripheralWrites()).thenReturn(true);

    mockMvc
        .perform(
            post(PENDING)
                .header(ProtocolGenerations.HEADER, "2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_PENDING_BODY))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value(TYPE));
  }

  @Test
  @DisplayName("the raw header value reaches neither the log, the metric nor the response")
  void rawValueIsNeverEchoed(CapturedOutput output) throws Exception {
    String raw = "raw-generation-marker";

    String body =
        mockMvc
            .perform(
                post(PENDING)
                    .header(ProtocolGenerations.HEADER, raw)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(VALID_PENDING_BODY))
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertTrue(output.getAll().contains("Unsupported protocol generation refused"));
    assertFalse(output.getAll().contains(raw));
    assertFalse(body.contains(raw));
    assertTrue(
        meterRegistry.getMeters().stream()
            .flatMap(meter -> meter.getId().getTags().stream())
            .noneMatch(tag -> tag.getValue().contains(raw)));
  }

  private void verifyNothingHappened() {
    verifyNoInteractions(
        authAttemptService,
        authAttemptMapper,
        enrollmentService,
        enrollmentInstanceInfoService,
        enrollmentMapper,
        auditLogService,
        authAttemptRepository,
        enrollmentRepository,
        integrationRepository,
        adminRepository);
  }

  private double count(String generation) {
    Counter counter =
        meterRegistry
            .find(ProtocolGenerationInterceptor.METRIC)
            .tag("generation", generation)
            .counter();
    return counter == null ? 0 : counter.count();
  }

  /** In-memory registry: the web slice does not configure metrics. */
  @TestConfiguration
  static class Metrics {

    @Bean
    MeterRegistry testMeterRegistry() {
      return new SimpleMeterRegistry();
    }
  }
}
