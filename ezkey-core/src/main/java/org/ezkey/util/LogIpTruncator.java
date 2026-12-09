/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Helper: LogIpTruncator
 * Description: Truncates client IP addresses before they are written to application logs.
 */

package org.ezkey.util;

import inet.ipaddr.IPAddress;
import inet.ipaddr.IPAddressString;
import inet.ipaddr.IPAddressStringParameters;

/**
 * Truncates client IP addresses for application logs (#1722): a log line never carries a full
 * client IP. Not for the audit log, rate-limit keys, or any stored or returned value; those keep
 * the full address.
 *
 * @author Ezkey contributors
 * @since 2026
 */
public final class LogIpTruncator {

  private static final String UNKNOWN = "unknown";
  private static final String INVALID = "invalid";

  private static final int IPV4_PREFIX = 24;
  private static final int IPV6_PREFIX = 48;

  /** A 6to4 address ({@code 2002::/16}) carries its IPv4 in bits 16-47: 16 + 24. */
  private static final int SIX_TO_FOUR_PREFIX = 40;

  private static final int SIX_TO_FOUR_FIRST_SEGMENT = 0x2002;

  /** Single IP literals only: no hostnames, prefixes, wildcards or inet_aton shorthands. */
  private static final IPAddressStringParameters LITERAL_ONLY = literalOnly();

  private LogIpTruncator() {}

  /**
   * Returns the network of a client IP in a form that is safe to log.
   *
   * <p>IPv4 is truncated to /24 and IPv6 to /48. IPv4-mapped IPv6 is treated as IPv4, a zone id is
   * dropped, and 6to4 is truncated to /40 so the embedded IPv4 is not readable past its /24. The
   * input is never echoed: anything that is not a single IP literal yields {@code invalid}. Parsing
   * does no DNS lookup.
   *
   * @param clientIp client IP literal (may be null)
   * @return truncated network such as {@code 203.0.113.0/24}, {@code unknown} for null or blank, or
   *     {@code invalid}
   */
  public static String truncateForLog(String clientIp) {
    if (clientIp == null || clientIp.isBlank()) {
      return UNKNOWN;
    }
    String literal = clientIp.trim();
    int zone = literal.indexOf('%');
    if (zone >= 0) {
      literal = literal.substring(0, zone);
    }
    IPAddressString parsed = new IPAddressString(literal, LITERAL_ONLY);
    IPAddress address = parsed.isIPAddress() ? parsed.getAddress() : null;
    if (address == null || address.isMultiple() || address.isPrefixed()) {
      return INVALID;
    }
    if (address.isIPv6() && address.toIPv6().isIPv4Mapped()) {
      address = address.toIPv6().toIPv4();
    }
    int prefix = IPV4_PREFIX;
    if (address.isIPv6()) {
      prefix =
          address.getSegment(0).getSegmentValue() == SIX_TO_FOUR_FIRST_SEGMENT
              ? SIX_TO_FOUR_PREFIX
              : IPV6_PREFIX;
    }
    // The result is built from the parsed address; sanitizeForLog is the CodeQL log barrier.
    return LogSanitizer.sanitizeForLog(address.toPrefixBlock(prefix).toCanonicalString());
  }

  private static IPAddressStringParameters literalOnly() {
    IPAddressStringParameters.Builder builder = new IPAddressStringParameters.Builder();
    builder
        .allowEmpty(false)
        .allowAll(false)
        .allowPrefix(false)
        .allowMask(false)
        .allowPrefixOnly(false)
        .allowSingleSegment(false)
        .allow_inet_aton(false);
    builder
        .getIPv4AddressParametersBuilder()
        .allow_inet_aton(false)
        .allow_inet_aton_hex(false)
        .allow_inet_aton_octal(false)
        .allow_inet_aton_joined_segments(false);
    builder
        .getIPv6AddressParametersBuilder()
        .allowZone(false)
        .allowEmptyZone(false)
        .allow_mixed_inet_aton(false);
    return builder.toParams();
  }
}
