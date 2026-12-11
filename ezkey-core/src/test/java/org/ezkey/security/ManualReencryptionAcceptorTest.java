/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: ManualReencryptionAcceptorTest
 * Description: Operator re-encryption triggers accept at once and run under the heavy-action slot.
 */

package org.ezkey.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.exception.HeavyActionBusyException;
import org.ezkey.audit.integrity.IntegrityHeavyCryptoGate;
import org.ezkey.audit.integrity.IntegrityHeavyCryptoGate.Holder;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.security.ManualReencryptionAcceptor.Kind;
import org.ezkey.security.domain.entity.EncryptionKey;
import org.ezkey.security.domain.repository.EncryptionKeyRepository;
import org.ezkey.security.exception.EncryptionLifecycleDisabledException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ManualReencryptionAcceptorTest {

  private ReencryptionService reencryptionService;
  private EncryptionOperations encryptionOperations;
  private EncryptionKeyRepository keyRepository;
  private AuditLogService auditLogService;
  private IntegrityHeavyCryptoGate gate;
  private final List<Runnable> queued = new ArrayList<>();
  private ManualReencryptionAcceptor acceptor;

  @BeforeEach
  void setUp() {
    reencryptionService = mock(ReencryptionService.class);
    encryptionOperations = mock(EncryptionOperations.class);
    keyRepository = mock(EncryptionKeyRepository.class);
    auditLogService = mock(AuditLogService.class);
    gate = new IntegrityHeavyCryptoGate();
    when(reencryptionService.isReencryptionEnabled()).thenReturn(true);
    when(encryptionOperations.isEncryptionAvailable()).thenReturn(true);
    acceptor =
        new ManualReencryptionAcceptor(
            reencryptionService,
            encryptionOperations,
            keyRepository,
            gate,
            auditLogService,
            queued::add);
  }

  private void runQueued() {
    queued.forEach(Runnable::run);
    queued.clear();
  }

  @Test
  @DisplayName("Accept returns before discovery; the slot is held until the background run ends")
  void acceptHoldsSlotUntilBackgroundRunEnds() {
    when(reencryptionService.enqueueFullReencryption())
        .thenReturn(new ReencryptionService.ManualReencryptionEnqueueResult(2, List.of(1, 2)));

    acceptor.accept(Kind.FULL, null, 7);

    verify(reencryptionService, never()).enqueueFullReencryption();
    assertThat(gate.holder()).isEqualTo(Holder.REENCRYPTION);

    runQueued();

    verify(reencryptionService).enqueueFullReencryption();
    assertThat(gate.isBusy()).isFalse();
  }

  @Test
  @DisplayName("A second trigger while the slot is held gets the busy refusal with the holder")
  void secondTriggerIsBusy() {
    acceptor.accept(Kind.CREATE_ONLY, null, 7);

    assertThatThrownBy(() -> acceptor.accept(Kind.FULL, null, 7))
        .isInstanceOf(HeavyActionBusyException.class)
        .extracting(ex -> ((HeavyActionBusyException) ex).getBusyHolder())
        .isEqualTo(Holder.REENCRYPTION);
    assertThat(queued).hasSize(1);
  }

  @Test
  @DisplayName("Another heavy action (Integrity job) blocks the trigger")
  void integrityJobBlocksTrigger() {
    gate.tryEnter(Holder.OPERATOR_JOB);

    assertThatThrownBy(() -> acceptor.accept(Kind.FULL, null, 7))
        .isInstanceOf(HeavyActionBusyException.class);
  }

  @Test
  @DisplayName("Disabled re-encryption is refused before the slot is taken")
  void disabledIsRefused() {
    when(reencryptionService.isReencryptionEnabled()).thenReturn(false);

    assertThatThrownBy(() -> acceptor.accept(Kind.CREATE_ONLY, null, 7))
        .isInstanceOf(EncryptionLifecycleDisabledException.class);
    assertThat(gate.isBusy()).isFalse();
  }

  @Test
  @DisplayName("A PRIMARY or unknown key is refused in the request, slot untouched")
  void primaryOrUnknownKeyIsRefused() {
    EncryptionKey primary = new EncryptionKey();
    primary.setKeyStatus(EncryptionKey.KeyStatus.PRIMARY);
    when(keyRepository.findById(1L)).thenReturn(Optional.of(primary));
    when(keyRepository.findById(2L)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> acceptor.accept(Kind.KEY, 1L, 7))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> acceptor.accept(Kind.KEY, 2L, 7))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(gate.isBusy()).isFalse();
  }

  @Test
  @DisplayName("A background failure is audited with the class name only and frees the slot")
  void backgroundFailureIsAuditedAndFreesSlot() {
    when(reencryptionService.enqueueReencryptionForKey(5L))
        .thenThrow(new IllegalStateException("SELECT secret FROM somewhere"));
    EncryptionKey old = new EncryptionKey();
    old.setKeyStatus(EncryptionKey.KeyStatus.ENABLED);
    when(keyRepository.findById(5L)).thenReturn(Optional.of(old));

    acceptor.accept(Kind.KEY, 5L, 7);
    runQueued();

    ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
    verify(auditLogService).log(captor.capture());
    AuditLog logged = captor.getValue();
    assertThat(logged.getEventType()).isEqualTo(EventType.REENCRYPTION_FAILED);
    assertThat(logged.getAdminId()).isEqualTo(7);
    assertThat(logged.getErrorMessage()).isEqualTo("IllegalStateException");
    assertThat(logged.getEventDetails()).doesNotContain("SELECT");
    assertThat(gate.isBusy()).isFalse();
  }

  @Test
  @DisplayName("A rejected submission frees the slot")
  void rejectedSubmissionFreesSlot() {
    ManualReencryptionAcceptor rejecting =
        new ManualReencryptionAcceptor(
            reencryptionService,
            encryptionOperations,
            keyRepository,
            gate,
            auditLogService,
            runnable -> {
              throw new RejectedExecutionException("full");
            });

    assertThatThrownBy(() -> rejecting.accept(Kind.CREATE_ONLY, null, 7))
        .isInstanceOf(RejectedExecutionException.class);
    assertThat(gate.isBusy()).isFalse();
    verify(auditLogService, never()).log(any());
  }
}
