/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Exception: HeavyActionBusyException
 * Description: A heavy action is refused because another one holds the heavy-action slot (#791).
 */

package org.ezkey.audit.exception;

import org.ezkey.audit.integrity.IntegrityHeavyCryptoGate;

/**
 * Thrown when a heavy operator action outside Integrity (re-encryption triggers) cannot start
 * because the cross-replica heavy-action slot is held (HTTP 409, type {@code heavy-action-busy},
 * {@code busyHolder}, {@code Retry-After}).
 *
 * <p>Integrity paths keep their own {@link IntegrityAsyncJobBusyException} contract.
 *
 * @since 2026
 */
public class HeavyActionBusyException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Who holds the slot; may be null when it was released between the refusal and the read. */
  private final transient IntegrityHeavyCryptoGate.Holder busyHolder;

  /**
   * Creates the refusal.
   *
   * @param busyHolder current holder (nullable)
   */
  public HeavyActionBusyException(IntegrityHeavyCryptoGate.Holder busyHolder) {
    super(
        "Another heavy action is running"
            + (busyHolder == null ? "" : " (" + busyHolder.name() + ")")
            + "; try again when it ends");
    this.busyHolder = busyHolder;
  }

  /**
   * Who holds the heavy-action slot.
   *
   * @return holder or null
   */
  public IntegrityHeavyCryptoGate.Holder getBusyHolder() {
    return busyHolder;
  }
}
