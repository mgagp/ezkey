/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.demo.device.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The text of a sign-in QR, pasted into the Demo Device in place of a scan (#1892). Format: {@code
 * EZKA2|<routeHint>|<code>|<selector>|<authUrl>}; the auth URL is the remainder after the fourth
 * separator. The selector is sensitive: it is never logged and {@link #toString()} masks it.
 *
 * @param code the challenge code, 2 to 6 digits, no leading zero
 * @param hint per-attempt routing hint
 * @param authUrl exact Auth URL emitted by the server
 * @param selector the 22-character selector
 */
public record ScannedQr(int code, String hint, String authUrl, String selector) {

  private static final Pattern CODE = Pattern.compile("[1-9][0-9]{1,5}");
  private static final Pattern SELECTOR = Pattern.compile("[A-Za-z0-9_-]{21}[AQgw]");

  /**
   * Parses a pasted QR text.
   *
   * @param text the pasted text, may be {@code null}
   * @return the code and selector, or empty when the text is not a well-formed {@code EZKA2}
   *     payload
   */
  public static Optional<ScannedQr> parse(String text) {
    if (text == null) {
      return Optional.empty();
    }
    String[] parts = text.trim().split("\\|", 5);
    if (parts.length != 5
        || !"EZKA2".equals(parts[0])
        || !SELECTOR.matcher(parts[1]).matches()
        || !CODE.matcher(parts[2]).matches()
        || !SELECTOR.matcher(parts[3]).matches()
        || parts[4].contains("|")
        || AuthApiUrlValidator.validate(parts[4]) == null) {
      return Optional.empty();
    }
    return Optional.of(new ScannedQr(Integer.parseInt(parts[2]), parts[1], parts[4], parts[3]));
  }

  /**
   * Checks the selected local account before using its private key.
   *
   * @param key enrolled device SPKI in standard Base64
   * @param base trusted Auth URL for that account
   * @return whether this QR routes to that account
   */
  public boolean matches(String key, String base) {
    String normalized = AuthApiUrlValidator.validate(authUrl);
    if (key == null
        || key.isBlank()
        || normalized == null
        || !normalized.equals(AuthApiUrlValidator.validate(base))) {
      return false;
    }
    try {
      MessageDigest sha = MessageDigest.getInstance("SHA-256");
      String hash = HexFormat.of().formatHex(sha.digest(key.getBytes(StandardCharsets.UTF_8)));
      String input = "EZKA2|route|" + hash + "|" + selector + "|" + code + "|" + authUrl;
      byte[] digest = sha.digest(input.getBytes(StandardCharsets.UTF_8));
      return hint.equals(
          Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(digest, 16)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  @Override
  public String toString() {
    return "ScannedQr{code=[PROTECTED], selector=[PROTECTED]}";
  }
}
