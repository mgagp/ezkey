/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EncryptionKeyControllerTest
 * Description: Unit tests for EncryptionKeyController listKeys (paginated) endpoint.
 */

package org.ezkey.admin.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.ezkey.admin.security.AdminPrincipal;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.exception.HeavyActionBusyException;
import org.ezkey.audit.integrity.IntegrityHeavyCryptoGate;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminType;
import org.ezkey.security.KeyRotationService;
import org.ezkey.security.KeyUsageVerificationService;
import org.ezkey.security.ManualReencryptionAcceptor;
import org.ezkey.security.ReencryptionService;
import org.ezkey.security.domain.entity.EncryptionKey;
import org.ezkey.security.domain.entity.EncryptionKey.KeyStatus;
import org.ezkey.security.domain.entity.ReencryptionBatch;
import org.ezkey.security.domain.entity.ReencryptionBatch.BatchStatus;
import org.ezkey.security.domain.repository.EncryptionKeyRepository;
import org.ezkey.security.domain.repository.ReencryptionBatchRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;

/**
 * Unit tests for EncryptionKeyController listKeys endpoint (paginated list with optional keyStatus
 * filter).
 *
 * <p><b>Test Coverage:</b>
 *
 * <ul>
 *   <li><b>listKeys:</b> Returns paginated response (content + page); optional keyStatus filter
 *       passed to repository; invalid keyStatus ignored (all keys returned)
 * </ul>
 *
 * @author Ezkey contributors
 * @since 2025
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("EncryptionKeyController listKeys and listBatches Tests")
@SuppressWarnings("unchecked")
class EncryptionKeyControllerTest {

  @Mock private EncryptionKeyRepository keyRepository;
  @Mock private ReencryptionBatchRepository batchRepository;
  @Mock private KeyRotationService rotationService;
  @Mock private ReencryptionService reencryptionService;
  @Mock private AuditLogService auditLogService;
  @Mock private KeyUsageVerificationService keyUsageVerificationService;
  @Mock private ManualReencryptionAcceptor reencryptionAcceptor;

  private EncryptionKeyController controller;

  private EncryptionKey key1;
  private EncryptionKey key2;
  private ReencryptionBatch batch1;
  private Authentication globalAdminAuth;
  private HttpServletRequest httpRequest;

  @BeforeEach
  void setUp() {
    controller =
        new EncryptionKeyController(
            keyRepository,
            batchRepository,
            rotationService,
            reencryptionService,
            auditLogService,
            keyUsageVerificationService,
            reencryptionAcceptor);

    OffsetDateTime now = OffsetDateTime.now();
    key1 = new EncryptionKey(100L, KeyStatus.PRIMARY, "AES256_GCM", now, "SYSTEM");
    key1.setPromotedPrimaryAt(now);
    key1.setRecordsEncrypted(50L);
    key1.setRecordsReencrypted(0L);

    key2 = new EncryptionKey(101L, KeyStatus.ENABLED, "AES256_GCM", now.minusDays(1), "SYSTEM");
    key2.setRecordsEncrypted(100L);
    key2.setRecordsReencrypted(50L);

    batch1 =
        new ReencryptionBatch(
            "ezkey_enrollment", "integration_private_key", key2, key1, 10, "SYSTEM");
    batch1.setBatchId(1);
    batch1.setStatus(BatchStatus.PENDING);
    batch1.setProgressPct(BigDecimal.ZERO);

    globalAdminAuth = mock(Authentication.class);
    lenient()
        .when(globalAdminAuth.getPrincipal())
        .thenReturn(new AdminPrincipal(7, AdminType.GLOBAL_ADMIN, null, null));

    httpRequest = mock(HttpServletRequest.class);
    lenient().when(httpRequest.getHeader("CF-Connecting-IP")).thenReturn(null);
    lenient().when(httpRequest.getHeader("X-Forwarded-For")).thenReturn(null);
    lenient().when(httpRequest.getHeader("X-Real-IP")).thenReturn(null);
    lenient().when(httpRequest.getRemoteAddr()).thenReturn("203.0.113.50");
    lenient().when(httpRequest.getHeader("User-Agent")).thenReturn("sec018-test-agent");

    lenient()
        .when(keyUsageVerificationService.computeSnapshot(any(EncryptionKey.class)))
        .thenAnswer(inv -> {
          EncryptionKey k = inv.getArgument(0);
          OffsetDateTime ts = OffsetDateTime.now();
          return switch (k.getKeyStatus()) {
            case PRIMARY ->
                new KeyUsageVerificationService.KeyUsageSnapshot(
                    KeyUsageVerificationService.LIFECYCLE_PRIMARY,
                    50L,
                    2,
                    ts,
                    KeyUsageVerificationService.VERIFICATION_PRIMARY_USAGE,
                    false,
                    false,
                    null);
            case ENABLED ->
                new KeyUsageVerificationService.KeyUsageSnapshot(
                    KeyUsageVerificationService.LIFECYCLE_ENABLED_IN_USE,
                    0L,
                    0,
                    ts,
                    KeyUsageVerificationService.VERIFICATION_REMAINS_IN_USE,
                    false,
                    false,
                    null);
            default ->
                new KeyUsageVerificationService.KeyUsageSnapshot(
                    KeyUsageVerificationService.LIFECYCLE_PENDING,
                    null,
                    null,
                    ts,
                    KeyUsageVerificationService.VERIFICATION_NOT_APPLICABLE,
                    false,
                    false,
                    null);
          };
        });
  }

  @Test
  @DisplayName("Returns paginated list with content and metadata")
  void returnsPaginatedList() {
    Pageable pageable = PageRequest.of(0, 20);
    Page<EncryptionKey> repoPage = new PageImpl<>(java.util.List.of(key1, key2), pageable, 2);

    when(keyRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(repoPage);

    ResponseEntity<Page<EncryptionKeyController.EncryptionKeyResponse>> response =
        controller.listKeys(null, pageable);

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertNotNull(response.getBody());
    Page<EncryptionKeyController.EncryptionKeyResponse> body = response.getBody();
    assertNotNull(body);
    assertEquals(2, body.getTotalElements());
    assertEquals(2, body.getContent().size());
    assertEquals(100L, body.getContent().get(0).keyId());
    assertEquals("PRIMARY", body.getContent().get(0).keyStatus());
    assertEquals(101L, body.getContent().get(1).keyId());
    assertEquals("ENABLED", body.getContent().get(1).keyStatus());
    verify(keyRepository).findAll(any(Specification.class), eq(pageable));
  }

  @Test
  @DisplayName("Passes keyStatus filter to repository")
  void passesKeyStatusFilter() {
    Pageable pageable = PageRequest.of(0, 20);
    Page<EncryptionKey> repoPage = new PageImpl<>(java.util.List.of(key1), pageable, 1);

    when(keyRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(repoPage);

    ResponseEntity<Page<EncryptionKeyController.EncryptionKeyResponse>> response =
        controller.listKeys("PRIMARY", pageable);

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertNotNull(response.getBody());
    assertEquals(1, response.getBody().getContent().size());
    assertEquals(100L, response.getBody().getContent().get(0).keyId());
    verify(keyRepository).findAll(any(Specification.class), eq(pageable));
  }

  @Test
  @DisplayName("Invalid keyStatus is ignored and all keys returned")
  void invalidKeyStatusIgnored() {
    Pageable pageable = PageRequest.of(0, 20);
    Page<EncryptionKey> repoPage = new PageImpl<>(java.util.List.of(key1, key2), pageable, 2);

    when(keyRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(repoPage);

    ResponseEntity<Page<EncryptionKeyController.EncryptionKeyResponse>> response =
        controller.listKeys("INVALID_STATUS", pageable);

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertNotNull(response.getBody());
    assertEquals(2, response.getBody().getContent().size());
    verify(keyRepository).findAll(any(Specification.class), eq(pageable));
  }

  @Test
  @DisplayName("Returns empty page when no keys match")
  void returnsEmptyPage() {
    Pageable pageable = PageRequest.of(0, 20);
    Page<EncryptionKey> repoPage = new PageImpl<>(java.util.List.of(), pageable, 0);

    when(keyRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(repoPage);

    ResponseEntity<Page<EncryptionKeyController.EncryptionKeyResponse>> response =
        controller.listKeys(null, pageable);

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertNotNull(response.getBody());
    assertEquals(0, response.getBody().getTotalElements());
    assertEquals(0, response.getBody().getContent().size());
  }

  @Test
  @DisplayName("listBatches returns paginated page with content and metadata")
  void listBatchesReturnsPaginatedPage() {
    Pageable pageable = PageRequest.of(0, 20);
    Page<ReencryptionBatch> repoPage = new PageImpl<>(java.util.List.of(batch1), pageable, 1);

    when(batchRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(repoPage);

    ResponseEntity<Page<EncryptionKeyController.ReencryptionBatchResponse>> response =
        controller.listBatches(null, null, null, null, null, null, null, pageable);

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertNotNull(response.getBody());
    Page<EncryptionKeyController.ReencryptionBatchResponse> body = response.getBody();
    assertNotNull(body);
    assertEquals(1, body.getTotalElements());
    assertEquals(1, body.getContent().size());
    assertEquals(1, body.getContent().get(0).batchId());
    assertEquals("PENDING", body.getContent().get(0).status());
    assertEquals("ezkey_enrollment", body.getContent().get(0).targetTable());
    assertNull(body.getContent().get(0).shardIndex());
    assertNull(body.getContent().get(0).shardCount());
    verify(batchRepository).findAll(any(Specification.class), eq(pageable));
  }

  @Test
  @DisplayName("listBatches passes status filter to repository")
  void listBatchesPassesStatusFilter() {
    Pageable pageable = PageRequest.of(0, 20);
    Page<ReencryptionBatch> repoPage = new PageImpl<>(java.util.List.of(batch1), pageable, 1);

    when(batchRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(repoPage);

    ResponseEntity<Page<EncryptionKeyController.ReencryptionBatchResponse>> response =
        controller.listBatches("PENDING", null, null, null, null, null, null, pageable);

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertNotNull(response.getBody());
    assertEquals(1, response.getBody().getContent().size());
    verify(batchRepository).findAll(any(Specification.class), eq(pageable));
  }

  @Test
  @DisplayName("triggerFullReencryption returns 202 at once; discovery is in the background (#791)")
  void triggerFullReencryptionReturnsAccepted() {
    ResponseEntity<EncryptionKeyController.ReencryptionAcceptedResponse> response =
        controller.triggerFullReencryption(globalAdminAuth, httpRequest);

    assertEquals(HttpStatus.ACCEPTED, response.getStatusCode());
    assertNotNull(response.getBody());
    verify(reencryptionAcceptor).accept(ManualReencryptionAcceptor.Kind.FULL, null, 7);
    verify(reencryptionService, never()).enqueueFullReencryption();

    ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
    verify(auditLogService).log(captor.capture());
    AuditLog logged = captor.getValue();
    assertEquals(EventType.REENCRYPTION_STARTED, logged.getEventType());
    assertEquals(EventStatus.SUCCESS, logged.getEventStatus());
    assertEquals(7, logged.getAdminId());
    assertEquals("203.0.113.50", logged.getIpAddress());
    assertEquals("sec018-test-agent", logged.getUserAgent());
  }

  @Test
  @DisplayName("triggerReencryptionForKey returns 202 with the key id (SEC-018 audit)")
  void triggerReencryptionForKeyReturnsAccepted() {
    ResponseEntity<EncryptionKeyController.ReencryptionAcceptedResponse> response =
        controller.triggerReencryptionForKey(101L, globalAdminAuth, httpRequest);

    assertEquals(HttpStatus.ACCEPTED, response.getStatusCode());
    assertNotNull(response.getBody());
    assertEquals(101L, response.getBody().keyId());
    verify(reencryptionAcceptor).accept(ManualReencryptionAcceptor.Kind.KEY, 101L, 7);

    ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
    verify(auditLogService).log(captor.capture());
    AuditLog logged = captor.getValue();
    assertEquals(EventType.REENCRYPTION_STARTED, logged.getEventType());
    assertEquals(7, logged.getAdminId());
    assertEquals("203.0.113.50", logged.getIpAddress());
    assertEquals("sec018-test-agent", logged.getUserAgent());
  }

  @Test
  @DisplayName("createBatches returns 202 at once (#791)")
  void createBatchesReturnsAccepted() {
    ResponseEntity<EncryptionKeyController.ReencryptionAcceptedResponse> response =
        controller.createBatches(globalAdminAuth, httpRequest);

    assertEquals(HttpStatus.ACCEPTED, response.getStatusCode());
    verify(reencryptionAcceptor).accept(ManualReencryptionAcceptor.Kind.CREATE_ONLY, null, 7);
    verify(batchRepository, never()).count();
  }

  @Test
  @DisplayName("A busy heavy-action slot propagates (409 via the domain handler), no audit")
  void triggerWhenSlotBusyPropagates() {
    doThrow(new HeavyActionBusyException(IntegrityHeavyCryptoGate.Holder.OPERATOR_JOB))
        .when(reencryptionAcceptor)
        .accept(ManualReencryptionAcceptor.Kind.FULL, null, 7);

    assertThrows(
        HeavyActionBusyException.class,
        () -> controller.triggerFullReencryption(globalAdminAuth, httpRequest));
    verify(auditLogService, never()).log(any());
  }

  @Test
  @DisplayName("A PRIMARY or unknown key is rejected with 400 in the request")
  void triggerForPrimaryKeyIsBadRequest() {
    doThrow(new IllegalArgumentException("Cannot re-encrypt PRIMARY key: 100"))
        .when(reencryptionAcceptor)
        .accept(ManualReencryptionAcceptor.Kind.KEY, 100L, 7);

    ResponseEntity<EncryptionKeyController.ReencryptionAcceptedResponse> response =
        controller.triggerReencryptionForKey(100L, globalAdminAuth, httpRequest);

    assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
  }

  @Test
  @DisplayName("resumeBatch returns 202 Accepted and writes attribution audit (SEC-018)")
  void resumeBatchReturnsAccepted() {
    when(batchRepository.findById(1)).thenReturn(java.util.Optional.of(batch1));

    ResponseEntity<EncryptionKeyController.BatchResumeResponse> response =
        controller.resumeBatch(1, globalAdminAuth, httpRequest);

    assertEquals(HttpStatus.ACCEPTED, response.getStatusCode());
    assertNotNull(response.getBody());
    assertEquals(1, response.getBody().batchId());
    verify(reencryptionService).enqueueBatchProcessing(java.util.List.of(batch1));

    ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
    verify(auditLogService).log(captor.capture());
    AuditLog logged = captor.getValue();
    assertEquals(EventType.REENCRYPTION_STARTED, logged.getEventType());
    assertEquals(EventStatus.SUCCESS, logged.getEventStatus());
    assertEquals(7, logged.getAdminId());
    assertEquals("203.0.113.50", logged.getIpAddress());
    assertEquals("sec018-test-agent", logged.getUserAgent());
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.EnumSource(
      value = ReencryptionBatch.BatchStatus.class,
      names = {"COMPLETED", "IN_PROGRESS"})
  @DisplayName("resumeBatch refuses COMPLETED and IN_PROGRESS with a state conflict (#1431)")
  void resumeBatchRefusesCompletedAndInProgress(ReencryptionBatch.BatchStatus status) {
    batch1.setStatus(status);
    when(batchRepository.findById(1)).thenReturn(java.util.Optional.of(batch1));

    IllegalStateException ex =
        assertThrows(
            IllegalStateException.class,
            () -> controller.resumeBatch(1, globalAdminAuth, httpRequest));

    assertTrue(ex.getMessage().contains(status.name()));
    verify(reencryptionService, never()).enqueueBatchProcessing(any());
    verifyNoInteractions(auditLogService);
  }

  @Test
  @DisplayName(
      "resumeBatch enqueue failure: audit and body carry the classified reason only (#785)")
  void resumeBatchFailureUsesClassifiedReason() {
    batch1.setStatus(ReencryptionBatch.BatchStatus.FAILED);
    when(batchRepository.findById(1)).thenReturn(java.util.Optional.of(batch1));
    org.mockito.Mockito.doThrow(new RuntimeException("UPDATE ezkey_x SET secret='leak'"))
        .when(reencryptionService)
        .enqueueBatchProcessing(any());

    ResponseEntity<EncryptionKeyController.BatchResumeResponse> response =
        controller.resumeBatch(1, globalAdminAuth, httpRequest);

    assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
    assertEquals("Failed to resume batch: RuntimeException", response.getBody().message());
    ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
    verify(auditLogService).log(captor.capture());
    assertEquals("RuntimeException", captor.getValue().getErrorMessage());
    assertTrue(!captor.getValue().getEventDetails().contains("leak"));
  }
}
