# Alerts (minimal subsystem)

Ezkey ships a deliberately small, operator-facing alert subsystem in the Admin API. Its goal is to give
Global Admins a single place to see and triage operational signals raised by the platform — without
re-using the immutable audit chain as an alert queue.

## Concepts

- An **alert** represents an instance-level operational signal (for example, an undeclared audit-chain gap).
- Alerts have an **alertType**, a **severity** (`INFO` | `WARNING` | `CRITICAL`), a **status** (`OPEN` | `RESOLVED`),
  a **dedupeKey** (used to deduplicate while open), an opaque JSON **payload** (alert-type-specific),
  an **occurrenceCount**, and timestamps for `createdAt`, `lastSeenAt`, and (when applicable) `resolvedAt`.
- While an alert is `OPEN`, identical conditions **touch** the existing alert (incrementing
  `occurrenceCount` and `lastSeenAt`) instead of creating duplicates.
- Alerts are **auto-resolved** by their natural resolution path. For example, `AUDIT_CHAIN_GAP_PENDING`
  resolves via gap declaration (`POST /api/v1/audit-logs/lifecycle/declare-gap`, reason **`GAP_DECLARED`**),
  and `AUDIT_CHAIN_HEARTBEAT_STALE` resolves automatically when checkpoints advance again (reason **`HEARTBEAT_RESTORED`**).
  `PARTITION_CREATION_FAILED` resolves on the next clean partition run (reason **`PARTITION_HORIZON_RESTORED`**).
- Alert lifecycle actions emit audit log entries (`ALERT_RAISED` on first creation, `ALERT_RESOLVED`
  on resolution) so the audit chain still records what happened — but the alert itself is **not** an
  audit row.
