/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.authattempt.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.ezkey.authattempt.domain.AuthAttemptPendingRequest;
import org.ezkey.authattempt.domain.AuthAttemptPendingResponse;
import org.ezkey.authattempt.domain.AuthAttemptStatus;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.exception.NoPendingAuthAttemptException;
import org.ezkey.exception.auth.AuthAttemptRequestFailedException;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.signature.SignatureService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

/**
 * The scanned pull of the QR sign-in (#1892): one signed string per endpoint with no fallback, the
 * selector in the selection, and the auto-accept eligibility computed fail-closed.
 *
 * @since 2026
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AuthAttemptPendingService scanned pull (#1892)")
class AuthAttemptPendingServiceScannedTest {

  private static final String SELECTOR = "q3JtU1b7x0V2m9aKd8s4Zw";

  @Mock private AuthAttemptRepository authAttemptRepository;
  @Mock private EnrollmentRepository enrollmentRepository;
  @Mock private SignatureService signatureService;
  @Mock private ObjectProvider<AuthPendingOwnershipRateLimiter> ownershipRateLimiter;
  @Mock private IntegrationRepository integrationRepository;

  private AuthAttemptPendingService service;

  @BeforeEach
  void setUp() {
    service =
        new AuthAttemptPendingService(
            authAttemptRepository,
            enrollmentRepository,
            signatureService,
            ownershipRateLimiter,
            integrationRepository);
  }

  @Test
  @DisplayName(
      "the eligibility matrix has exactly one true row (scanned x known x on x not system)")
  void eligibilityMatrix_hasExactlyOneTrueRow() {
    List<String> trueRows = new ArrayList<>();
    for (boolean scanned : new boolean[] {false, true}) {
      for (boolean known : new boolean[] {false, true}) {
        for (boolean enabled : new boolean[] {false, true}) {
          for (boolean system : new boolean[] {false, true}) {
            boolean eligible = pull(scanned, known, enabled, system).eligibleOrNull();
            String row =
                "scanned=" + scanned + " known=" + known + " on=" + enabled + " system=" + system;
            if (eligible) {
              trueRows.add(row);
            }
          }
        }
      }
    }
    assertThat(trueRows).containsExactly("scanned=true known=true on=true system=false");
  }

  @Test
  @DisplayName("a scanned pull signs the four-segment string and sets the JSON field")
  void scannedPull_signsFourSegments_andOffersOnlyWhenEligible() {
    Pulled eligible = pull(true, true, true, false);
    assertThat(eligible.signedPayload).isEqualTo("attempt-proof|7|42|true");
    assertThat(eligible.response.getAuthAttemptAutoAcceptEligible()).isTrue();
    assertThat(eligible.attempt.isAuthAttemptAutoAcceptOffered()).isTrue();

    Pulled refused = pull(true, true, false, false);
    assertThat(refused.signedPayload).isEqualTo("attempt-proof|7|42|false");
    assertThat(refused.response.getAuthAttemptAutoAcceptEligible()).isFalse();
    assertThat(refused.attempt.isAuthAttemptAutoAcceptOffered()).isFalse();
  }

  @Test
  @DisplayName("a typed pull keeps today's three-segment string and carries no new field")
  void typedPull_isUnchanged_neverOffered() {
    Pulled typed = pull(false, true, true, false);
    assertThat(typed.signedPayload).isEqualTo("attempt-proof|7|42");
    assertThat(typed.response.getAuthAttemptAutoAcceptEligible()).isNull();
    assertThat(typed.attempt.isAuthAttemptAutoAcceptOffered()).isFalse();
    verify(authAttemptRepository, never())
        .findAndLockLiveByEnrollmentIdAndStatusAndChallengeAndSelectorHash(
            any(), any(), any(), any(), any());
  }

  @Test
  @DisplayName("the device signature is checked against one string only: no fallback")
  void scannedPull_verifiesOneDeviceString_andNeverFallsBack() {
    Enrollment enrollment = enrollment();
    when(enrollmentRepository.findByEnrollmentProofTokenHashAndActive(any(), eq(true)))
        .thenReturn(Optional.of(enrollment));
    when(signatureService.validateDeviceSignature(
            any(), eq("device-token|42|" + SELECTOR), any(), eq("device-pk")))
        .thenReturn(false);

    assertThatThrownBy(() -> service.pending(scannedRequest(), null))
        .isInstanceOf(AuthAttemptRequestFailedException.class);

    verify(signatureService)
        .validateDeviceSignature(any(), eq("device-token|42|" + SELECTOR), any(), any());
    verify(signatureService, never())
        .validateDeviceSignature(any(), eq("device-token|42"), any(), any());
    verify(authAttemptRepository, never()).save(any(AuthAttempt.class));
  }

  @Test
  @DisplayName("a malformed selector is refused before any database read")
  void malformedSelector_isRefusedBeforeAnyRead() {
    for (String bad : new String[] {"", "short", SELECTOR + "x", SELECTOR.substring(1) + "="}) {
      AuthAttemptPendingRequest request = scannedRequest();
      request.setAuthAttemptSelector(bad);
      assertThatThrownBy(() -> service.pending(request, null))
          .isInstanceOf(AuthAttemptRequestFailedException.class);
    }
    verify(enrollmentRepository, never()).findByEnrollmentProofTokenHashAndActive(any(), any());
    verify(signatureService, never()).validateDeviceSignature(any(), any(), any(), any());
  }

  @Test
  @DisplayName("no attempt matches the code and the selector: nothing claimed, nothing stored")
  void noMatch_answersNoPending() {
    Enrollment enrollment = enrollment();
    when(enrollmentRepository.findByEnrollmentProofTokenHashAndActive(any(), eq(true)))
        .thenReturn(Optional.of(enrollment));
    when(signatureService.validateDeviceSignature(any(), anyString(), any(), eq("device-pk")))
        .thenReturn(true);
    when(authAttemptRepository.existsByDeviceProofTokenHash(any())).thenReturn(false);
    when(authAttemptRepository.findAndLockLiveByEnrollmentIdAndStatusAndChallengeAndSelectorHash(
            eq(42),
            eq(AuthAttemptStatus.PENDING.name()),
            eq(42),
            eq(AuthAttemptSelector.hash(SELECTOR)),
            any()))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.pending(scannedRequest(), null))
        .isInstanceOf(NoPendingAuthAttemptException.class);
    verify(authAttemptRepository, never()).save(any(AuthAttempt.class));
  }

  @Test
  @DisplayName("a scanned pull offers nothing when the integration row is missing")
  void scannedPull_missingIntegration_isNotEligible() {
    Enrollment enrollment = enrollment();
    when(enrollment.getIntegrationPrivateKey()).thenReturn("int-priv");
    when(enrollment.getIntegrationPublicKey()).thenReturn("int-pub");
    when(enrollment.getIntegrationId()).thenReturn(3);
    when(enrollmentRepository.findByEnrollmentProofTokenHashAndActive(any(), eq(true)))
        .thenReturn(Optional.of(enrollment));
    when(signatureService.validateDeviceSignature(any(), anyString(), any(), eq("device-pk")))
        .thenReturn(true);
    when(authAttemptRepository.existsByDeviceProofTokenHash(any())).thenReturn(false);
    AuthAttempt attempt = attempt(true);
    when(authAttemptRepository.findAndLockLiveByEnrollmentIdAndStatusAndChallengeAndSelectorHash(
            any(), any(), any(), any(), any()))
        .thenReturn(Optional.of(attempt));
    when(integrationRepository.findById(3)).thenReturn(Optional.empty());
    when(authAttemptRepository.save(any(AuthAttempt.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));
    when(signatureService.signIntegrationPayload(anyString(), eq("int-priv"))).thenReturn("signed");
    when(signatureService.normalizeIntegrationPublicKeyToBase64("int-pub")).thenReturn("int-pub");
    when(signatureService.verifyIntegrationSignature(any(), eq("signed"), eq("int-pub")))
        .thenReturn(true);

    AuthAttemptPendingResponse response = service.pending(scannedRequest(), null);

    assertThat(response.getAuthAttemptAutoAcceptEligible()).isFalse();
    assertThat(attempt.isAuthAttemptAutoAcceptOffered()).isFalse();
  }

  // ------------------------------------------------------------------ helpers

  /** Runs one pull and captures what the integration key signed. */
  private Pulled pull(boolean scanned, boolean known, boolean enabled, boolean system) {
    Enrollment enrollment = enrollment();
    org.mockito.Mockito.lenient()
        .when(enrollment.getIntegrationPrivateKey())
        .thenReturn("int-priv");
    org.mockito.Mockito.lenient().when(enrollment.getIntegrationPublicKey()).thenReturn("int-pub");
    org.mockito.Mockito.lenient().when(enrollment.getIntegrationId()).thenReturn(3);
    when(enrollmentRepository.findByEnrollmentProofTokenHashAndActive(any(), eq(true)))
        .thenReturn(Optional.of(enrollment));
    when(signatureService.validateDeviceSignature(any(), anyString(), any(), eq("device-pk")))
        .thenReturn(true);
    when(authAttemptRepository.existsByDeviceProofTokenHash(any())).thenReturn(false);
    AuthAttempt attempt = attempt(known);
    if (scanned) {
      when(authAttemptRepository.findAndLockLiveByEnrollmentIdAndStatusAndChallengeAndSelectorHash(
              any(), any(), any(), any(), any()))
          .thenReturn(Optional.of(attempt));
    } else {
      when(authAttemptRepository.findAndLockLiveByEnrollmentIdAndStatusAndChallenge(
              any(), any(), any(), any()))
          .thenReturn(Optional.of(attempt));
    }
    Integration integration = new Integration();
    integration.setAutoAcceptEnabled(enabled);
    integration.setIsSystemIntegration(system);
    // Not every combination reaches the integration lookup (fail-closed short circuits).
    org.mockito.Mockito.lenient()
        .when(integrationRepository.findById(3))
        .thenReturn(Optional.of(integration));
    when(authAttemptRepository.save(any(AuthAttempt.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));
    List<String> signed = new ArrayList<>();
    when(signatureService.signIntegrationPayload(anyString(), eq("int-priv")))
        .thenAnswer(invocation -> {
          signed.add(invocation.getArgument(0));
          return "signed";
        });
    when(signatureService.normalizeIntegrationPublicKeyToBase64("int-pub")).thenReturn("int-pub");
    when(signatureService.verifyIntegrationSignature(any(), eq("signed"), eq("int-pub")))
        .thenReturn(true);

    AuthAttemptPendingResponse response =
        service.pending(scanned ? scannedRequest() : typedRequest(), null);
    return new Pulled(response, attempt, signed.get(0));
  }

  private record Pulled(
      AuthAttemptPendingResponse response, AuthAttempt attempt, String signedPayload) {

    boolean eligibleOrNull() {
      return Boolean.TRUE.equals(response.getAuthAttemptAutoAcceptEligible());
    }
  }

  private static AuthAttemptPendingRequest typedRequest() {
    AuthAttemptPendingRequest request = new AuthAttemptPendingRequest();
    request.setEnrollmentId(42);
    request.setEnrollmentProofToken("proof-token");
    request.setDeviceProofToken("device-token");
    request.setDeviceProofTokenSigned("device-sig");
    request.setAuthAttemptChallengeResponse(42);
    return request;
  }

  private static AuthAttemptPendingRequest scannedRequest() {
    AuthAttemptPendingRequest request = typedRequest();
    request.setAuthAttemptSelector(SELECTOR);
    return request;
  }

  private static Enrollment enrollment() {
    Enrollment enrollment = mock(Enrollment.class);
    when(enrollment.getEnrollmentId()).thenReturn(42);
    when(enrollment.getDevicePublicKey()).thenReturn("device-pk");
    return enrollment;
  }

  private static AuthAttempt attempt(boolean knownBrowser) {
    AuthAttempt attempt = new AuthAttempt();
    attempt.setAuthAttemptId(7);
    attempt.setEnrollmentId(42);
    attempt.setCreatedAt(OffsetDateTime.parse("2026-12-17T12:00:00Z"));
    attempt.setAuthAttemptStatus(AuthAttemptStatus.PENDING);
    attempt.setAuthAttemptProofToken("attempt-proof");
    attempt.setAuthAttemptChallenge(42);
    attempt.setAuthAttemptSelectorHash(AuthAttemptSelector.hash(SELECTOR));
    attempt.setAuthAttemptKnownBrowser(knownBrowser);
    return attempt;
  }
}
