/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Application: CryptoApplication
 * Description: Spring Boot application for Ezkey Crypto API.
 */

package org.ezkey.crypto;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

/**
 * Main Spring Boot application for Ezkey Crypto API.
 *
 * <p>This application provides cryptographic endpoints for testing and integration. It runs only in
 * the disposable local clean-start stack (ADR-0016 §2.5.1) — not on Lightsail / ezkey.online.
 *
 * <p>A read-only DataSource (role {@code ezkey_crypto}) loads {@code ezkey_keyset_blob} via {@link
 * org.ezkey.security.domain.repository.KeysetBlobRepository} for {@link
 * org.ezkey.security.EncryptionService}. Key rotation and the full re-encryption pipeline (batch
 * jobs and write-path services) are excluded from component scan.
 *
 * @since 2025
 */
// No in-memory user / generated security password — crypto API permits all (lab tool, no auth).
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ComponentScan(
    basePackages = { //
      "org.ezkey.crypto", //
      "org.ezkey.exception", //
      "org.ezkey.signature", //
      "org.ezkey.config", //
      "org.ezkey.security", //
    },
    excludeFilters = {
      // JPA for KeysetBlob is auto-config only (after DataSource) — see CryptoJpaConfig.
      @ComponentScan.Filter(
          type = FilterType.REGEX,
          pattern = "org\\.ezkey\\.crypto\\.autoconfigure\\..*"),
      @ComponentScan.Filter(
          type = FilterType.ASSIGNABLE_TYPE,
          classes = {
            org.ezkey.security.KeyRotationService.class,
            org.ezkey.security.ReencryptionService.class,
            org.ezkey.security.ManualReencryptionAcceptor.class,
            org.ezkey.security.ReencryptionBatchCreationService.class,
            org.ezkey.security.ReencryptionBatchProcessingService.class,
            org.ezkey.security.ReencryptionBatchParallelRunner.class,
            org.ezkey.security.ReencryptionRecordCipher.class,
            org.ezkey.security.ReencryptionRowPersistenceService.class,
            org.ezkey.security.ReencryptionTargetQueryService.class,
            org.ezkey.security.EncryptionKeyMigrationScopeService.class,
            org.ezkey.security.KeyUsageVerificationService.class,
            org.ezkey.security.KeyRetirementCrossCheckService.class,
            org.ezkey.security.config.ReencryptionExecutorConfiguration.class
          })
    })
public class CryptoApplication {

  /**
   * Main method to start the Ezkey Crypto API application.
   *
   * @param args command line arguments
   */
  public static void main(String[] args) {
    SpringApplication.run(CryptoApplication.class, args);
  }
}
