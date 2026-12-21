/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.authattempt.service;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.Optional;
import org.ezkey.config.QrCodeProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * The QR payload and SVG of a created attempt (#1892): exact payload shape, fail-open without a
 * base URL, and nothing secret in the log.
 *
 * @author Ezkey contributors
 * @since 2026
 */
@DisplayName("AuthAttemptQrService (#1892)")
class AuthAttemptQrServiceTest {

  private static final String HASH =
      "d7b4e3762da3268da749b4a42df16ab42d10dd2f214ae3cf1e326a447cadc1e5";
  private static final String SELECTOR = "AAECAwQFBgcICQoLDA0ODw";

  private static AuthAttemptQrService serviceWith(String baseUrl) {
    QrCodeProperties properties = new QrCodeProperties();
    properties.setAuthBaseUrl(baseUrl);
    return new AuthAttemptQrService(properties);
  }

  @Test
  @DisplayName("payload is EZKA2|routeHint|code|selector|authUrl, SVG is self-contained")
  void build_payloadAndSvg() {
    Optional<AuthAttemptQrService.Qr> qr =
        serviceWith("https://auth.example.org").build(HASH, 42, SELECTOR);

    assertThat(qr).isPresent();
    assertThat(qr.get().payload())
        .isEqualTo("EZKA2|8TwuT20EDLaFxFkYPaqn0A|42|" + SELECTOR + "|https://auth.example.org");
    assertThat(qr.get().svg()).startsWith("<svg").contains("<path").doesNotContain("href");
    assertThat(qr.get().toString()).doesNotContain(SELECTOR).doesNotContain("auth.example.org");
  }

  @Test
  @DisplayName("no base URL → no QR (fail-open), one warning, the selector never logged")
  void build_withoutBaseUrl_failsOpen_andNeverLogsSecrets() {
    Logger logger = (Logger) LoggerFactory.getLogger(AuthAttemptQrService.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    Level previous = logger.getLevel();
    logger.setLevel(Level.DEBUG);
    try {
      AuthAttemptQrService service = serviceWith("");
      assertThat(service.build(HASH, 42, SELECTOR)).isEmpty();
      assertThat(service.build(HASH, 42, SELECTOR)).isEmpty();
      assertThat(appender.list).hasSize(1);
      assertThat(appender.list.get(0).getFormattedMessage()).doesNotContain(SELECTOR);
    } finally {
      logger.detachAppender(appender);
      logger.setLevel(previous);
    }
  }

  @Test
  @DisplayName("a malformed selector or missing code builds nothing")
  void build_rejectsMalformedInputs() {
    AuthAttemptQrService service = serviceWith("https://auth.example.org");
    assertThat(service.build(HASH, 42, "short")).isEmpty();
    assertThat(service.build(HASH, 42, "AAECAwQFBgcICQoLDA0ODx")).isEmpty();
    assertThat(service.build(HASH, 9, SELECTOR)).isEmpty();
    assertThat(service.build(HASH, 1000000, SELECTOR)).isEmpty();
    assertThat(service.build(HASH.toUpperCase(java.util.Locale.ROOT), 42, SELECTOR)).isEmpty();
    assertThat(service.build(HASH, null, SELECTOR)).isEmpty();
    assertThat(service.build("3", 42, SELECTOR)).isEmpty();
    assertThat(service.build(null, 42, SELECTOR)).isEmpty();
  }

  @Test
  @DisplayName("an Auth API URL that contains the QR separator builds nothing")
  void build_authUrlWithPipe_buildsNothing() {
    assertThat(serviceWith("https://auth.example.org/tenant|x").build(HASH, 42, SELECTOR))
        .isEmpty();
  }
}
