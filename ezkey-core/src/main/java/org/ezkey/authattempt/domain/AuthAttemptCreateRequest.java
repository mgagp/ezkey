/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Domain: AuthAttemptCreateRequest
 * Description: Domain request object for creating authentication attempts.
 */

package org.ezkey.authattempt.domain;

/**
 * Domain request object for creating authentication attempts.
 *
 * <p>This domain object represents the request data used internally by the service layer to create
 * new authentication attempts. It contains the enrollment information and the TTL request.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 * @see org.ezkey.authattempt.service.AuthAttemptService
 * @see org.ezkey.authattempt.domain.AuthAttemptCreateResponse
 * @see org.ezkey.authattempt.domain.entity.AuthAttempt
 */
public class AuthAttemptCreateRequest {

  /**
   * The enrollment ID for which to create the authentication attempt.
   *
   * <p>Must reference an existing and active enrollment. This links the authentication request to a
   * specific user's enrolled device, ensuring that authentication notifications are sent to the
   * correct mobile device.
   */
  private Integer enrollmentId;

  /**
   * SHA-256 hex digest of the client waiter secret capability minted at login. NULL for Integration
   * API attempts.
   */
  private String waiterSecretHash;

  /**
   * Optional per-request TTL in seconds from the initiator (Integration API {@code ttlSeconds}).
   *
   * <p>When null, the service uses {@code ezkey.core.auth-attempt.ttl-seconds}. When present,
   * values below 15 are rejected; values above 120 are clamped to 120 (#895).
   */
  private Integer ttlSeconds;

  private boolean knownBrowser;

  /**
   * Gets the enrollment ID for this authentication attempt.
   *
   * @return the enrollment ID
   */
  public Integer getEnrollmentId() {
    return enrollmentId;
  }

  /**
   * Sets the enrollment ID for this authentication attempt.
   *
   * @param enrollmentId the enrollment ID to set
   */
  public void setEnrollmentId(Integer enrollmentId) {
    this.enrollmentId = enrollmentId;
  }

  /**
   * Gets the SHA-256 hex digest of the waiter secret capability.
   *
   * @return the waiter secret hash, or null if not applicable
   */
  public String getWaiterSecretHash() {
    return waiterSecretHash;
  }

  /**
   * Sets the SHA-256 hex digest of the waiter secret capability.
   *
   * @param waiterSecretHash the waiter secret hash to set
   */
  public void setWaiterSecretHash(String waiterSecretHash) {
    this.waiterSecretHash = waiterSecretHash;
  }

  /**
   * Gets the optional per-request TTL in seconds.
   *
   * @return requested TTL, or null to use the server default
   */
  public Integer getTtlSeconds() {
    return ttlSeconds;
  }

  /**
   * Sets the optional per-request TTL in seconds.
   *
   * @param ttlSeconds requested TTL, or null for the server default
   */
  public void setTtlSeconds(Integer ttlSeconds) {
    this.ttlSeconds = ttlSeconds;
  }

  /**
   * Returns whether the integration says the browser is known (#1892).
   *
   * @return the known-browser signal, false by default
   */
  public boolean isKnownBrowser() {
    return knownBrowser;
  }

  /**
   * Sets the known-browser signal. It is one of the four auto-accept eligibility conditions.
   *
   * @param knownBrowser the signal given by the integration
   */
  public void setKnownBrowser(boolean knownBrowser) {
    this.knownBrowser = knownBrowser;
  }
}
