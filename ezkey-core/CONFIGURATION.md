# Configuration Reference — ezkey-core

Ezkey-core is the shared library depended upon by all API modules. It defines **8 groups** of
`@ConfigurationProperties` classes covering encryption, audit integrity, authentication, and
instance metadata. Applications that depend on ezkey-core declare these properties in their own
`application*.properties` files.

---

## Quick Overview

| Property | Docker env var | Default | Obligation |
|---|---|---|---|
| `ezkey.encryption.master-key-file` | — | *(null)* | **requis** (always; startup fails without it, #942) |
| `ezkey.encryption.keyset-file` | — | *(null)* | unused at runtime (ADR-0016); retained for config compatibility only |
| `ezkey.encryption.algorithm` | — | `AES256_GCM` | optionnel |
| `ezkey.encryption.keyset.storage-mode` | — | `DATABASE` | optionnel (DATABASE only) |
| `ezkey.encryption.keyset.version-check-interval` | — | `PT5S` | optionnel (clamped ≤ 5 s) |
| `ezkey.encryption.keyset.writer` | `EZKEY_ENCRYPTION_KEYSET_WRITER` | `false` | **true [admin]** |
| `ezkey.encryption.keyset.bootstrap-wait` | `EZKEY_ENCRYPTION_KEYSET_BOOTSTRAP_WAIT` | `PT90S` | optionnel |
| `ezkey.audit.integrity.enabled` | — | `true` | optionnel |
| `ezkey.audit.integrity.required` | `EZKEY_AUDIT_INTEGRITY_REQUIRED` | `false` | optionnel [prod] / **true [docker]** |
| `ezkey.audit.integrity.hmac-key-file` | — | *(null)* | requis [docker] |
| `ezkey.audit.integrity.instance-id` | `EZKEY_INSTANCE_ID` | *(null)* | optionnel |
| `ezkey.audit.chain.enabled` | — | `true` | optionnel |
| `ezkey.audit.write.lock-timeout` | — | `PT2S` | optionnel |
| `ezkey.audit.archive.auto-seal.enabled` | — | `true` | optionnel |
| `ezkey.audit.archive.external-archival-enabled` | — | `false` | optionnel |
| `ezkey.audit.archive.retention-period` | — | `P12M` | optionnel |
| `ezkey.audit.archive.seal-delay` | — | `P0D` | optionnel |
| `ezkey.audit.archive.purge-delay` | — | `P30D` | optionnel |
| `ezkey.audit.archive.purge.enabled` | — | `true` | optionnel |
| `ezkey.audit.archive.purge.cron` | — | `0 0 2 * * ?` | optionnel |
| `ezkey.organization.name` | `EZKEY_ORGANIZATION_NAME` | `Ezkey System` | optionnel |
| `ezkey.organization.description` | `EZKEY_ORGANIZATION_DESCRIPTION` | `Ezkey MFA instance for your organization` | optionnel |
| `ezkey.organization.about-url` | `EZKEY_ORGANIZATION_ABOUT_URL` | *(null)* | optionnel |
| `ezkey.qr.auth-base-url` | `EZKEY_QR_AUTH_BASE_URL` | *(null)* | requis [docker] |
| `ezkey.build.revision` | `EZKEY_BUILD_REVISION` | *(empty)* | optionnel (set by the image; release JARs carry it in build-info) |
| `ezkey.enrollment.pending-expiration-days` | — | `7` | optionnel |
| `ezkey.database.partition.scheduler.enabled` | — | `true` | optionnel |
| `ezkey.database.partition.scheduler.cron` | — | `0 0 1 * * ?` | optionnel |
| `ezkey.database.partition.scheduler.months-ahead` | — | `3` | optionnel |
| `ezkey.database.partition.scheduler.startup-enabled` | — | `true` | optionnel |
| `ezkey.core.crypto.rsa-key-size` | — | `2048` | optionnel |
| `ezkey.core.auth-attempt.challenge-digits` | — | `2` | optionnel |
| `ezkey.core.auth-attempt.ttl-seconds` | — | `120` | optionnel |
| `ezkey.core.auth-attempt.max-live-per-enrollment` | — | `3` | optionnel |
| `ezkey.core.auth-attempt.cooldown-threshold` | — | `3` | optionnel |
| `ezkey.core.auth-attempt.cooldown-window-seconds` | — | `600` | optionnel |
| `ezkey.core.auth-attempt.cooldown-duration-seconds` | — | `300` | optionnel |

---

## Properties by Functional Group

### HTTP request budget (`ezkey.http.*`)

**Description:** the longest any request to the Admin, Authentication or Integration API may take,
and the size of the long-poll wait slices. One value for the three APIs. Canon, invariant with the
proxy and Cloudflare, and the adopter-without-Cloudflare note: [`docs/REQUEST_BUDGET.md`](../docs/REQUEST_BUDGET.md).

**Defined in:** `HttpRequestBudgetProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.http.request-budget-seconds` (`EZKEY_HTTP_REQUEST_BUDGET_SECONDS`) | `int` | `90` | optionnel | Request budget in seconds, 20 to 3600. Wait slices are budget minus 10 s (80 s). Keep the reverse proxy response header timeout above it (reference Caddy: 95 s); at 95 or more a startup warning is logged. Replaces the orphan `ezkey.admin.auth.passwordless.wait-timeout`, which no code read. |

---

### Core Crypto & Auth Attempt (`ezkey.core.*`)

**Description:** cryptographic algorithm parameters for RSA key pairs and signature verification,
plus authentication attempt challenge configuration.

**Defined in:** `EzkeyCoreProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.core.crypto.rsa-key-size` | `int` | `2048` | optionnel | RSA key size in bits. Minimum 2048. |
| `ezkey.core.crypto.rsa-algorithm` | `String` | `RSA` | optionnel | Algorithm name for key generation. |
| `ezkey.core.crypto.signature-algorithm` | `String` | `SHA256withRSA` | optionnel | Digital signature algorithm. |
| `ezkey.core.crypto.minimum-key-size` | `int` | `2048` | optionnel | Minimum RSA key size for validation; keys smaller than this are rejected. |
| `ezkey.core.auth-attempt.challenge-digits` | `int` | `2` | optionnel | Number of digits in the challenge code (range 2–6; the phone's free-length entry starts at 2). |
| `ezkey.core.auth-attempt.ttl-seconds` | `int` | `120` | optionnel | Default auth attempt TTL when Integration create omits `ttlSeconds` (Bean Validation range **30–600**). **Applied** create TTL is always `min(request\|default, **120**)` (#895 Patrick M2). At startup a configured default **> 120** is clamped to **120** with a WARN. Per-request `ttlSeconds`: min **15**, hard clamp **120**; non-integer JSON rejected. |
| `ezkey.core.auth-attempt.max-live-per-enrollment` | `int` | `3` | optionnel | Maximum live (`PENDING` or `READ`) attempts per enrollment, 1 to 10. Attempts coexist with distinct codes; a create beyond the cap answers 409 with `Retry-After` and raises the `AUTH_ATTEMPT_CAP_REACHED` alert. The Admin API login decoy applies the same cap. |
| `ezkey.core.auth-attempt.cooldown-threshold` | `int` | `3` | optionnel | Device-signed REJECTED or INVALID attempts inside the window that suspend further creates for that enrollment, on every integration. `0` disables the cooldown. Derived from existing attempt rows; no extra counter (#992). EXPIRED is not counted. Cancellation writes EXPIRED only from PENDING or READ, so they do not arm the cooldown. |
| `ezkey.core.auth-attempt.cooldown-window-seconds` | `int` | `600` | optionnel | Counting window (10 minutes) on attempt `createdAt` of the counted statuses only (`REJECTED` and `INVALID`). Scheduler-written `EXPIRED` is not in that set. |
| `ezkey.core.auth-attempt.cooldown-duration-seconds` | `int` | `300` | optionnel | Suspension length after a crossing (5 minutes). It expires on its own. |

**Exemple minimal :**

```properties
# All defaults are production-viable; override only if necessary.
ezkey.core.auth-attempt.challenge-digits=2
ezkey.core.auth-attempt.ttl-seconds=120
ezkey.core.auth-attempt.cooldown-threshold=3
ezkey.core.auth-attempt.cooldown-window-seconds=600
ezkey.core.auth-attempt.cooldown-duration-seconds=300
```

---

### Encryption at Rest (`ezkey.encryption.*`)

**Description:** controls Tink-based AES-256-GCM encryption applied to sensitive fields
(challenge codes, auth attempt payloads). Includes key rotation and re-encryption batch jobs.
Rotation and re-encryption jobs run **only in Admin API**; Auth API and Integration API set
`rotation.enabled=false` and `reencryption.enabled=false`.

**Concurrency model:** `TinkKeyManager` uses a read/write lock and a throttled async keyset
version check so encrypt/decrypt does not serialize on DB sync. See
[ADR-0008](../product-docs/global/architecture-decisions.md#adr-0008-tink-keyset-sync-concurrent-read-path)
(SEC-009). Envelope shape in the DB row:
[ADR-0011](../product-docs/global/architecture-decisions.md#adr-0011-tink-native-database-keyset-envelope).
Admin-only materialization of the blob and of `ezkey_encryption_key` metadata:
[ADR-0012](../product-docs/global/architecture-decisions.md#adr-0012-admin-owned-keyset-materialization).

**HA keyset sync (operator summary):** `storage-mode=DATABASE` only (ADR-0016). `ezkey_keyset_blob`
is the sole runtime source of truth across Admin/Auth/Integration (and lab crypto-api). On introduce,
a new key stays `PENDING` for `rotation.sync-window-seconds` before promotion to `PRIMARY`, giving
instances time to reload the updated keyset (async check ≤ 5 s in ADR-0008 / ADR-0016) while encrypt
still uses the previous primary. The check runs only on an encrypt or decrypt call: a node with no
crypto traffic reloads on its next call, and that call still uses the keyset it had (#1551).
Re-encryption reloads synchronously before it names a batch's target key (#1431); Tink can decrypt with older ENABLED keys throughout. The shared
`encryption-secrets` volume holds **`master.key` and `audit-hmac.key` only** — not keyset-file
authority.

**crypto-api (local clean-start lab only):** `DATABASE`, `writer=false`, read-only DataSource with
SELECT-only DB role on `ezkey_keyset_blob`. AEAD recovery reloads the blob. Not deployed on
Lightsail / ezkey.online. See ADR-0016 and design pack §2.5.

**Windows native checklist** (`application-windows.properties`):

| Property | Admin | Auth |
|----------|-------|------|
| `ezkey.encryption.keyset.storage-mode` | `DATABASE` | `DATABASE` |
| `ezkey.encryption.keyset.writer` | `true` | `false` |
| `ezkey.encryption.keyset.degraded-mode-enabled` | `false` | `false` |

**Defined in:** `TinkProperties`

#### Core

**At-rest encryption is always on (#942).** There is no `ezkey.encryption.enabled` or
`ezkey.encryption.required` switch any more: every API fails startup when Tink cannot initialize
(missing master key, keyset blob not loadable or not published in time), and reads or writes of
at-rest fields fail closed (`AtRestEncryptionAccess`). Setting either former property (or
`EZKEY_ENCRYPTION_REQUIRED`) to `false` stops startup with a binding error naming #942; `true` is
accepted and ignored. Migration and plaintext detection:
[`SECURITY_POSTURE.md`](../docs/SECURITY_POSTURE.md#at-rest-encryption-always-on-942).

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.encryption.master-key-file` | `String` | *(null)* | **requis** | Path to the Base64-encoded 256-bit master key file (e.g. `/etc/ezkey/secrets/master.key`). |
| `ezkey.encryption.keyset-file` | `String` | *(null)* | unused at runtime | Legacy path property; API processes do not read/write a keyset file after ADR-0016. |
| `ezkey.encryption.algorithm` | `String` | `AES256_GCM` | optionnel | AEAD algorithm. Accepted values: `AES256_GCM`, `CHACHA20_POLY1305`. |

#### Keyset Storage (`ezkey.encryption.keyset.*`)

`ezkey_keyset_blob.keyset_data` stores Tink's encrypted-keyset JSON envelope. The key material
remains encrypted by the configured master key; Tink envelope metadata such as key IDs (**kids**)
and primary-key status may remain visible and is treated as non-secret operational metadata.

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.encryption.keyset.storage-mode` | `StorageMode` | `DATABASE` | optionnel | **DATABASE only** after ADR-0016 (`FILE` / `HYBRID` removed). |
| `ezkey.encryption.keyset.writer` | `boolean` | `false` | **requis [admin]** | When `true`, this process may upsert `ezkey_keyset_blob` and `ezkey_encryption_key` metadata. Admin API sets `true`. Auth/Integration/crypto-api keep `false` (ADR-0012). Do not reuse `rotation.enabled`. |
| `ezkey.encryption.keyset.bootstrap-wait` | `Duration` | `PT90S` | optionnel | How long a non-writer waits for `ezkey_keyset_blob` on boot before fail-closed (`required=true`). |
| `ezkey.encryption.keyset.bootstrap-poll-interval` | `Duration` | `PT1S` | optionnel | Sleep between blob polls during `bootstrap-wait`. Tests may use a millisecond interval. |
| `ezkey.encryption.keyset.version-check-interval` | `Duration` | `PT5S` | optionnel | Async DB version-check tick. Hard upper bound **5 s** (clamped). An encrypt after a longer quiet period runs the check first and waits up to 2 s (#1551). |
| `ezkey.encryption.keyset.degraded-mode-enabled` | `boolean` | `false` | optionnel | When true, a decryption failure triggers a DB reload path; decrypt itself remains fail-closed (never returns ciphertext as plaintext). |
| `ezkey.encryption.keyset.max-reload-retries` | `int` | `1` | optionnel | Maximum keyset reload attempts on decryption failure. |

#### Key Rotation (`ezkey.encryption.rotation.*`)

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.encryption.rotation.enabled` | `boolean` | `true` | optionnel | Enable scheduled key rotation **and** `KEY_PROMOTION`. When `false`, encryption/Tink may stay on while promotion idles (base runtime). Disable in Auth API and Integration API. |
| `ezkey.encryption.rotation.schedule` | `String` | `0 0 2 * * ?` | optionnel | Cron schedule for rotation checks (daily at 2 AM by default). |
| `ezkey.encryption.rotation.max-key-age-days` | `int` | `90` | optionnel | Maximum primary key age in days before automatic rotation. |
| `ezkey.encryption.rotation.backup-before-rotation` | `boolean` | `true` | optionnel | Create a keyset backup before each rotation for rollback capability. |
| `ezkey.encryption.rotation.backup-retention-days` | `int` | `365` | optionnel | Backup retention period in days. |
| `ezkey.encryption.rotation.min-keys-in-keyset` | `int` | `2` | optionnel | Minimum number of keys to keep for decryption (old ciphertext decryptability). |
| `ezkey.encryption.rotation.max-keys-in-keyset` | `int` | `5` | optionnel | Maximum keys before cleanup. |
| `ezkey.encryption.rotation.auto-disable-days` | `int` | `180` | optionnel | Days after which old keys are automatically disabled, once drained and once no ciphertext still names them (#1551). |
| `ezkey.encryption.rotation.sync-window-seconds` | `int` | `30` | optionnel | Seconds a new key stays `PENDING` before promotion to `PRIMARY` (allows HA instance synchronization). |
| `ezkey.encryption.rotation.promotion-check-interval-seconds` | `int` | `5` | optionnel | Interval in seconds between checks for `PENDING` keys ready for promotion. |

#### Re-encryption (`ezkey.encryption.reencryption.*`)

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.encryption.reencryption.enabled` | `boolean` | `true` | optionnel | Enable scheduled re-encryption batch processing. Disable in Auth API and Integration API. |
| `ezkey.encryption.reencryption.schedule` | `String` | `0 0 3 * * ?` | optionnel | Cron schedule (daily at 3 AM, after rotation). |
| `ezkey.encryption.reencryption.batch-size` | `int` | `500` | optionnel | Records per batch. |
| `ezkey.encryption.reencryption.throttle-ms` | `int` | `100` | optionnel | Delay in milliseconds between batches (prevents DB overload). |
| `ezkey.encryption.reencryption.max-batches-per-run` | `int` | `100` | optionnel | Maximum batches processed per scheduled execution. |
| `ezkey.encryption.reencryption.max-duration-minutes` | `int` | `60` | optionnel | Maximum wall-clock duration per execution in minutes. At most 180 when re-encryption is enabled: startup fails above it (scheduler lock `PT4H` minus one hour, #1431). |
| `ezkey.encryption.reencryption.auto-retry-failed` | `boolean` | `true` | optionnel | Automatically retry failed batches. |
| `ezkey.encryption.reencryption.parallel-batch-workers` | `int` | `1` (Java) / Admin config **`4`** | optionnel | Parallel workers for distinct batches. Pair with `auth-attempt-shard-count` (`workers >= shards`). Enrollment is table-mutex serialized; auth-attempt shards run concurrently when sharding is on. |
| `ezkey.encryption.reencryption.parallel-batch-queue-capacity` | `int` | `100` | optionnel | Queue capacity for the parallel executor (back-pressure). |
| `ezkey.encryption.reencryption.temporal-batch-sizing-enabled` | `boolean` | `false` | optionnel | When true, the first fetch uses `recent-data-chunk-size`; subsequent slices use `stale-data-chunk-size`. |
| `ezkey.encryption.reencryption.recent-data-chunk-size` | `int` | `250` | optionnel | Chunk size for the first slice (leading edge). |
| `ezkey.encryption.reencryption.stale-data-chunk-size` | `int` | `1000` | optionnel | Chunk size after the cursor has advanced (resume). |
| `ezkey.encryption.reencryption.auth-attempt-shard-count` | `int` | `1` (Java) / Admin config **`4`** | optionnel | Configured ceiling for `ezkey_auth_attempt` shards (`mod(auth_attempt_id, N)`). `1` = off. Creation uses `N = min(configured, totalRecords)` and skips empty residue classes (or falls back to one non-sharded batch). Typical Admin pairing **4/4**; upper ops band **8**. See `docs/REENCRYPTION_OPERATIONS.md` §9. |

**Exemple Docker minimal :**

```properties
ezkey.encryption.master-key-file=/etc/ezkey/secrets/master.key
ezkey.encryption.algorithm=AES256_GCM
ezkey.encryption.keyset.storage-mode=DATABASE
ezkey.encryption.keyset.writer=true
```

---

### Audit Log Integrity (`ezkey.audit.integrity.*`)

**Description:** per-entry HMAC-SHA256 signing of audit log records. Provides tamper-evidence for
identifiable operator identity. The HMAC key is intentionally separate from the Tink master key (separation of
concerns: integrity vs. confidentiality).

**Defined in:** `AuditHmacProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.audit.integrity.enabled` | `boolean` | `true` | optionnel | Enable/disable HMAC signing of audit entries. Disable only in development. |
| `ezkey.audit.integrity.required` | `boolean` | `false` | optionnel [prod] / **requis [docker]** | When `true`, fail startup if integrity is enabled but HMAC signing is not active (SEC-008). Docker profile sets `true`. |
| `ezkey.audit.integrity.hmac-key-file` | `String` | *(null)* | requis [docker] | Path to the Base64-encoded 256-bit HMAC key file (e.g. `/etc/ezkey/secrets/audit-hmac.key`). Admin API also derives its login decoy key from it (HKDF, own label) when `ezkey.security.admin.login-decoy-key` is empty (#1586 R8): replacing this file then also changes the decoy key, and decoys issued before the change answer `401` instead of waiting, once, for at most one auth-attempt TTL. Replace it on every replica together. |
| `ezkey.audit.write.lock-timeout` | `Duration` | `PT2S` | optionnel | Longest wait for a row lock, per statement, inside the audit write (PostgreSQL `lock_timeout`, local to its transaction); 1 ms to 2147483647 ms. On expiry the entry is lost like any absorbed failure (fail-open, SQLSTATE `55P03`, alert `AUDIT_WRITE_FAILED`, #1767). |
| `ezkey.audit.integrity.instance-id` | `String` | *(null)* | optionnel | Instance identifier for HA tracking (e.g. `admin-api-1`). Set from `EZKEY_INSTANCE_ID` env var. |

**Exemple Docker minimal :**

```properties
ezkey.audit.integrity.enabled=true
ezkey.audit.integrity.required=true
ezkey.audit.integrity.hmac-key-file=/etc/ezkey/secrets/audit-hmac.key
ezkey.audit.integrity.instance-id=${EZKEY_INSTANCE_ID:admin-api}
```

---

### Audit Log Chain (`ezkey.audit.chain.*`)

**Description:** periodic chain checkpoints linking consecutive time windows. Detects row
insertions, deletions, and reordering between checkpoints. Chain jobs run **only in Admin API**.
Auth API and Integration API set `ezkey.audit.chain.enabled=false`.

**Defined in:** `AuditChainProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.audit.chain.enabled` | `boolean` | `true` | optionnel | Enable/disable chain checkpoint job. Set to `false` in Auth API and Integration API. |
| `ezkey.audit.chain.window-minutes` | `int` | `5` | optionnel | Time window size in minutes for each checkpoint. |
| `ezkey.audit.chain.lookback-minutes` | `int` | `60` | optionnel | Lookback window in minutes for catch-up after restarts. **Bounds:** 15–480 (validated at bind time). |
| `ezkey.audit.chain.cron` | `String` | `1 */5 * * * ?` | optionnel | Quartz-style cron controlling how often **`AuditChainScheduler`** attempts catch-up checkpoints (runs **only when** `enabled=true`; run just after the window boundary so a second-zero tick cannot seal an incomplete window or defer it by a full cycle; Admin API Docker profile sets this explicitly — see [`docs/AUDIT_LOG_INTEGRITY.md`](../docs/AUDIT_LOG_INTEGRITY.md)). |

**Derived peripheral timing reminder:** Auth API / Integration APIs compute earliest peripheral HTTP fail-close time as **`latest.window_end + grace_windows × window_minutes − stop_before_next_window`** (see **`ezkey.audit.chain.heartbeat.*`** plus [`docs/AUDIT_LOG_INTEGRITY.md`](../docs/AUDIT_LOG_INTEGRITY.md)). Keeping **`window-minutes`** identical everywhere guards against configuration-driven false positives.

**Multi-instance coherence (Admin API vs peripheral APIs)**

- Only **Admin API** runs the checkpoint scheduler (`ezkey.audit.chain.enabled=true`). Auth API and Integration API set `enabled=false` but still bind `AuditChainProperties`.
- **`ezkey.audit.chain.window-minutes` must match Admin API** on every JVM that evaluates peripheral heartbeat supervision (`AuditChainHeartbeatGuardService` compares wall-clock time to `latest.window_end` using `AuditChainProperties#getWindowMinutes()`). Relying on the Java default (`5`) without an explicit property is fragile — Docker profiles pin the same numeric value on Admin API, Auth API, and Integration API.
- Changing **`ezkey.audit.chain.heartbeat.grace-windows`** or **`stop-before-next-window`** affects fail-closed timing relative to those windows; tune deliberately and keep heartbeat-related settings aligned across Auth API, Integration API, and Admin API (including `docker-test`, which relaxes rate limits but keeps heartbeat semantics).

### Peripheral heartbeat (`ezkey.audit.chain.heartbeat.*`)

**Description:** Latest checkpoint acts as Admin API heartbeat for Auth API and Integration API supervision.
Fails closed on selected peripheral routes when checkpoints appear stalled beyond grace thresholds.
Grace durations are expressed as multiples of **`ezkey.audit.chain.window-minutes`** — keep that value aligned with Admin API (see **Multi-instance coherence** above).

**Defined in:** `AuditChainHeartbeatProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.audit.chain.heartbeat.enabled` | `boolean` | `true` | optionnel | Master toggle for **`AuditChainHeartbeatGuardService`** (when `false`, evaluation short-circuits to OK and MVC interceptors no-op — incidents/alerts likewise silent). |
| `ezkey.audit.chain.heartbeat.required` | `boolean` | `true` | optionnel | When `false`, peripherals never HTTP-block — local troubleshooting only (not for shared stacks). |
| `ezkey.audit.chain.heartbeat.grace-windows` | `int` | `2` | optionnel | Checkpoint-window multiples after `latest.window_end` forming outer supervision boundary. |
| `ezkey.audit.chain.heartbeat.stop-before-next-window` | `Duration` | `PT1M` | optionnel | Safety buffer subtracted before fail-closed threshold. |
| `ezkey.audit.chain.heartbeat.cache-ttl` | `Duration` | `PT5S` | optionnel | Cached evaluation TTL to reduce DB reads per request. |
| `ezkey.audit.chain.heartbeat.bootstrap-grace` | `Duration` | `PT10M` | optionnel | Startup tolerance before checkpoints exist (clean install). |
| `ezkey.audit.chain.heartbeat.admin-evaluate-scheduler-enabled` | `boolean` | `true` | optionnel | Admin API scheduler ping (`@Scheduled`) — keeps incidents/alerts fresh without peripheral traffic. |
| `ezkey.audit.chain.heartbeat.admin-evaluate-fixed-delay-ms` | `long` | `30000` | optionnel | Delay between Admin heartbeat evaluations (milliseconds). |

---

### Nightly retroactive integrity validation (`ezkey.audit.integrity.nightly.*`)

**Description:** Scheduled batch that retroactively validates per-entry HMAC integrity and checkpoint
chain continuity over a completed window (default 24 h). Raises `AUDIT_INTEGRITY_RUPTURE` on anomaly;
updates `ezkey_scheduled_job_last_run` for operator visibility (Wave B B1).

**Defined in:** `NightlyIntegrityProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.audit.integrity.nightly.enabled` | `boolean` | `true` | optionnel | Enable/disable nightly batch. Set `false` in native/Windows dev profiles without HMAC. |
| `ezkey.audit.integrity.nightly.cron` | `String` | `0 0 2 * * ?` | optionnel | Quartz cron for nightly run (default 02:00 UTC). Prefer a small margin after the hour (e.g. `0 2 2 * * ?`) if operators want extra headroom vs chain attach at second 1 of each 5-minute tick. |
| `ezkey.audit.integrity.nightly.window-hours` | `int` | `24` | optionnel | Retroactive validation window length in hours. |

**Window alignment:** The scheduled batch rounds `windowEnd` down to the audit-chain checkpoint grid
(same `ezkey.audit.chain.window-minutes`, default 5) before validating — see ADR-0009. Do not pass
raw wall-clock `now()` with sub-second precision into chain range queries.

**Registry:** successful runs update `NIGHTLY_INTEGRITY_VALIDATION` in `ezkey_scheduled_job_last_run`.
Batch infrastructure failures record `FAILED` on the registry row only (C9 — no “batch did not run” alert).

`enabled=false` idles the **scheduler** and fail-closes async `POST …/integrity/jobs` with type `RUN_VALIDATION` with HTTP 409 (`integrity-validation-disabled`). HMAC-inactive remains a 200 skipped result when the flag is on. Gate on this flag, not on the product runtime profile name.

---

### Integrity async operator jobs (`ezkey.audit.integrity.async-job.*`)

**Description:** Single global slot for long Integrity Admin UI/API operations (chain range verify,
entry HMAC range verify, run validation). DB-backed (`ezkey_integrity_async_job`); distinct from
`ezkey_scheduled_job_last_run`. Occupied slot → HTTP 409. TTL expiry without heartbeat → EXPIRED.

**Defined in:** `IntegrityAsyncJobProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.audit.integrity.async-job.enabled` | `boolean` | `false` | **true [admin runtime]** | When `true`, Admin API loads Integrity async job beans (`org.ezkey.audit.asyncjob`). Auth/Integration leave unset/`false` (least privilege on `ezkey_integrity_async_job`). |
| `ezkey.audit.integrity.async-job.ttl` | `Duration` | `PT60M` | optionnel | Max age of RUNNING without heartbeat before EXPIRED on next GET/POST. |

**API:** `POST/GET /api/v1/audit-logs/integrity/jobs`, `GET …/current`, `POST …/current/abandon`. Sync single-entry verify stays outside the slot.

---

### Integrity heavy-crypto window caps (`ezkey.audit.integrity.max-*-window-days`)

**Description:** Two days-based Instant-span caps for Integrity heavy-crypto paths (#730 D2 /
Integrity cut 3 PR 0). The synchronous report GETs and the operator `POST …/integrity-validation/run`
are retired (#784): the detailed report is served by the async VERIFY job, so one cap covers every
Integrity window except seal-archive.

| Cap | Property | Default | Applies to |
|---|---|---|---|
| **Async** | `max-window-days` | **92** | async VERIFY starts, async `RUN_VALIDATION` |
| **Seal-archive** | `max-seal-window-days` | **8** | the synchronous pre-verification of `POST …/lifecycle/seal-archive` (#781); renamed from `max-sync-window-days` in #784 |

**Why a seal-archive cap:** seal-archive verifies the chain before sealing, inside the request. The
call must stay under the request budget (Cloudflare Free on ezkey.org / ezkey.online cuts the origin
at a non-raisable **100 s**, HTTP 524) while it holds the busy gate, so a long period is sealed in
several windows. The default **8** preserves the #743 Instant-span floor (`8×24+1 = 193` h).

Seal-archive runs under `IntegrityHeavyCryptoGate` (HTTP 409 + `Retry-After` when busy — same
`integrity-async-job-busy` contract as async start). Nightly scheduled window remains
`nightly.window-hours` (not these caps).

**Defined in:** `IntegrityWindowCapProperties` (prefix `ezkey.audit.integrity` — coexists with
`AuditHmacProperties` on the same prefix; each `@ConfigurationProperties` type binds independently).

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.audit.integrity.max-window-days` | `int` | `92` | optionnel | Async hard-reject (HTTP 400, type `integrity-window-over-cap`, extensions `maxWindowDays` + `capKind=ASYNC`) when `[from, to)` exceeds **`days × 24 h + 1 h`**. Primitive `int` + `@Min(1)` + `@Max(366)`. Must be **>=** `max-seal-window-days` (fail-fast at startup otherwise). |
| `ezkey.audit.integrity.max-seal-window-days` | `int` | `8` | optionnel | Hard-reject for the seal-archive pre-verification (HTTP 400, type `integrity-window-over-cap`, `capKind=SYNC`). Same Instant-span rule. Renamed from `max-sync-window-days` (#784): the old key is no longer read, so a deployment that set it must rename it. |

Effective Instant length: async default **2209 h**
(`92×24+1`); seal-archive default **193 h** (`8×24+1`).

---

### Audit Log Archive (`ezkey.audit.archive.*`)

**Description:** system-owned policy contract for the single audit-log lifecycle. Physical
deletion is never configured as a separate legacy mode; it is the terminal step of lifecycle
progression.

**Defined in:** `AuditArchiveProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.audit.archive.auto-seal.enabled` | `boolean` | `true` | optionnel | Declares that SEAL is intended to be executed by lifecycle automation in chain-on mode. |
| `ezkey.audit.archive.external-archival-enabled` | `boolean` | `false` | optionnel | Enables the `SEALED -> EXPORTED -> PURGEABLE` policy branch. When `false`, the lifecycle skips `EXPORTED` but still stays lifecycle-driven. |
| `ezkey.audit.archive.retention-period` | `Period` | `P12M` | optionnel | Archival policy horizon after which checkpoint windows become eligible for automated SEAL. |
| `ezkey.audit.archive.seal-delay` | `Period` | `P0D` | optionnel | Optional extra delay after the retention horizon before automated SEAL becomes eligible. |
| `ezkey.audit.archive.purge-delay` | `Period` | `P30D` | optionnel | Safety delay between lifecycle authorization and physical deletion eligibility. |
| `ezkey.audit.archive.purge.enabled` | `boolean` | `true` | optionnel | Enables the scheduled lifecycle purge executor. |
| `ezkey.audit.archive.purge.cron` | `String` | `0 0 2 * * ?` | optionnel | Cron schedule for the lifecycle purge executor. |

---

### Organization (`ezkey.organization.*`)

**Description:** metadata for the organization hosting this Ezkey instance. Exposed via
`GET /api/v1/public/instance-info` on Admin API and Auth API.

**Defined in:** `OrganizationProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.organization.name` | `String` | `Ezkey System` | optionnel | Name of the organization. Used to seed the system tenant. |
| `ezkey.organization.description` | `String` | `Ezkey MFA instance for your organization` | optionnel | Short description of this deployment, shown in the Admin UI and public instance-info. |
| `ezkey.organization.about-url` | `String` | *(null)* | optionnel | Optional URL for an "About" / "Learn more" link in the Admin UI. |

---

### Build identity (`ezkey.build.*`)

**Description:** identity of the running backend build, exposed on public
`GET /api/v1/public/instance-info` (Admin API and Auth API) so that an outside validator can tell
which build answered (#1477). `productVersion` comes from `META-INF/build-info.properties` (Maven
`build-info` goal), not from this prefix.

**Defined in:** `PublicInstanceInfoService` (`@Value`)

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.build.revision` | `String` | *(empty)* | optionnel (set by the image, or stamped in build-info on release JARs) | Full git SHA of the deployed tree. The Admin API and Auth API Docker images set `EZKEY_BUILD_REVISION` from the `OCI_IMAGE_REVISION` build argument (#814). Only a 7 to 64 character hex value (SHA-1 or SHA-256) is used, cut to 7 characters as `gitShortSha`; anything else (empty, `unknown`) gives `null`. Release JARs set nothing at runtime: the release build stamps the tag commit into `META-INF/build-info.properties` (`build.revision`, from `-Dezkey.build.revision`, #1852) and `instance-info` falls back to it when this setting is empty. Not a secret: the repository is public. |

---

### QR Code (`ezkey.qr.*`)

**Description:** controls the content embedded in enrollment QR codes. The `auth-base-url` is the
public-facing URL of the Auth API reachable from the mobile device. **Not the internal Docker
network URL.**

**Defined in:** `QrCodeProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.qr.auth-base-url` | `String` | *(null)* | requis [docker] | Public Auth API base URL embedded in QR code payloads (e.g. `https://ezkey.acme.com:8080`). Required by the Admin API (#1300): it refuses to start without an absolute `http`/`https` URL (host, no user info, query or fragment), and every QR code and `enrollmentCode` (#1494) carries it as `authUrl`. Optional on the Auth API, which composes no invitation. |

---

### Enrollment (`ezkey.enrollment.*`)

**Description:** controls pending enrollment expiration and the cleanup job that marks expired
enrollments. Used only by Admin API.

**Defined in:** `EnrollmentProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.enrollment.pending-expiration-days` | `Integer` | `7` | optionnel | Days after creation before a pending enrollment expires when `POST /api/v1/enrollments` omits `expiresAt`. Use `0` to disable this default (explicit `expiresAt` on create still applies). |
| `ezkey.enrollment.expired-cleanup-cron` | `String` | `0 0 1 * * ?` | optionnel | Cron expression for the job that marks expired enrollments and emits `ENROLLMENT_EXPIRED` events. |

---

### Partition scheduler (`ezkey.database.partition.scheduler.*`)

**Description:** creates or verifies monthly partitions for `ezkey_auth_attempt` and `ezkey_audit_log`. Admin API only. Auth API and Integration API do not scan `org.ezkey.database`.

**Defined in:** `PartitionSchedulerService` (`@Value`, not a `@ConfigurationProperties` type).

The horizon is the current month on the platform clock (UTC in production) plus `months-ahead` future months. Only that selection uses the clock. The bounds sent to `create_monthly_partition` are UTC month starts whatever the JVM or JDBC session time zone, and the function refuses any other bound with `22023` (#1359). Startup and the daily job both cover that horizon. The function sets `lock_timeout` to `least(500ms, deadlock_timeout / 2)`. A `deadlock_timeout` under 2 ms leaves no positive `lock_timeout` strictly under it, and the function raises `22023` instead of disabling the lock timer (fail-closed). The caller sets `statement_timeout` from `PartitionSchedulerService.STATEMENT_TIMEOUT` with `set_config` in the same transaction before the call (`is_local` true, so the setting does not stay on a pooled connection). A `SET LOCAL` inside the function does not bound that statement. The function returns NULL when the attach is busy; that NULL, like a raised `55P03`, is retried up to three attempts per target with a backoff that holds no connection. A `57014` (`query_canceled`) is not retried: that target is recorded FAILED (fail-closed). The worst case, attempts × (statement_timeout + backoff) × every target, stays under ShedLock `PT10M` (#1656). A failure records `PARTITION_CREATION` as `FAILED` in `ezkey_scheduled_job_last_run` and raises alert `PARTITION_CREATION_FAILED`. The next clean run resolves it with `PARTITION_HORIZON_RESTORED`. There is no DEFAULT partition: a default child would hide rows from month-based purge. `months-ahead` is clamped to 1–12. The daily job and startup share ShedLock name `DB_PARTITION_CREATION`.

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.database.partition.scheduler.enabled` | `boolean` | `true` | optionnel | When false, the bean is not created. |
| `ezkey.database.partition.scheduler.cron` | `string` | `0 0 1 * * ?` | optionnel | Spring cron for the daily pass. |
| `ezkey.database.partition.scheduler.months-ahead` | `integer` | `3` | optionnel | Future months beyond the month selected by the platform clock (UTC in production). Bounds are UTC months (#1359). Clamped to 1–12. |
| `ezkey.database.partition.scheduler.startup-enabled` | `boolean` | `true` | optionnel | When false, startup does not create partitions. The daily job still runs. |

---

## Profile Matrix

The following table shows the effective values in each profile. Blank cells indicate the property
is not set in that profile (Java class default applies).

### `ezkey.encryption.*`

| Property | default | docker | docker-test | windows (admin / auth) |
|---|---|---|---|---|
| `master-key-file` | *(null)* | `/etc/ezkey/secrets/master.key` | `/etc/ezkey/secrets/master.key` | ProgramData path |
| `keyset-file` | *(null)* | unused at runtime | unused at runtime | unused at runtime |
| `algorithm` | `AES256_GCM` | `AES256_GCM` | `AES256_GCM` | `AES256_GCM` |
| `keyset.storage-mode` | `DATABASE` | `DATABASE` | `DATABASE` | `DATABASE` |
| `keyset.writer` | `false` | `true` (admin) / `false` (auth, int, crypto) | `true` (admin) | `true` / `false` |
| `rotation.enabled` | `true` | `true` (admin) / `false` (auth, int) | `true` | `true` (admin) |
| `rotation.schedule` | `0 0 2 * * ?` | `0 0 2 * * ?` | `0 */5 * * * ?` | `0 0 2 * * ?` |
| `reencryption.enabled` | `true` | `true` (admin) / `false` (auth, int) | `true` | `true` (admin) |
| `reencryption.batch-size` | `500` | `500` | `500` | `500` |

### `ezkey.audit.integrity.*`

| Property | default | docker | docker-test |
|---|---|---|---|
| `enabled` | `true` | `true` | `true` |
| `hmac-key-file` | *(null)* | `/etc/ezkey/secrets/audit-hmac.key` | `/etc/ezkey/secrets/audit-hmac.key` |
| `instance-id` | *(null)* | `${EZKEY_INSTANCE_ID:admin-api}` | `${EZKEY_INSTANCE_ID:admin-api}` |

### `ezkey.organization.*`

| Property | default | docker |
|---|---|---|
| `name` | `Ezkey System` | `${EZKEY_ORGANIZATION_NAME:Ezkey System}` |
| `description` | `Ezkey MFA instance for your organization` | `${EZKEY_ORGANIZATION_DESCRIPTION:Ezkey MFA instance for your organization}` |
| `about-url` | *(null)* | `${EZKEY_ORGANIZATION_ABOUT_URL:}` |

---

## Docker Environment Variable Reference

| Spring property | Docker env var | Notes |
|---|---|---|
| `ezkey.audit.integrity.instance-id` | `EZKEY_INSTANCE_ID` | Per-instance. E.g. `admin-api-1`. |
| `ezkey.organization.name` | `EZKEY_ORGANIZATION_NAME` | Set in `docker-compose.yml`. Default `Ezkey System`. |
| `ezkey.organization.description` | `EZKEY_ORGANIZATION_DESCRIPTION` | Set in `docker-compose.yml`. |
| `ezkey.organization.about-url` | `EZKEY_ORGANIZATION_ABOUT_URL` | Set in `docker-compose.yml`. |
| `ezkey.qr.auth-base-url` | `EZKEY_QR_AUTH_BASE_URL` | Public Auth API URL for mobile QR. |
| `ezkey.build.revision` | `EZKEY_BUILD_REVISION` | Set by the Dockerfile from `OCI_IMAGE_REVISION`; do not set by hand. Release JARs need no setting (stamped in build-info, #1852). |

> The master key and HMAC key files are not passed as env vars — they are mounted via the
> `encryption-secrets` Docker volume at `/etc/ezkey/`.

---

## Security Considerations

1. **Master key and HMAC key files** must never be committed to source control. Use Docker secrets
   or a secure vault.
2. **RSA key size** must be ≥ 2048 bits; never override to a lower value.
3. **Key rotation** is enabled by default and should remain so in production (Admin API only).
