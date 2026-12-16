/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: QrCodePayloadServiceTest
 * Description: Unit tests for QR code payload composition with optional auth URL.
 */

package org.ezkey.admin.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ezkey.config.QrCodeProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Unit tests for {@link QrCodePayloadService}.
 *
 * <p>Tests validate JSON payload composition with the required {@code authUrl} field (#1300) and
 * the refusal when it is not configured.
 *
 * @author Ezkey contributors
 * @since 2025
 */
@DisplayName("QrCodePayloadService Tests")
class QrCodePayloadServiceTest {

  private final ObjectMapper objectMapper = new ObjectMapper();

  @Nested
  @DisplayName("Payload without authBaseUrl (#1300)")
  class WithoutAuthUrl {

    @Test
    @DisplayName("Should refuse to compose when the property is unset")
    void composePayload_withoutAuthUrl_isRefused() {
      QrCodePayloadService service = new QrCodePayloadService(new QrCodeProperties());

      IllegalStateException e =
          assertThrows(IllegalStateException.class, () -> service.composePayload("token123"));
      assertTrue(e.getMessage().contains("ezkey.qr.auth-base-url"));
    }

    @Test
    @DisplayName("Should refuse to compose when the property is empty or blank")
    void composePayload_withBlankAuthUrl_isRefused() {
      for (String value : new String[] {"", "   "}) {
        QrCodeProperties properties = new QrCodeProperties();
        properties.setAuthBaseUrl(value);
        QrCodePayloadService service = new QrCodePayloadService(properties);

        assertThrows(IllegalStateException.class, () -> service.composePayload("token123"));
      }
    }
  }

  @Nested
  @DisplayName("Payload with authBaseUrl")
  class WithAuthUrl {

    @Test
    @DisplayName("Should include authUrl when auth-base-url is configured")
    void composePayload_withAuthUrl_shouldIncludeAuthUrl() throws Exception {
      // Arrange
      QrCodeProperties properties = new QrCodeProperties();
      properties.setAuthBaseUrl("https://ezkey.acme.com:8080");
      QrCodePayloadService service = new QrCodePayloadService(properties);

      // Act
      String payload = service.composePayload("proof-token-xyz");

      // Assert
      JsonNode json = objectMapper.readTree(payload);
      assertEquals("proof-token-xyz", json.get("enrollmentProofToken").asString());
      assertTrue(json.has("authUrl"), "authUrl should be present when configured");
      assertEquals("https://ezkey.acme.com:8080", json.get("authUrl").asString());
    }

    @Test
    @DisplayName("Should strip whitespace from authBaseUrl")
    void composePayload_withWhitespaceAuthUrl_shouldStrip() throws Exception {
      // Arrange
      QrCodeProperties properties = new QrCodeProperties();
      properties.setAuthBaseUrl("  https://ezkey.acme.com:8080  ");
      QrCodePayloadService service = new QrCodePayloadService(properties);

      // Act
      String payload = service.composePayload("token");

      // Assert
      JsonNode json = objectMapper.readTree(payload);
      assertEquals("https://ezkey.acme.com:8080", json.get("authUrl").asString());
    }
  }

  @Nested
  @DisplayName("JSON format validation")
  class JsonFormatValidation {

    @Test
    @DisplayName("Should produce valid parseable JSON")
    void composePayload_shouldProduceValidJson() throws Exception {
      // Arrange
      QrCodeProperties properties = new QrCodeProperties();
      properties.setAuthBaseUrl("https://example.com");
      QrCodePayloadService service = new QrCodePayloadService(properties);

      // Act
      String payload = service.composePayload("complex.token.with.dots.1234567890");

      // Assert — simply parsing without exception proves validity
      JsonNode json = objectMapper.readTree(payload);
      assertNotNull(json);
      assertEquals(2, json.size(), "JSON should have exactly 2 fields");
    }

    @Test
    @DisplayName("Should handle proof tokens with special characters")
    void composePayload_withSpecialCharsInToken_shouldEscapeProperly() throws Exception {
      // Arrange
      QrCodeProperties properties = new QrCodeProperties();
      properties.setAuthBaseUrl("https://example.com");
      QrCodePayloadService service = new QrCodePayloadService(properties);
      String tokenWithSpecialChars = "abc+/=.123456789.def+/=";

      // Act
      String payload = service.composePayload(tokenWithSpecialChars);

      // Assert
      JsonNode json = objectMapper.readTree(payload);
      assertEquals(tokenWithSpecialChars, json.get("enrollmentProofToken").asString());
    }

    @Test
    @DisplayName("enrollmentId is not an invitation field")
    void composePayload_shouldOmitEnrollmentId() throws Exception {
      // Arrange
      QrCodeProperties properties = new QrCodeProperties();
      properties.setAuthBaseUrl("https://example.com");
      QrCodePayloadService service = new QrCodePayloadService(properties);

      // Act
      String payload = service.composePayload("token");

      // Assert
      JsonNode json = objectMapper.readTree(payload);
      assertFalse(json.has("enrollmentId"), "enrollmentId is not part of the invitation");
    }
  }

  @Nested
  @DisplayName("Enrollment code (#1494)")
  class EnrollmentCode {

    @Test
    @DisplayName("Should equal the QR payload when auth-base-url is configured")
    void composeEnrollmentCode_withAuthUrl_equalsQrPayload() {
      QrCodeProperties properties = new QrCodeProperties();
      properties.setAuthBaseUrl("https://auth.example.test");
      QrCodePayloadService service = new QrCodePayloadService(properties);

      assertEquals(
          service.composePayload("proof-token-xyz"),
          service.composeEnrollmentCode("proof-token-xyz"));
    }

    @Test
    @DisplayName("Should refuse, not omit authUrl, when auth-base-url is not configured")
    void composeEnrollmentCode_withoutAuthUrl_isRefused() {
      QrCodeProperties properties = new QrCodeProperties();
      properties.setAuthBaseUrl("  ");
      QrCodePayloadService service = new QrCodePayloadService(properties);

      assertThrows(
          IllegalStateException.class, () -> service.composeEnrollmentCode("proof-token-xyz"));
    }

    @Test
    @DisplayName("Should be null when the caller has no proof token")
    void composeEnrollmentCode_withoutToken_isNull() {
      QrCodeProperties properties = new QrCodeProperties();
      properties.setAuthBaseUrl("https://auth.example.test");
      QrCodePayloadService service = new QrCodePayloadService(properties);

      assertNull(service.composeEnrollmentCode(null));
      assertNull(service.composeEnrollmentCode(""));
    }
  }
}
