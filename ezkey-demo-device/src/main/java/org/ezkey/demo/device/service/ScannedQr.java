/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.demo.device.service;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The text of a sign-in QR, pasted into the Demo Device in place of a scan (#1892). Format: {@code
 * EZKA1|<integrationId>|<code>|<selector>|<authUrl>}; the auth URL is the remainder after the
 * fourth separator. The selector is a secret: it is never logged and {@link #toString()} masks it.
 *
 * @param code the challenge code, 2 to 6 digits, no leading zero
 * @param selector the 22-character selector
 */
public record ScannedQr(int code, String selector) {

  private static final Pattern CODE = Pattern.compile("[1-9][0-9]{1,5}");
  private static final Pattern SELECTOR = Pattern.compile("[A-Za-z0-9_-]{22}");
  private static final Pattern INTEGRATION_ID = Pattern.compile("[0-9]{1,10}");

  /**
   * Parses a pasted QR text.
   *
   * @param text the pasted text, may be {@code null}
   * @return the code and selector, or empty when the text is not a well-formed {@code EZKA1}
   *     payload
   */
  public static Optional<ScannedQr> parse(String text) {
    if (text == null) {
      return Optional.empty();
    }
    String[] parts = text.trim().split("\\|", 5);
    if (parts.length != 5
        || !"EZKA1".equals(parts[0])
        || !INTEGRATION_ID.matcher(parts[1]).matches()
        || !CODE.matcher(parts[2]).matches()
        || !SELECTOR.matcher(parts[3]).matches()
        || parts[4].isBlank()) {
      return Optional.empty();
    }
    return Optional.of(new ScannedQr(Integer.parseInt(parts[2]), parts[3]));
  }

  @Override
  public String toString() {
    return "ScannedQr{code=[PROTECTED], selector=[PROTECTED]}";
  }
}
