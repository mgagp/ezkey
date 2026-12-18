/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.authattempt.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.ezkey.config.QrCodeProperties;
import org.ezkey.security.SensitiveDataHasher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Builds the QR sign-in payload and its SVG for the Integration API create answer (#1892).
 *
 * <p>Payload: {@code EZKA2|<routeHint>|<code>|<selector>|<authUrl>}. {@code authUrl} is last, so it
 * is the remainder after the fourth {@code |}. It is plain text, not an {@code https://} URL, so a
 * phone's camera app does not open a browser on it.
 *
 * <p><b>Fail-open for the QR (§17):</b> without a valid {@code ezkey.qr.auth-base-url} the answer
 * simply has no QR fields. The typed code, which is the whole of today's contract, is untouched, so
 * an upgrade never breaks an integration that has not set the property yet. The payload, the SVG
 * and the selector are never logged.
 *
 * @since 2026
 */
@Service
public class AuthAttemptQrService {

  private static final Logger LOG = LoggerFactory.getLogger(AuthAttemptQrService.class);

  /** Fixed prefix and version of the QR text; the app dispatches on it. */
  public static final String PREFIX = "EZKA2";

  private static final int QUIET_ZONE_MODULES = 4;

  private final QrCodeProperties qrCodeProperties;
  private final AtomicBoolean warned = new AtomicBoolean();

  /**
   * Creates the service.
   *
   * @param qrCodeProperties holds {@code ezkey.qr.auth-base-url}
   */
  public AuthAttemptQrService(QrCodeProperties qrCodeProperties) {
    this.qrCodeProperties = qrCodeProperties;
  }

  /**
   * The QR text and its SVG.
   *
   * @param payload the QR text
   * @param svg the QR as an SVG document
   */
  public record Qr(String payload, String svg) {

    @Override
    public String toString() {
      return "Qr[payload=[PROTECTED], svg=[PROTECTED]]";
    }
  }

  /**
   * Builds the QR for a freshly created attempt.
   *
   * @param deviceKeyHash lower-case SHA-256 hex of the enrolled device public key text
   * @param code the challenge code, as shown on the screen
   * @param selector the plaintext selector, 22 characters
   * @return the QR, or empty when the server cannot build it
   */
  public Optional<Qr> build(String deviceKeyHash, Integer code, String selector) {
    if (deviceKeyHash == null
        || !deviceKeyHash.matches("[0-9a-f]{64}")
        || code == null
        || code < 10
        || code > 999999
        || !AuthAttemptSelector.isWellFormed(selector)
        || !selector.matches(".{21}[AQgw]")) {
      return Optional.empty();
    }
    String authUrl;
    try {
      authUrl = qrCodeProperties.requireAuthBaseUrl();
    } catch (IllegalStateException e) {
      if (warned.compareAndSet(false, true)) {
        LOG.warn(
            "QR sign-in payload not built: ezkey.qr.auth-base-url is not set or not valid on the"
                + " Integration API. Attempts are created without the QR fields; the typed code"
                + " works as before.");
      }
      return Optional.empty();
    }
    if (authUrl.contains("|")) {
      return Optional.empty();
    }
    // Public routing hint only. The Auth API still checks ownership, code and selector.
    String digest =
        SensitiveDataHasher.sha256Hex(
            PREFIX + "|route|" + deviceKeyHash + "|" + selector + "|" + code + "|" + authUrl);
    String hint =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(HexFormat.of().parseHex(digest, 0, 32));
    String payload = PREFIX + "|" + hint + "|" + code + "|" + selector + "|" + authUrl;
    try {
      return Optional.of(new Qr(payload, renderSvg(payload)));
    } catch (WriterException e) {
      LOG.warn("QR sign-in SVG could not be rendered ({})", e.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  /**
   * Renders a text as an SVG QR code: one path of dark-module runs, white background and quiet
   * zone, no external reference.
   *
   * @param text the text to encode
   * @return an SVG document
   * @throws WriterException when the text cannot be encoded
   */
  static String renderSvg(String text) throws WriterException {
    Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
    hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
    hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
    hints.put(EncodeHintType.MARGIN, 0);
    BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints);
    int size = matrix.getWidth() + 2 * QUIET_ZONE_MODULES;
    StringBuilder path = new StringBuilder();
    for (int y = 0; y < matrix.getHeight(); y++) {
      int x = 0;
      while (x < matrix.getWidth()) {
        if (!matrix.get(x, y)) {
          x++;
          continue;
        }
        int start = x;
        while (x < matrix.getWidth() && matrix.get(x, y)) {
          x++;
        }
        path.append('M')
            .append(start + QUIET_ZONE_MODULES)
            .append(' ')
            .append(y + QUIET_ZONE_MODULES)
            .append('h')
            .append(x - start)
            .append("v1h-")
            .append(x - start)
            .append('z');
      }
    }
    return "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 "
        + size
        + ' '
        + size
        + "\" shape-rendering=\"crispEdges\"><rect width=\"100%\" height=\"100%\""
        + " fill=\"#fff\"/><path fill=\"#000\" d=\""
        + path
        + "\"/></svg>";
  }
}
