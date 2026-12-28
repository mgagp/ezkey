/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EzkeyAppControllerLoggingTest
 * Description: Output-capture — demo-device auth logs must not leak tokens/signatures/challenges (#753).
 */

package org.ezkey.demo.device.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.ezkey.demo.device.config.DemoDeviceProperties;
import org.ezkey.demo.device.service.AuthApiService;
import org.ezkey.demo.device.service.AuthApiUrlValidator;
import org.ezkey.demo.device.service.DeviceCryptoService;
import org.ezkey.demo.device.service.EnrollmentStoreService;
import org.ezkey.demo.device.service.EnrollmentStoreService.Record;
import org.ezkey.demo.device.service.PendingAuthPull;
import org.ezkey.demodevice.generated.dto.AuthAttemptPendingResponseDto;
import org.ezkey.demodevice.generated.dto.AuthAttemptRespondResponseDto;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.ui.ConcurrentModel;
import org.springframework.ui.Model;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

/**
 * Output-capture for {@link EzkeyAppController}: INFO logs may include enrollmentId and
 * authAttemptId only — never proof tokens, signatures, or challenge values (issue #753).
 *
 * @since 2026
 */
@ExtendWith(MockitoExtension.class)
class EzkeyAppControllerLoggingTest {

  private static final int ENROLLMENT_ID = 42;
  private static final int AUTH_ATTEMPT_ID = 77;
  private static final String PROOF_TOKEN = "proof-token-SECRET-VALUE-do-not-log";
  private static final String INTEGRATION_SIG = "integration-sig-SECRET-VALUE-do-not-log";
  private static final String DEVICE_SIG = "device-sig-SECRET-VALUE-do-not-log";
  private static final String ENROLLMENT_PROOF = "enrollment-proof-SECRET-VALUE-do-not-log";
  private static final String DEVICE_PROOF = "device-proof-SECRET-VALUE-do-not-log";
  private static final String CHALLENGE = "654321";
  private static final String AUTH_API = "http://localhost:8080";

  @Mock private AuthApiService authApiService;
  @Mock private DeviceCryptoService cryptoService;
  @Mock private EnrollmentStoreService storeService;

  private EzkeyAppController controller;
  private ListAppender<ILoggingEvent> logAppender;
  private Logger controllerLogger;
  private Level previousLevel;

  @BeforeEach
  void setUp() {
    DemoDeviceProperties props = new DemoDeviceProperties();
    controller =
        new EzkeyAppController(authApiService, cryptoService, storeService, AUTH_API, props);
    controllerLogger = (Logger) LoggerFactory.getLogger(EzkeyAppController.class);
    previousLevel = controllerLogger.getLevel();
    controllerLogger.setLevel(Level.INFO);
    logAppender = new ListAppender<>();
    logAppender.start();
    controllerLogger.addAppender(logAppender);
  }

  @AfterEach
  void tearDown() {
    controllerLogger.detachAppender(logAppender);
    controllerLogger.setLevel(previousLevel);
  }

  @Test
  @DisplayName("pending auth check logs ids only — never DTO secrets")
  void enrollmentAuthDoesNotLogTokensOrSignatures() {
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.of(sampleRecord()));
    when(cryptoService.generateProofToken()).thenReturn(DEVICE_PROOF);
    when(cryptoService.signStringToBase64(anyString(), anyString())).thenReturn(DEVICE_SIG);

    AuthAttemptPendingResponseDto pending = new AuthAttemptPendingResponseDto();
    pending.authAttemptId(AUTH_ATTEMPT_ID);
    pending.authAttemptProofToken(PROOF_TOKEN);
    pending.authAttemptProofTokenSignedByIntegration(INTEGRATION_SIG);

    when(authApiService.pending(any(), anyString()))
        .thenReturn(Mono.just(new PendingAuthPull(pending, null)));
    when(cryptoService.validateSignature(anyString(), eq(INTEGRATION_SIG), anyString()))
        .thenReturn(true);

    Model model = new ConcurrentModel();
    controller.pullPendingAuth(ENROLLMENT_ID, CHALLENGE, model, new MockHttpSession());

    String joined = joinedMessages();
    assertThat(joined).contains(String.valueOf(ENROLLMENT_ID));
    assertThat(joined).contains(String.valueOf(AUTH_ATTEMPT_ID));
    assertThat(joined).doesNotContain(CHALLENGE);
    assertNoSecrets(joined);
  }

  @Test
  @DisplayName("the pull signs deviceProofToken|code and sends the code")
  void pullSignsTheTokenAndTheCode() {
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.of(sampleRecord()));
    when(cryptoService.generateProofToken()).thenReturn(DEVICE_PROOF);
    when(cryptoService.signStringToBase64(anyString(), anyString())).thenReturn(DEVICE_SIG);
    when(authApiService.pending(any(), anyString())).thenReturn(Mono.empty());

    Model model = new ConcurrentModel();
    controller.pullPendingAuth(ENROLLMENT_ID, CHALLENGE, model, new MockHttpSession());

    verify(cryptoService).signStringToBase64(eq(DEVICE_PROOF + "|" + CHALLENGE), anyString());
    assertThat(model.getAttribute("message")).isEqualTo(EzkeyAppController.MSG_NO_MATCH);
  }

  private static final String SELECTOR = "q3JtU1b7x0V2m9aKd8s4Zw";
  private static final String QR_TEXT =
      "EZKA2|UMctjS0RexuYBgINKh2JvQ|654321|" + SELECTOR + "|http://localhost:8080/enroll";

  @Test
  @DisplayName(
      "a pasted QR signs deviceProofToken|code|selector, sends the selector, keeps the flag")
  void scannedPull_signsAndVerifiesTheScannedStrings() {
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.of(sampleRecord()));
    when(cryptoService.generateProofToken()).thenReturn(DEVICE_PROOF);
    when(cryptoService.signStringToBase64(anyString(), anyString())).thenReturn(DEVICE_SIG);
    AuthAttemptPendingResponseDto pending = new AuthAttemptPendingResponseDto();
    pending.authAttemptId(AUTH_ATTEMPT_ID);
    pending.authAttemptProofToken(PROOF_TOKEN);
    pending.authAttemptProofTokenSignedByIntegration(INTEGRATION_SIG);
    pending.authAttemptAutoAcceptEligible(true);
    org.mockito.ArgumentCaptor<org.ezkey.demodevice.generated.dto.AuthAttemptPendingRequestDto>
        sent =
            org.mockito.ArgumentCaptor.forClass(
                org.ezkey.demodevice.generated.dto.AuthAttemptPendingRequestDto.class);
    when(authApiService.pending(sent.capture(), anyString()))
        .thenReturn(Mono.just(new PendingAuthPull(pending, null)));
    String expectedVerified = PROOF_TOKEN + "|" + AUTH_ATTEMPT_ID + "|" + CHALLENGE + "|true";
    when(cryptoService.validateSignature(eq(expectedVerified), eq(INTEGRATION_SIG), anyString()))
        .thenReturn(true);

    Model model = new ConcurrentModel();
    controller.pullPendingAuth(ENROLLMENT_ID, null, QR_TEXT, model, new MockHttpSession());

    verify(cryptoService)
        .signStringToBase64(eq(DEVICE_PROOF + "|" + CHALLENGE + "|" + SELECTOR), anyString());
    assertThat(sent.getValue().getAuthAttemptSelector()).isEqualTo(SELECTOR);
    assertThat(model.getAttribute("scanned")).isEqualTo(true);
    assertThat(model.getAttribute("autoAcceptEligible")).isEqualTo(true);
    String joined = joinedMessages();
    assertThat(joined).doesNotContain(SELECTOR).doesNotContain(QR_TEXT);
    assertNoSecrets(joined);
  }

  private AuthAttemptPendingResponseDto scannedPending(boolean eligible) {
    when(cryptoService.generateProofToken()).thenReturn(DEVICE_PROOF);
    when(cryptoService.signStringToBase64(anyString(), anyString())).thenReturn(DEVICE_SIG);
    AuthAttemptPendingResponseDto pending = new AuthAttemptPendingResponseDto();
    pending.authAttemptId(AUTH_ATTEMPT_ID);
    pending.authAttemptProofToken(PROOF_TOKEN);
    pending.authAttemptProofTokenSignedByIntegration(INTEGRATION_SIG);
    pending.authAttemptAutoAcceptEligible(eligible);
    when(authApiService.pending(any(), anyString()))
        .thenReturn(Mono.just(new PendingAuthPull(pending, null)));
    when(cryptoService.validateSignature(anyString(), anyString(), anyString())).thenReturn(true);
    return pending;
  }

  @Test
  @DisplayName("scanned, eligible and opted in: the automatic approval is sent at once, no card")
  void scannedEligibleOptedIn_signsTheAutomaticFormAtOnce() {
    when(storeService.load(ENROLLMENT_ID))
        .thenReturn(Optional.of(sampleRecord().withAutoSignIn(true)));
    scannedPending(true);
    AuthAttemptRespondResponseDto respond = new AuthAttemptRespondResponseDto();
    respond.authAttemptId(AUTH_ATTEMPT_ID);
    respond.authAttemptResult(AuthAttemptRespondResponseDto.AuthAttemptResultEnum.APPROVED);
    respond.authAttemptMessage("ok");
    respond.authAttemptProofTokenResultSignedByIntegration("result-sig");
    org.mockito.ArgumentCaptor<org.ezkey.demodevice.generated.dto.AuthAttemptRespondRequestDto>
        sent =
            org.mockito.ArgumentCaptor.forClass(
                org.ezkey.demodevice.generated.dto.AuthAttemptRespondRequestDto.class);
    when(authApiService.respond(sent.capture(), anyString())).thenReturn(Mono.just(respond));

    Model model = new ConcurrentModel();
    String view =
        controller.pullPendingAuth(ENROLLMENT_ID, null, QR_TEXT, model, new MockHttpSession());

    assertThat(view).isEqualTo("phone/ezkey/auth_result");
    assertThat(sent.getValue().getAuthAttemptAutoAccepted()).isTrue();
    assertThat(sent.getValue().getAuthAttemptChallengeResponse())
        .isEqualTo(Integer.valueOf(CHALLENGE));
    verify(cryptoService).signStringToBase64(eq(PROOF_TOKEN + "|true|auto"), anyString());
    assertThat(model.getAttribute("automaticSignIn")).isEqualTo(true);
  }

  @Test
  @DisplayName("scanned and eligible but not opted in: the card, nothing sent")
  void scannedEligibleNotOptedIn_showsTheCard() {
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.of(sampleRecord()));
    scannedPending(true);

    Model model = new ConcurrentModel();
    String view =
        controller.pullPendingAuth(ENROLLMENT_ID, null, QR_TEXT, model, new MockHttpSession());

    assertThat(view).isEqualTo("phone/ezkey/auth_pending");
    verify(authApiService, never()).respond(any(), anyString());
  }

  @Test
  @DisplayName("typed pull never auto-approves, even when the enrollment opted in")
  void typedPullOptedIn_neverAutoApproves() {
    when(storeService.load(ENROLLMENT_ID))
        .thenReturn(Optional.of(sampleRecord().withAutoSignIn(true)));
    when(cryptoService.generateProofToken()).thenReturn(DEVICE_PROOF);
    when(cryptoService.signStringToBase64(anyString(), anyString())).thenReturn(DEVICE_SIG);
    AuthAttemptPendingResponseDto pending = new AuthAttemptPendingResponseDto();
    pending.authAttemptId(AUTH_ATTEMPT_ID);
    pending.authAttemptProofToken(PROOF_TOKEN);
    pending.authAttemptProofTokenSignedByIntegration(INTEGRATION_SIG);
    pending.authAttemptAutoAcceptEligible(true);
    when(authApiService.pending(any(), anyString()))
        .thenReturn(Mono.just(new PendingAuthPull(pending, null)));
    when(cryptoService.validateSignature(anyString(), anyString(), anyString())).thenReturn(true);

    Model model = new ConcurrentModel();
    String view =
        controller.pullPendingAuth(ENROLLMENT_ID, CHALLENGE, model, new MockHttpSession());

    assertThat(view).isEqualTo("phone/ezkey/auth_pending");
    verify(authApiService, never()).respond(any(), anyString());
  }

  @Test
  @DisplayName("turning automatic sign-in on persists the consent for that enrollment")
  void setAutoSignIn_persistsConsent() {
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.of(sampleRecord()));

    String view = controller.setAutoSignIn(ENROLLMENT_ID, true);

    org.mockito.ArgumentCaptor<Record> saved = org.mockito.ArgumentCaptor.forClass(Record.class);
    verify(storeService).save(saved.capture());
    assertThat(saved.getValue().autoSignInEnabled()).isTrue();
    assertThat(view).isEqualTo("redirect:/phone/ezkey/enrollments/" + ENROLLMENT_ID + "/auth");
  }

  @Test
  @DisplayName("turning automatic sign-in on for a missing enrollment saves nothing")
  void setAutoSignIn_missingEnrollmentSavesNothing() {
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.empty());

    String view = controller.setAutoSignIn(ENROLLMENT_ID, true);

    verify(storeService, never()).save(any());
    assertThat(view).isEqualTo("redirect:/phone/ezkey/enrollments/" + ENROLLMENT_ID + "/auth");
  }

  @Test
  @DisplayName("scanned, opted in but not eligible: the card, nothing sent")
  void scannedNotEligibleOptedIn_showsTheCard() {
    when(storeService.load(ENROLLMENT_ID))
        .thenReturn(Optional.of(sampleRecord().withAutoSignIn(true)));
    scannedPending(false);

    Model model = new ConcurrentModel();
    String view =
        controller.pullPendingAuth(ENROLLMENT_ID, null, QR_TEXT, model, new MockHttpSession());

    assertThat(view).isEqualTo("phone/ezkey/auth_pending");
    verify(authApiService, never()).respond(any(), anyString());
  }

  @Test
  @DisplayName("a scanned answer without the signed flag is refused, no fallback to the typed form")
  void scannedPull_missingFlag_isRefused() {
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.of(sampleRecord()));
    when(cryptoService.generateProofToken()).thenReturn(DEVICE_PROOF);
    when(cryptoService.signStringToBase64(anyString(), anyString())).thenReturn(DEVICE_SIG);
    AuthAttemptPendingResponseDto pending = new AuthAttemptPendingResponseDto();
    pending.authAttemptId(AUTH_ATTEMPT_ID);
    pending.authAttemptProofToken(PROOF_TOKEN);
    pending.authAttemptProofTokenSignedByIntegration(INTEGRATION_SIG);
    when(authApiService.pending(any(), anyString()))
        .thenReturn(Mono.just(new PendingAuthPull(pending, null)));

    Model model = new ConcurrentModel();
    controller.pullPendingAuth(ENROLLMENT_ID, null, QR_TEXT, model, new MockHttpSession());

    assertThat(model.getAttribute("error")).isEqualTo("Invalid integration signature");
    verify(cryptoService, never()).validateSignature(anyString(), anyString(), anyString());
  }

  @Test
  @DisplayName("the public QR identity of a manual enrollment never becomes an HTTP target")
  void defaultQrIdentityStaysSeparateFromNetworkTarget() {
    DemoDeviceProperties props = new DemoDeviceProperties();
    props.setQrAuthBaseUrl(AUTH_API + "/enroll");
    String internal = "http://auth-api:8080";
    EzkeyAppController local =
        new EzkeyAppController(authApiService, cryptoService, storeService, internal, props);
    Record manual = sampleRecord();
    manual.setEnrollmentUrl(null);
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.of(manual));
    when(cryptoService.generateProofToken()).thenReturn(DEVICE_PROOF);
    when(cryptoService.signStringToBase64(anyString(), anyString())).thenReturn(DEVICE_SIG);
    when(authApiService.pending(any(), eq(internal))).thenReturn(Mono.empty());

    local.pullPendingAuth(
        ENROLLMENT_ID, null, QR_TEXT, new ConcurrentModel(), new MockHttpSession());

    verify(authApiService).pending(any(), eq(internal));
  }

  @Test
  @DisplayName("the default QR identity never overrides another enrollment's trusted URL")
  void explicitEnrollmentCannotUseOtherQrIdentity() {
    DemoDeviceProperties props = new DemoDeviceProperties();
    props.setQrAuthBaseUrl(AUTH_API + "/enroll");
    EzkeyAppController local =
        new EzkeyAppController(authApiService, cryptoService, storeService, AUTH_API, props);
    Record other = sampleRecord();
    other.setEnrollmentUrl(AUTH_API + "/other");
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.of(other));
    Model model = new ConcurrentModel();
    local.pullPendingAuth(ENROLLMENT_ID, null, QR_TEXT, model, new MockHttpSession());
    assertThat(model.getAttribute("error")).isEqualTo(EzkeyAppController.MSG_QR_NOT_VALID);
    verify(cryptoService, never()).generateProofToken();
    verify(authApiService, never()).pending(any(), anyString());
  }

  @Test
  @DisplayName("a malformed QR text never reaches the Auth API")
  void malformedQr_isRefusedLocally() {
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.of(sampleRecord()));
    for (String bad :
        new String[] {
          QR_TEXT.replace("654321", "654322"),
          "EZKA2|3|654321|" + SELECTOR + "|u",
          "EZKA2|3|654321|short|u",
          "EZKA2|x|654321|" + SELECTOR + "|u",
          "EZKA2|3|0123|" + SELECTOR + "|u",
          "EZKA1|3|654321|" + SELECTOR
        }) {
      Model model = new ConcurrentModel();
      controller.pullPendingAuth(ENROLLMENT_ID, null, bad, model, new MockHttpSession());
      assertThat(model.getAttribute("error")).isEqualTo(EzkeyAppController.MSG_QR_NOT_VALID);
    }
    verify(authApiService, never()).pending(any(), anyString());
  }

  @Test
  @DisplayName("a typed code that is not 2 to 6 digits never reaches the Auth API")
  void invalidCodeIsRefusedLocally() {
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.of(sampleRecord()));

    for (String bad : new String[] {null, "", "7", "1234567", "0123", "12a", "-42"}) {
      Model model = new ConcurrentModel();
      controller.pullPendingAuth(ENROLLMENT_ID, bad, model, new MockHttpSession());
      assertThat(model.getAttribute("error")).isEqualTo(EzkeyAppController.MSG_ENTER_CODE);
    }
    verify(authApiService, never()).pending(any(), anyString());
  }

  @Test
  @DisplayName("respond logs ids only — never challenge, tokens, or signatures")
  void respondToAuthDoesNotLogChallengeOrTokens() {
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.of(sampleRecord()));
    when(cryptoService.signStringToBase64(anyString(), anyString())).thenReturn(DEVICE_SIG);

    AuthAttemptRespondResponseDto respond = new AuthAttemptRespondResponseDto();
    respond.authAttemptId(AUTH_ATTEMPT_ID);
    respond.authAttemptResult(AuthAttemptRespondResponseDto.AuthAttemptResultEnum.APPROVED);
    respond.authAttemptMessage("ok");
    respond.authAttemptProofTokenResultSignedByIntegration(INTEGRATION_SIG);

    when(authApiService.respond(any(), anyString())).thenReturn(Mono.just(respond));
    when(cryptoService.validateSignature(anyString(), eq(INTEGRATION_SIG), anyString()))
        .thenReturn(true);

    Model model = new ConcurrentModel();
    controller.respondToAuth(
        ENROLLMENT_ID,
        AUTH_ATTEMPT_ID,
        true,
        CHALLENGE,
        PROOF_TOKEN,
        false,
        model,
        new MockHttpSession());

    String joined = joinedMessages();
    assertThat(joined).contains(String.valueOf(ENROLLMENT_ID));
    assertThat(joined).contains(String.valueOf(AUTH_ATTEMPT_ID));
    assertThat(joined).doesNotContain(CHALLENGE);
    assertNoSecrets(joined);
  }

  @Test
  @DisplayName("bind error logs status and problem type only — never response body")
  void bindEnrollmentDoesNotLogErrorBody() {
    String leakBody =
        "{\"type\":\"https://ezkey.org/problems/bind-failed\",\"title\":\"x\","
            + "\"detail\":\"body-SECRET-VALUE-do-not-log\"}";
    WebClientResponseException error =
        WebClientResponseException.create(
            400,
            "Bad Request",
            HttpHeaders.EMPTY,
            leakBody.getBytes(StandardCharsets.UTF_8),
            StandardCharsets.UTF_8);
    when(authApiService.bind(anyString(), anyString())).thenReturn(Mono.error(error));

    Model model = new ConcurrentModel();
    controller.bindEnrollment(ENROLLMENT_PROOF, null, model);

    String joined = joinedMessages();
    assertThat(joined).contains("status=400");
    assertThat(joined).contains("https://ezkey.org/problems/bind-failed");
    assertThat(joined).doesNotContain("body-SECRET-VALUE-do-not-log");
    assertThat(joined).doesNotContain(ENROLLMENT_PROOF);
    assertThat(joined).doesNotContain(leakBody);
  }

  @Test
  @DisplayName("bind error ProblemDetail type with CR/LF is sanitized before logging")
  void bindEnrollmentSanitizesProblemTypeCrLf() {
    // JSON escapes \\r\\n → Jackson yields real CR/LF in the type string
    String leakBody =
        "{\"type\":\"https://evil.example/problems/x\\r\\nFAKE_LOG_LINE\",\"title\":\"x\","
            + "\"detail\":\"ignored\"}";
    WebClientResponseException error =
        WebClientResponseException.create(
            400,
            "Bad Request",
            HttpHeaders.EMPTY,
            leakBody.getBytes(StandardCharsets.UTF_8),
            StandardCharsets.UTF_8);
    when(authApiService.bind(anyString(), anyString())).thenReturn(Mono.error(error));

    Model model = new ConcurrentModel();
    controller.bindEnrollment(ENROLLMENT_PROOF, null, model);

    String joined = joinedMessages();
    assertThat(joined).doesNotContain("\r");
    assertThat(joined).doesNotContain("\nFAKE_LOG_LINE");
    assertThat(joined).contains("https://evil.example/problems/x__FAKE_LOG_LINE");
  }

  @Test
  @DisplayName("sanitizeProblemTypeForLog neutralizes CR/LF and truncates")
  void sanitizeProblemTypeForLogBoundsAndNeutralizes() {
    String injected = "https://x/\r\ninject";
    assertThat(EzkeyAppController.sanitizeProblemTypeForLog(injected))
        .isEqualTo("https://x/__inject")
        .doesNotContain("\r")
        .doesNotContain("\n");

    String longType = "https://ezkey.org/problems/" + "a".repeat(200);
    String truncated = EzkeyAppController.sanitizeProblemTypeForLog(longType);
    assertThat(truncated).hasSize(120);
    assertThat(truncated).startsWith("https://ezkey.org/problems/");
  }

  @Test
  @DisplayName("bind override outside allowlist: constant error, no echo in model or logs")
  void bindEnrollmentRejectedOverrideDoesNotEchoUrl() {
    String evil = "https://evil.example/capture-tokens";
    Model model = new ConcurrentModel();
    String view = controller.bindEnrollment(ENROLLMENT_PROOF, evil, model);

    assertThat(view).isEqualTo("phone/ezkey/new_enrollment");
    assertThat(model.getAttribute("error")).isEqualTo(AuthApiUrlValidator.HOST_NOT_ALLOWED_MESSAGE);
    assertThat(model.getAttribute("error").toString())
        .doesNotContain("evil.example")
        .doesNotContain("capture-tokens");
    assertThat(model.getAttribute("authApiBaseUrl")).isNull();

    String joined = joinedMessages();
    assertThat(joined).doesNotContain("evil.example");
    assertThat(joined).doesNotContain("capture-tokens");
    assertThat(joined).doesNotContain(evil);
  }

  @Test
  @DisplayName("invalid challenge format warn does not echo the entered value")
  void invalidChallengeFormatDoesNotLogEnteredValue() {
    when(storeService.load(ENROLLMENT_ID)).thenReturn(Optional.of(sampleRecord()));
    when(cryptoService.signStringToBase64(anyString(), anyString())).thenReturn(DEVICE_SIG);

    String badChallenge = "not-a-number-SECRET";
    Model model = new ConcurrentModel();
    controller.respondToAuth(
        ENROLLMENT_ID,
        AUTH_ATTEMPT_ID,
        true,
        badChallenge,
        PROOF_TOKEN,
        false,
        model,
        new MockHttpSession());

    String joined = joinedMessages();
    assertThat(joined).contains(String.valueOf(AUTH_ATTEMPT_ID));
    assertThat(joined).doesNotContain(badChallenge);
    assertThat(joined).doesNotContain(PROOF_TOKEN);
  }

  private String joinedMessages() {
    return logAppender.list.stream()
        .map(ILoggingEvent::getFormattedMessage)
        .reduce("", (a, b) -> a + "\n" + b);
  }

  private static void assertNoSecrets(String joined) {
    assertThat(joined).doesNotContain(PROOF_TOKEN);
    assertThat(joined).doesNotContain(INTEGRATION_SIG);
    assertThat(joined).doesNotContain(DEVICE_SIG);
    assertThat(joined).doesNotContain(ENROLLMENT_PROOF);
    assertThat(joined).doesNotContain(DEVICE_PROOF);
    assertThat(joined).doesNotContain("SECRET-VALUE");
  }

  private static Record sampleRecord() {
    return new Record(
        ENROLLMENT_ID,
        1,
        "Demo User",
        AUTH_API + "/enroll",
        "integration-public-key",
        ENROLLMENT_PROOF,
        "device-public-key",
        "device-private-key",
        "demo",
        null,
        "Acme",
        "Acme desc",
        null,
        2,
        "Tenant",
        "Tenant desc",
        "NONE");
  }
}
