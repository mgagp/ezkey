/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Enum: AlertType
 * Description: Catalog of operator-facing alert kinds raised by internal Ezkey producers.
 */

package org.ezkey.alert.domain;

/**
 * Catalog of operator-facing alert kinds raised by internal Ezkey producers.
 *
 * <p>Stored in {@code ezkey_alert.alert_type} as the enum name (VARCHAR). New values are added at
 * the bottom; do not reorder or rename existing values, since persisted rows reference them by
 * name.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @since 2026
 */
public enum AlertType {
  /**
   * Audit chain scheduler detected an undeclared gap before its lookback window. Resolved when a
   * matching {@code GAP_DECLARATION} checkpoint is created.
   */
  AUDIT_CHAIN_GAP_PENDING,

  /**
   * Peripheral APIs detected stalled periodic audit-chain checkpoints relative to configured grace
   * windows (Admin API scheduler appears stalled). Resolved automatically when checkpoints advance
   * again.
   */
  AUDIT_CHAIN_HEARTBEAT_STALE,

  /**
   * Nightly retroactive integrity validation detected checkpoint or per-audit HMAC rupture in the
   * configured window. Resolution flows are owned by {@code I-2026-0005} (B2).
   */
  AUDIT_INTEGRITY_RUPTURE,

  /**
   * A device rejected an authentication attempt after a valid signature. Deduped per enrollment.
   * Payload is the enrollment id only. Resolved manually by an administrator with visibility on the
   * underlying enrollment; there is no automatic resolution.
   */
  AUTH_ATTEMPT_REJECTED,

  /**
   * An enrollment reached its cap of live authentication attempts and a create was refused (409).
   * Deduped per enrollment. Payload is the enrollment id only. Closes itself when resolved by an
   * administrator; there is no automatic resolution.
   */
  AUTH_ATTEMPT_CAP_REACHED,

  /**
   * Monthly partition creation for {@code ezkey_auth_attempt} or {@code ezkey_audit_log} failed.
   * One open alert for the instance. Resolved when a later run creates the horizon.
   */
  PARTITION_CREATION_FAILED,

  /**
   * {@code AuditLogService} absorbed a failed audit write (fail-open): a business operation went on
   * and its audit entry was not stored (#1581). One open alert for the instance. Payload: lost
   * event type, root exception class, and writes absorbed by the replica since its last alert
   * write. Resolved manually by a Global Admin; there is no automatic resolution.
   */
  AUDIT_WRITE_FAILED;

  /**
   * Whether this alert type can be resolved manually by an administrator.
   *
   * @return true when manual resolution is allowed
   */
  public boolean supportsManualResolution() {
    return this == AUTH_ATTEMPT_REJECTED
        || this == AUTH_ATTEMPT_CAP_REACHED
        || this == AUDIT_WRITE_FAILED;
  }
}
