/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuditLogServiceAbsorbedWriteTest
 * Description: An absorbed audit write reaches the operator alert and logs no row content (#1581).
 */

package org.ezkey.audit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.sql.SQLException;
import java.util.function.Consumer;
import org.ezkey.audit.domain.ApiName;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.domain.repository.AuditLogRepository;
import org.ezkey.audit.integrity.AuditChainCheckpointRepository;
import org.ezkey.audit.integrity.AuditHmacService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanCreationNotAllowedException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

/**
 * Fail-open path of {@link AuditLogService#log}: the caller never sees the failure, the operator
 * alert is told, and the ERROR line carries class names and SQLSTATE only.
 *
 * @since 2026
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Absorbed audit write (#1581)")
class AuditLogServiceAbsorbedWriteTest {

  /** Stands for row content a PostgreSQL message can quote ("Failing row contains ..."). */
  private static final String ROW_CONTENT =
      "Failing row contains (4242, 203.0.113.9, s3cr3t-detail)";

  @Mock private AuditLogRepository auditLogRepository;
  @Mock private AuditChainCheckpointRepository checkpointRepository;
  @Mock private AuditHmacService auditHmacService;
  @Mock private PlatformTransactionManager transactionManager;
  @Mock private TransactionStatus transactionStatus;
  @Mock private ObjectProvider<AuditWriteFailureAlert> writeFailureAlertProvider;
  @Mock private AuditWriteFailureAlert writeFailureAlert;

  private AuditLogService auditLogService;
  private ListAppender<ILoggingEvent> logAppender;
  private Logger serviceLogger;
  private Level previousLevel;

  @BeforeEach
  void setUp() {
    when(transactionManager.getTransaction(any(TransactionDefinition.class)))
        .thenReturn(transactionStatus);
    lenient()
        .doAnswer(invocation -> {
          Consumer<AuditWriteFailureAlert> consumer = invocation.getArgument(0);
          consumer.accept(writeFailureAlert);
          return null;
        })
        .when(writeFailureAlertProvider)
        .ifAvailable(any());
    auditLogService =
        new AuditLogService(
            auditLogRepository,
            checkpointRepository,
            auditHmacService,
            transactionManager,
            writeFailureAlertProvider);

    serviceLogger = (Logger) LoggerFactory.getLogger(AuditLogService.class);
    previousLevel = serviceLogger.getLevel();
    serviceLogger.setLevel(Level.INFO);
    logAppender = new ListAppender<>();
    logAppender.start();
    serviceLogger.addAppender(logAppender);
  }

  @AfterEach
  void tearDown() {
    serviceLogger.detachAppender(logAppender);
    serviceLogger.setLevel(previousLevel);
  }

  @Test
  @DisplayName("a failed insert is absorbed, reported to the alert, and logs no row content")
  void absorbedWrite_reportsAlert_andLogsNoRowContent() {
    when(auditHmacService.isActive()).thenReturn(false);
    when(auditHmacService.getInstanceId()).thenReturn("test-instance");
    when(auditLogRepository.nextAuditLogId()).thenReturn(7L);
    DataIntegrityViolationException failure =
        new DataIntegrityViolationException(
            "could not execute statement; " + ROW_CONTENT,
            new SQLException("ERROR: null value; Detail: " + ROW_CONTENT, "23502"));
    when(auditLogRepository.save(any(AuditLog.class))).thenThrow(failure);

    AuditLog entry =
        AuditLog.builder()
            .eventType(EventType.ADMIN_LOGIN)
            .eventAction("login_attempt")
            .eventStatus(EventStatus.SUCCESS)
            .apiName(ApiName.ADMIN_API)
            .build();

    assertThatCode(() -> auditLogService.log(entry)).doesNotThrowAnyException();

    verify(writeFailureAlert).recordAbsorbedWrite(EventType.ADMIN_LOGIN, failure);

    assertThat(logAppender.list).hasSize(1);
    ILoggingEvent line = logAppender.list.getFirst();
    assertThat(line.getLevel()).isEqualTo(Level.ERROR);
    assertThat(line.getFormattedMessage())
        .isEqualTo(
            "Audit entry lost (fail-open): eventType=ADMIN_LOGIN error=SQLException"
                + " sqlState=23502");
    assertThat(line.getThrowableProxy()).isNull();
    assertThat(line.getFormattedMessage()).doesNotContain("s3cr3t", "203.0.113.9", "Failing row");
  }

  @Test
  @DisplayName("an alert that cannot be had never reaches the caller")
  void failingAlert_isAbsorbedToo() {
    when(auditHmacService.getInstanceId()).thenReturn("test-instance");
    when(auditLogRepository.nextAuditLogId()).thenThrow(new IllegalStateException("db down"));

    AuditLog entry =
        AuditLog.builder()
            .eventType(EventType.ADMIN_LOGIN)
            .eventAction("login_attempt")
            .eventStatus(EventStatus.SUCCESS)
            .apiName(ApiName.ADMIN_API)
            .build();

    doThrow(new BeanCreationNotAllowedException("auditWriteFailureAlert", "shutting down"))
        .when(writeFailureAlertProvider)
        .ifAvailable(any());

    assertThatCode(() -> auditLogService.log(entry)).doesNotThrowAnyException();
    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getFormattedMessage)
        .contains("Audit write failure alert unavailable: BeanCreationNotAllowedException");
  }
}
