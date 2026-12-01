/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Service: AdminAuthAttemptTxHelper
 * Description: Transaction helper for creating auth attempts in independent transactions.
 */

package org.ezkey.admin.service;

import org.ezkey.authattempt.domain.AuthAttemptCreateRequest;
import org.ezkey.authattempt.domain.AuthAttemptCreateResponse;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transaction helper for creating auth attempts in independent transactions.
 *
 * <p>This service ensures that auth attempts are created and committed to the database in a
 * separate transaction before the passwordless authentication flow begins waiting, so the attempt
 * is committed whatever happens to the login checks around it.
 *
 * <p><b>Transaction Flow:</b>
 *
 * <ol>
 *   <li>Short lookup transaction: AdminAuthService.authenticatePasswordless(), committed first
 *   <li>Helper transaction: createAuthAttempt() [REQUIRES_NEW - commits immediately], called with
 *       no transaction open, so the login never holds one connection while it asks for a second
 *       (#1603 N3)
 *   <li>No transaction: AuthAttemptWaitService.waitForResponse(), one short read-only transaction
 *       per poll (#1603)
 * </ol>
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 */
@Service
public class AdminAuthAttemptTxHelper {

  private static final Logger logger = LoggerFactory.getLogger(AdminAuthAttemptTxHelper.class);

  private final AuthAttemptService authAttemptService;

  public AdminAuthAttemptTxHelper(AuthAttemptService authAttemptService) {
    this.authAttemptService = authAttemptService;
  }

  /**
   * Create auth attempt in a new transaction that commits immediately.
   *
   * <p>This method creates an authentication attempt in a REQUIRES_NEW transaction that commits
   * before returning. This ensures the auth attempt is visible to the polls of waitForResponse().
   *
   * @param request the auth attempt creation request
   * @return the created auth attempt response with ID and challenge
   */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public AuthAttemptCreateResponse createAuthAttempt(AuthAttemptCreateRequest request) {
    logger.debug(
        "🔧 Creating auth attempt in independent transaction (enrollment: {})",
        request.getEnrollmentId());

    AuthAttemptCreateResponse response = authAttemptService.create(request);

    logger.debug("✅ Auth attempt created and committed (ID: {})", response.getAuthAttemptId());

    // Transaction commits here when method returns
    return response;
  }
}
