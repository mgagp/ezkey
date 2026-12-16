/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Configuration: QrAuthBaseUrlStartupCheck
 * Description: Fail-closed check that the Admin API knows the public Auth API URL (#1300).
 */

package org.ezkey.admin.config;

import org.ezkey.config.QrCodeProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Refuses to start the Admin API without a valid {@code ezkey.qr.auth-base-url}.
 *
 * <p>Every enrollment invitation carries {@code authUrl} (#1300). Failing here, at startup, keeps
 * the failure with the operator who sets the property instead of surfacing it as an error on the
 * first enrollment. Fail-closed: continuing would hand out invitations that name no server.
 *
 * @author Ezkey contributors
 * @since 2026
 */
@Configuration
public class QrAuthBaseUrlStartupCheck {

  /**
   * Validates the configured Auth API base URL.
   *
   * @param qrCodeProperties the QR code configuration properties
   * @throws IllegalStateException when the URL is missing or malformed
   */
  public QrAuthBaseUrlStartupCheck(QrCodeProperties qrCodeProperties) {
    qrCodeProperties.requireAuthBaseUrl();
  }
}
