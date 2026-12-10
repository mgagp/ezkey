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
   * Neutralizes control characters in values written to logs (log-injection hardening).
   *
   * <p>Every character for which {@link Character#isISOControl(char)} is true (C0 controls such as
   * CR, LF, TAB and ESC, DEL, and C1 controls such as NEL U+0085) is replaced by {@code '_'}, as
   * are the Unicode LINE SEPARATOR (U+2028) and PARAGRAPH SEPARATOR (U+2029), and every invisible
   * format character ({@link Character#FORMAT}: bidi overrides and isolates U+202A..U+202E and
   * U+2066..U+2069, zero-width characters, BOM). This blocks forged log lines, ANSI escape
   * sequences in terminals and bidi display spoofing. Other characters are kept as is.
   *
   * @param value raw value (may be null)
   * @return sanitized value, or null
   */
  /**
   * Reports whether {@code value} contains a character {@link #sanitizeForLog} would replace.
   *
   * <p>Audit reasons that must be stored as the operator typed them use this predicate to reject
   * the value instead of silently rewriting it (#1788).
   *
   * @param value raw value (may be null)
   * @return {@code true} when the value contains a control, separator or format character
   */
  public static boolean containsUnsafe(String value) {
    if (value == null) {
      return false;
    }
    for (int i = 0; i < value.length(); i++) {
      if (isUnsafe(value.charAt(i))) {
        return true;
      }
    }
    return false;
  }

  public static String sanitizeForLog(String value) {
    if (value == null) {
      return null;
    }
    StringBuilder sanitized = null;
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (isUnsafe(c)) {
        if (sanitized == null) {
          sanitized = new StringBuilder(value);
        }
        sanitized.setCharAt(i, '_');
      }
    }
    return sanitized == null ? value : sanitized.toString();
  }

  private static boolean isUnsafe(char c) {
    return Character.isISOControl(c)
        || c == '\u2028'
        || c == '\u2029'
        || Character.getType(c) == Character.FORMAT;
  }
}
