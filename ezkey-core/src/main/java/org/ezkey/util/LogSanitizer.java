/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Helper: LogSanitizer
 * Description: Neutralizes control characters in values written to application logs.
 */

package org.ezkey.util;

/**
 * Shared log-injection hardening helpers.
 *
 * @author Ezkey contributors
 * @since 2026
 */
public final class LogSanitizer {

  private LogSanitizer() {}

  /**
   * Reports whether {@code value} contains a character {@link #sanitizeForLog} would replace.
   *
   * <p>Audit reasons that must be stored as the operator typed them use this predicate to reject
   * the value instead of silently rewriting it (#1788). The scan is by Unicode code point, so a
   * supplementary-plane format character (for example U+E0041) is rejected too.
   *
   * @param value raw value (may be null)
   * @return {@code true} when the value contains a control, separator or format character
   */
  public static boolean containsUnsafe(String value) {
    if (value == null) {
      return false;
    }
    int offset = 0;
    while (offset < value.length()) {
      int codePoint = value.codePointAt(offset);
      if (isUnsafe(codePoint)) {
        return true;
      }
      offset += Character.charCount(codePoint);
    }
    return false;
  }

  /**
   * Neutralizes control characters in values written to logs (log-injection hardening).
   *
   * <p>Every code point for which {@link Character#isISOControl(int)} is true (C0 controls such as
   * CR, LF, TAB and ESC, DEL, and C1 controls such as NEL U+0085) is replaced by {@code '_'}, as
   * are the Unicode LINE SEPARATOR (U+2028) and PARAGRAPH SEPARATOR (U+2029), and every invisible
   * format character ({@link Character#FORMAT}: bidi overrides and isolates U+202A..U+202E and
   * U+2066..U+2069, zero-width characters, BOM, and supplementary tag characters such as U+E0041).
   * This blocks forged log lines, ANSI escape sequences in terminals and bidi display spoofing.
   * Other characters are kept as is.
   *
   * @param value raw value (may be null)
   * @return sanitized value, or null
   */
  public static String sanitizeForLog(String value) {
    if (value == null) {
      return null;
    }
    StringBuilder sanitized = null;
    int offset = 0;
    while (offset < value.length()) {
      int codePoint = value.codePointAt(offset);
      int count = Character.charCount(codePoint);
      if (isUnsafe(codePoint)) {
        if (sanitized == null) {
          sanitized = new StringBuilder(value.length());
          sanitized.append(value, 0, offset);
        }
        sanitized.append('_');
      } else if (sanitized != null) {
        sanitized.appendCodePoint(codePoint);
      }
      offset += count;
    }
    return sanitized == null ? value : sanitized.toString();
  }

  private static boolean isUnsafe(int codePoint) {
    return Character.isISOControl(codePoint)
        || codePoint == 0x2028
        || codePoint == 0x2029
        || Character.getType(codePoint) == Character.FORMAT;
  }
}