- `ALERT_RAISED` and `ALERT_RESOLVED` rows carry no `tenant_id`, even when a tenant event raised the
  alert (for example `AUTH_ATTEMPT_REJECTED`): alerts are an instance signal for Global Admins, so
  these rows stay out of the Tenant Admin audit view (decision, #1477).

## Storage

Alerts live in `ezkey_alert` (Flyway `V11__alerts_minimal_subsystem.sql`). A partial unique index
`uq_alert_dedupe_key_open` enforces "at most one OPEN alert per `dedupeKey`", which is the contract
that makes "raise or touch" safe under concurrency. A race fallback in `AlertService.raiseOrTouch`
catches `DataIntegrityViolationException` and re-reads the existing OPEN row.

## API

List and detail endpoints require Global Admin (`GLOBAL_ADMIN`). Manual resolution is available to
authenticated admins (`ROLE_ADMIN`) only when the target alert is visible in their scope.

- `GET /api/v1/alerts` — paginated list with optional filters: `status`, `alertType`, `severity`,
  `dedupeKey`, `createdAfter`, `createdBefore`. Default sort: `createdAt,desc`. Default page size: 20.
- `GET /api/v1/alerts/{alertId}` — single alert detail.
- `POST /api/v1/alerts/{alertId}/resolve` — manual resolution for open manual-resolvable alerts
  (`AUTH_ATTEMPT_REJECTED`, `AUTH_ATTEMPT_CAP_REACHED`, `AUDIT_WRITE_FAILED`) with optional body
  `{ "note": "..." }`.
  - `200` when resolved.
  - `404` when not found or not visible to caller.
  - `409` for automatic-resolution types or already-resolved alerts.

The Admin UI exposes both via the **Alerts** page (Global Admin only) at `/alerts` and a detail
view at `/alerts/{alertId}`. The Dashboard **open-alert count banner** (B3) links to `/alerts`.

## Producers

Producers include **automated lifecycle checks** (`AuditChainScheduler`) and **checkpoint heartbeat supervision** (`AuditChainHeartbeatGuardService`):

| Alert type | Raised by | `dedupeKey` | Severity | Typical resolution |
|------------|-----------|-------------|---------|---------------------|
| `AUDIT_CHAIN_GAP_PENDING` | `AuditChainScheduler` detects an undeclared temporal gap (`window_start`/`window_end` holes) spanning completed audit epochs | `"AUDIT_CHAIN_GAP_PENDING:" + anchorCheckpointId` | `WARNING` | Global Admin declares the gap (`POST /api/v1/audit-logs/lifecycle/declare-gap`). Auto-resolution reason `GAP_DECLARED`. |
| `AUDIT_CHAIN_HEARTBEAT_STALE` | `AuditChainHeartbeatGuardService` observes peripheral-ready fail-closing because Admin API checkpoints stalled past grace semantics | Stable singleton **`AUDIT_CHAIN_HEARTBEAT_STALE`** (see [`AuditChainHeartbeatGuardService`](../ezkey-core/src/main/java/org/ezkey/audit/integrity/AuditChainHeartbeatGuardService.java)) | `WARNING` | A fresh advancing checkpoint restores heartbeat; subsystem auto-resolves with reason `HEARTBEAT_RESTORED`. Operators subsequently close **`RECOVERED_PENDING_DECLARATION`** incidents via lifecycle APIs. |
| `AUDIT_INTEGRITY_RUPTURE` | `RetroactiveIntegrityValidationService` (nightly scheduler or an operator `RUN_VALIDATION` async job) detects per-entry HMAC or checkpoint chain rupture | Incident fingerprint via `IntegrityRuptureIncidentFingerprint` (not raw `windowStart` epoch) | `CRITICAL` | Global Admin reconciles via `POST /api/v1/audit-logs/lifecycle/reconcile-integrity-rupture` (reason **`INTEGRITY_RUPTURE_CONCILIATED`**). Blocked while `AUDIT_CHAIN_HEARTBEAT_STALE` is OPEN. |
| `AUTH_ATTEMPT_REJECTED` | Device deny after a valid signature (`AuthAttemptRespondService`, conditional update returns 1 and status becomes `REJECTED`), and a challenge-mismatch `INVALID` (`AuthAttemptTxHelper.markAsInvalid` when the conditional update returns 1). Same dedupe key for both. Raised after the status transaction commits; a failure to record the alert does not roll the status back. Cancel does not raise it: it writes `EXPIRED` only from `PENDING` or `READ`, so a cancelled attempt never carries a counted status. | `AUTH_ATTEMPT_REJECTED:<enrollmentId>` | `WARNING` | Manual (`MANUAL`) via `POST /api/v1/alerts/{alertId}/resolve`. No automatic resolution. Payload is `{"enrollmentId":N}` only. No challenge digits. |
| `AUTH_ATTEMPT_CAP_REACHED` | A create is refused (409) because the enrollment already holds `ezkey.core.auth-attempt.max-live-per-enrollment` live attempts . Raised by the caller of the create after that transaction has ended, with no second connection; written at most once per enrollment per 60 s per replica, so the occurrence count is lower than the number of refusals. Fires for real accounts only, not for admin sign-in decoys | `"AUTH_ATTEMPT_CAP_REACHED:" + enrollmentId` (payload: the enrollment id only) | WARNING | Manual (Global Admin), no automatic resolution |
| `AUDIT_WRITE_FAILED` | `AuditWriteFailureAlert`, called by `AuditLogService.log()` when it absorbs a failed audit write or seal (fail-open: the business operation went on, its audit entry is lost). Upsert in its own transaction, at most once per 60 s per replica, and not tried when the failure is that no database connection could be had (the count carries over); its own failure is logged and absorbed. Cannot be stored when the database is unreachable (the ERROR log is then the only signal) | Stable singleton **`AUDIT_WRITE_FAILED`** | `WARNING` | Manual (Global Admin) via `POST /api/v1/alerts/{alertId}/resolve`, after reading the application log for the cause. No automatic resolution: the next good write would hide the loss (#1581). |
| `PARTITION_CREATION_FAILED` | `PartitionSchedulerService` (Admin API startup and the daily job) could not create or verify the monthly partition horizon for `ezkey_auth_attempt` and `ezkey_audit_log` | Stable singleton **`PARTITION_CREATION_FAILED`** | `CRITICAL` | The next clean run of the same horizon resolves it with reason `PARTITION_HORIZON_RESTORED`. |

`PARTITION_CREATION_FAILED` payload (JSON string): `monthsAhead`, `from`, `to` (`yyyy-MM`), `failedTargets`, `error` (root exception class name only). The last-run row `PARTITION_CREATION` stores the same class name in `last_error_summary`. The dashboard does not show that class name: it reads `partitionHorizon` (`from`, `to`, `monthsAhead`, `failedTargets`, `targets`) parsed from the scope string.

Operator copy for `AUDIT_WRITE_FAILED` (#1581): the detail page replaces the raw payload with the last lost event type, the cause class and the lost count, one paragraph saying that the operation went through without its audit entry (and that integrity checks cannot see a missing entry), and four numbered steps: read the `Audit entry lost (fail-open)` log lines for the window, fix the cause named by the SQLSTATE (`42501` grants, `23514` no monthly table, `08xxx` or a timeout the connection pool or database; `55P03` means the audit insert waited longer than `ezkey.audit.write.lock-timeout` for a row lock held by the calling transaction, #1767), check that new events reach the audit log (link to it), and mark the alert resolved with a note. Reason: closing a manual alert is only honest when the operator has been told what to fix first (#1581). End-to-end proof: walk `ezkey-admin-ui/e2e/walks/audit-write-failed-1581.walk.spec.ts` (EN and FR) and `AuditWriteFailedAlertPostgresTest`.

Operator copy for this alert (#1352):

- C1: the detail page replaces the raw payload with the months, the not-created count, the exception class, and a short guidance paragraph. Reason: an operator should not have to read JSON (#1352). The guidance names only `ezkey_auth_attempt` and `ezkey_audit_log`, and says Ezkey retries at Admin API startup and every day. From the first month with no table, new sign-ins fail (`AuthAttemptService` does not catch the insert) and audit events for that period are not recorded (`AuditLogService` catches the insert and the entry is lost).
- C2: the dashboard row shows “Scope: {from} to {to} (current month + {monthsAhead}) · {failed} of {targets} not created” and “View alert →”. Reason: the stored scope string and `PSQLException` are not an operator surface. The counts come from `partitionHorizon`, not from the alert payload (the payload has no target total) (#1352).
- C3: the list summary is “{from} to {to} · {failedTargets} monthly table(s) not created”. Reason: “partition target” is an implementation word (#1352).
- C4: the closure reason is “Monthly tables created (next run succeeded)”. Reason: the next fully successful run is what resolves the alert. A resolved alert with no admin id shows “Automatic” (#1352).

`AUDIT_WRITE_FAILED` payload (JSON string): `eventType` (type of the last lost entry), `error` (root exception class name only), `absorbed` (writes this replica absorbed since its previous stored alert write, this one included). No event details, ids or message text. Each touch replaces the payload, so the alert keeps only the latest window: the occurrence count counts alert writes, not lost entries, and the total of lost entries is the number of `Audit entry lost` ERROR lines in the application logs.

`AUDIT_CHAIN_GAP_PENDING` payload (JSON string): `anchorCheckpointId`, `gapStart`, `estimatedGapEnd`, `estimatedGapMinutes`, `message`.

`AUDIT_CHAIN_HEARTBEAT_STALE` payload (JSON string): `phase`, `anchorCheckpointId`, `latestWindowEnd`.

`AUDIT_INTEGRITY_RUPTURE` payload (JSON string): `windowStart`, `windowEnd`, `chainStatus`, `violationCount`, `entryHmacViolationCount`, `failBoundary`, `resumeBoundary`, `message`, plus structured `entryViolations` and `chainViolations` objects. Each list object has `items`, `totalCount`, `returnedCount`, and `truncated` (alert caps: 25 entry / 10 chain per TB B2.5).

`NIGHTLY_INTEGRITY_VALIDATION_COMPLETED` audit `event_details` includes the same structured list shape with tighter caps (10 entry / 5 chain) for compliance traceability.

`AuditLifecycleService.declareGap` resolves matching `AUDIT_CHAIN_GAP_PENDING` alerts by anchor dedupe key when a gap is formally declared.

`AuditLifecycleService.reconcileIntegrityRupture` resolves matching `AUDIT_INTEGRITY_RUPTURE` alerts by dedupe key when a `MANIPULATION_CONCILIATION` checkpoint is signed into the chain.

**C8-6 classifier:** when the only chain finding in the nightly window is undeclared gaps and an OPEN
`AUDIT_CHAIN_HEARTBEAT_STALE` alert already explains the outage, B1 defers raising
`AUDIT_INTEGRITY_RUPTURE` for that window.

## Adding a new alert type

1. Add a value to `org.ezkey.alert.domain.AlertType`.
2. Pick a stable `dedupeKey` shape (`"<TYPE>:<naturalId>"` is the convention).
3. From the producer site, call `alertService.raiseOrTouch(type, severity, dedupeKey, payloadJson)`.
4. Wire the resolution path: when the underlying condition is addressed, call
   `alertService.resolveByDedupeKey(dedupeKey, reason, adminId)`.
5. (Admin UI) Add a translation under `alerts:type.<TYPE>` and, if the payload deserves a structured
   view, extend the alert detail page with a typed renderer (see the `AUDIT_CHAIN_GAP_PENDING`
   renderer for a template).

## Why a dedicated alert table

The audit chain is an append-only, integrity-protected log of past events. Operator signals like
"an undeclared gap is currently pending" are mutable, deduplicated, and resolvable — semantics that
do not fit an immutable chain. Keeping alerts in their own table also lets the Admin UI offer a
direct "what needs my attention right now" view without mixing it with the historical audit feed.
