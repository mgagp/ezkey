# Rate-Limit Baseline Policy

## Purpose

Canonical **analysis output** for cross-cutting rate-limit posture across Ezkey API modules. Records
what is limited today, why overrides exist, and whether a single numeric baseline is justified.

**Why (decision record):** the choice to key by actor identity (API key id, enrollment id, admin id)
rather than by client IP, and to not adopt a single global baseline, is recorded as
[`ADR-0010`](architecture-decisions.md#adr-0010-rate-limiting-scoped-by-actor-identity-not-by-ip).
This document is the living **inventory** (current surfaces, defaults, per-profile overrides); the
ADR is the **rationale**.

**Grilled:** Blitz 2026-05-08-2 D1 ([`backlog/grill-sessions/blitz-2026-05-08-2-D1-rate-limit-registry-grill-me.md`](backlog/grill-sessions/blitz-2026-05-08-2-D1-rate-limit-registry-grill-me.md)).

**Backlog:** [`I-2026-0008`](backlog/ideas/I-2026-0008-rate-limit-baseline-analysis.md) — **closed** (policy + CONFIGURATION alignment; no code unification R1).

**Discovery method:** OpenAPI + `RateLimit*` implementations + module `CONFIGURATION.md` + targeted
controller reads (see downscope decision [`backlog/ideas/I-2026-0009-global-controllers-registry.md`](backlog/ideas/I-2026-0009-global-controllers-registry.md) § Drop rationale).

**Not a substitute for:** per-module `CONFIGURATION.md` property tables, [`docs/ENDPOINT.md`](../../docs/ENDPOINT.md), or [`ezkey-admin-api/README_RATE_LIMITING.md`](../../ezkey-admin-api/README_RATE_LIMITING.md) (operational tuning guide).

## Executive conclusion

**There is no coherent single numeric baseline** for all REST surfaces. Forcing one band would
misrepresent product semantics (device user-initiated polling vs integration throughput vs sensitive
admin mutations).

**R1 posture (grill-aligned):**

- **Document** the existing **policy families** and overrides below.
- **Keep** specialized limits; tune via `CONFIGURATION.md` properties per deployment profile.
- **Do not** unify implementations in code unless a future slice proves measurable simplification
  (#1 pragmatism — no refactor for refactor's sake).

Honest outcome: **baseline + overrides model is already present in code**; this policy names it and
maps surfaces to families.

## Policy model — four families

| Family | Audience | Intent | Key dimension | Typical window |
|--------|----------|--------|---------------|----------------|
| **D — Device auth** | Mobile / device | Abuse resistance on enrollment + auth-attempt flows; strict respond limit | `enrollment-id`, `auth-attempt-id`, or `client-ip` | 1–5 minutes |
| **I — Integration throughput** | API key (M2M) | Fair usage on create/wait auth-attempt | Per API key id | 1–15 minutes |
| **A — Admin sensitive ops** | Admin session | Cap destructive or high-impact mutations | Per admin id or recovery token | 15–30 minutes |
| **L — Admin login** | Public admin auth | Brute-force resistance + optional IP block | Client IP | 1–5 minutes |

Volume tier alignment (paginated matrix): device and login surfaces are **operator-light /
user-initiated**; integration wait/create are **throughput**; most other Admin API CRUD list endpoints
are **unrate-limited** at HTTP layer today (rely on session auth + infra).

## Inventory — rate-limited surfaces

Defaults below are **Java `@ConfigurationProperties` defaults** when enabled. **Docker / clean-start**
profiles often override (notably shorter windows and lower caps). See each module `CONFIGURATION.md`.

### Auth API — `ezkey.rate-limit.*` (`RateLimitFilter`)

Global flag: `ezkey.rate-limit.enabled` (default `false`; **`true` in docker profile**).

| Endpoint | Method | Family | Key strategy | Default (enabled) | Docker profile (typical) | Sensitivity |
|----------|--------|--------|--------------|-------------------|--------------------------|-------------|
| `/api/v1/auth-attempts/pending` | POST | D | `enrollment-id` after proof (docker) / `client-ip` (code default). Unproven calls: IP ceiling 60 / 1 min, separate cache, IPv6 /64 | 10 / 1 min post-proof | 10 / 1 min post-proof, IP ceiling 60 / 1 min | high — body id is not a key (#1124) |
| `/api/v1/auth-attempts/respond` | POST | D | `auth-attempt-id` after signature. Unproven calls: IP ceiling 30 / 1 min, separate cache, IPv6 /64 | **1 / 5 min** post-signature | 1 / 5 min post-signature | **critical** — do not loosen (#912, #918) |
| `/api/v1/enrollments/verify` | POST | D | `client-ip` (IPv6 /128, #1361) | 10 / 1 min | 5 / 5 min | high — per IP only; no shared bucket (#1024) |
| `/api/v1/enrollments/bind` | POST | D | `client-ip` (IPv6 /128, #1361) | 10 / 1 min | 3 / 5 min | high |
| `/api/v1/enrollments/instance-info` | POST | D | `client-ip` (shares bind) | same as bind | same as bind | high |
| Backstop `verify` | — | D | **not applied** (#1024) | property retained, unused | property retained, unused | was a shared 50 / 5 min bucket ~10 IPs could exhaust |
| Backstop `bind` (+ instance-info) | POST | D | **none** (per-instance) | 60 / 1 min | 30 / 5 min | high — IP-rotation residual |

**Unrate-limited Auth API:** `GET /api/v1/public/instance-info` (public metadata). `pending` / `respond` target-id budgets are charged only after ownership and have no process-wide backstop. Those id caches are separate from the IP ceilings so an address flood cannot evict them (#918). Proven calls refund the IP token. `verify` is per client IP only and has no process-wide backstop (#1024).

**IPv6 scope and evidence (#1361):** the `pending` / `respond` IP ceilings group IPv6 by /64 (with the `enrollment-id` / `auth-attempt-id` strategies; `client-ip` keys on the full address), `verify` / `bind` keep /128 (they need a secret first; a /64 can be a whole office). Counters `ezkey.rate_limit.fail_ip.charged` / `.rejected` (tags `endpoint`, `key=ipv6-64|ipv4|other`) and `ezkey.rate_limit.cache.overflow` (tags `endpoint`, `cache`) are the evidence for any future calibration; an overflow also logs one WARN per minute at most. Rationale: [`SECURITY_POSTURE.md`](../../docs/SECURITY_POSTURE.md) § Observability.

Reference: [`ezkey-auth-api/CONFIGURATION.md`](../../ezkey-auth-api/CONFIGURATION.md), [`RateLimitFilter.java`](../../ezkey-auth-api/src/main/java/org/ezkey/auth/config/RateLimitFilter.java).

### Admin API — integration-style API key usage — `ezkey.api-key.rate-limit.*`

Used on Admin API **AuthAttemptController** when called with API key auth (create + wait paths).

| Operation | Family | Key | Default (Java) | Docker profile (typical) | Sensitivity |
|-----------|--------|-----|----------------|--------------------------|-------------|
| Create auth attempt | I | API key id | 100 / 15 min | 10 / 1 min | medium |
| Wait auth attempt | I | API key id | 200 / 15 min | 20 / 1 min | medium |

Reference: [`ezkey-admin-api/CONFIGURATION.md`](../../ezkey-admin-api/CONFIGURATION.md) §7.

### Integration API — `ezkey.api-key.rate-limit.*`

Same property prefix; separate module `RateLimitService` (per-instance buckets; non-distributed).

| Operation | Family | Key | Default (Java) | Typical docker | Sensitivity |
|-----------|--------|-----|----------------|----------------|-------------|
| `POST /api/v1/auth-attempts` | I | API key id | 100 / 15 min | 100 / 1 min | medium |
| `GET /api/v1/auth-attempts/{id}/wait` | I | API key id | 200 / 15 min | 200 / 1 min | medium |

Reference: [`ezkey-integration-api/CONFIGURATION.md`](../../ezkey-integration-api/CONFIGURATION.md).

### Admin API — sensitive admin operations — `ezkey.admin-operations.rate-limit.*`

Service-level limits (Bucket4j); keyed by admin id or recovery token as implemented per call site.

The 429 problem detail reports the configured limit and window, and `Retry-After` is the configured
window in seconds (buckets refill the whole window at once, so it is a safe upper bound) (#1315).

| Operation | Controller / flow | Family | Default (Java) | Docker profile (typical) | Sensitivity |
|-----------|-------------------|--------|----------------|--------------------------|-------------|
| API key create | `ApiKeyController` | A | 5 / 15 min | 5 / 15 min | high |
| API key revoke | `ApiKeyController` | A | 10 / 15 min | 10 / 15 min | high |
| API key update | `ApiKeyController` | A | 20 / 15 min | 20 / 15 min | medium |
| Enrollment reset (recovery) | `AdminEnrollmentController` | A | 3 / 30 min | 3 / 30 min | high |

Reference: [`AdminOperationsRateLimitService.java`](../../ezkey-admin-api/src/main/java/org/ezkey/admin/security/AdminOperationsRateLimitService.java).

### Admin API — login — `ezkey.admin.rate-limit.*` (`AdminRateLimitFilter`)

| Endpoint | Family | Key | Default (Java) | Docker profile (typical) | Notes |
|----------|--------|-----|----------------|--------------------------|-------|
| `POST /api/v1/admin/auth/login` | L | client IP | 15 / 1 min | 15 / 1 min | `refillGreedy`; + block after 10 failures / 30 min (#831); **own Caffeine cache** (#833 C2) |
| `POST /api/v1/admin/auth/passwordless-wait` (+ cancel) | L | `ip+authAttemptId` + per-IP aggregate | 10 / 1 min (ip+id); 20 / 1 min (IP) | same | Separate wait cache; body ≤ 4 KiB (#831 / #833 C2) |
| Backstop login | L | **none** (per-instance) | 50 / 1 min | 50 / 1 min | IP-rotation residual on login; lives in login cache |
| Backstop wait/cancel | L | **none** (per-instance) | 100 / 1 min | 100 / 1 min | Process-wide wait/cancel residual (#833 C2) |

Reference: [`AdminRateLimitFilter.java`](../../ezkey-admin-api/src/main/java/org/ezkey/admin/security/AdminRateLimitFilter.java).

### Admin API — ad hoc (feature-scoped)

None. The evaluator signup capacity limiter left with anonymous self-registration (2026-11-18,
#1365, #1368).

### Crypto API

**No HTTP rate limiting** in R1 (internal/crypto surface; not in grill D1 scope).

## Surfaces without HTTP rate limits (R1)

Most **authenticated Admin API** CRUD/list endpoints (tenants, integrations, enrollments, audit logs,
dashboard, encryption keys, alerts, provisioning, etc.) rely on **session/API-key auth** and
operational deployment controls — not token-bucket filters.

This is **acceptable for R1 PME posture** unless profiling shows abuse. Future limits belong in
**targeted** follow-ups (e.g. public signup patterns), not a forced global baseline.

## Profile matrix (summary)

| Profile | Auth API limits | Admin login | API-key / integration | Admin ops |
|---------|-----------------|-------------|----------------------|-----------|
| Default (properties file) | Often **disabled** until enabled | enabled | enabled | enabled |
| `docker` / clean-start | **enabled**, stricter bind/verify | enabled, 1 min window | lower caps, 1 min windows | enabled |
| `docker-test` | disabled | disabled | disabled | disabled |

See module `CONFIGURATION.md` profile tables for authoritative values.

## Configuration hygiene notes (from analysis)

| Item | Status |
|------|--------|
| `ezkey.admin.rate-limit.recovery.*` in some `application*.properties` | **Not bound** to `AdminRateLimitProperties` — dead config keys; remove or implement in a future slice |
| `ezkey.admin.rate-limit.api-key.*` | Documented as **unused** in docker comments — API key usage uses `ezkey.api-key.rate-limit.*`. Incident detail: [`ezkey-admin-api/API_KEY_RATE_LIMIT_NOTE.md`](../../ezkey-admin-api/API_KEY_RATE_LIMIT_NOTE.md) |
| Integration vs Admin duplicate `RateLimitService` | **Known duplication** — deferred extraction (#1); document together via this policy |
| Distributed rate limits | **Per-instance** (Caffeine); acceptable R1 / PME HA (typically 1–2 replicas per API). Unkeyed backstops on IP-keyed device and admin-login surfaces follow the same rule. Redis noted in Integration service Javadoc when scale warrants |

## R1 recommendations

1. **Operators:** tune via existing property prefixes; prefer Integration API for high M2M throughput
   ([`docs/API_KEYS_GUIDE.md`](../../docs/API_KEYS_GUIDE.md)).
2. **Developers:** when adding a **new public or high-abuse** endpoint, assign a **family** (D/I/A/L)
   and properties — do not add to a fictional global baseline number.
3. **Tests:** keep `docker-test` profile limits disabled for churn; do not weaken **respond** defaults
   in production profiles.
4. **Code unification:** **not recommended R1** — inventory does not show simplification win.

## Related documents

| Document | Role |
|----------|------|
| [`I-2026-0008`](backlog/ideas/I-2026-0008-rate-limit-baseline-analysis.md) | Backlog closure |
| [`ezkey-auth-api/CONFIGURATION.md`](../../ezkey-auth-api/CONFIGURATION.md) | Auth API properties |
| [`ezkey-admin-api/CONFIGURATION.md`](../../ezkey-admin-api/CONFIGURATION.md) | Admin API properties |
| [`ezkey-integration-api/CONFIGURATION.md`](../../ezkey-integration-api/CONFIGURATION.md) | Integration API properties |
| [`ezkey-admin-api/README_RATE_LIMITING.md`](../../ezkey-admin-api/README_RATE_LIMITING.md) | Tuning examples |
| [`ezkey-admin-api/API_KEY_RATE_LIMIT_NOTE.md`](../../ezkey-admin-api/API_KEY_RATE_LIMIT_NOTE.md) | Historical incident: unused `ezkey.admin.rate-limit.api-key.*` config-naming collision |
| [`admin-ui-paginated-screens-matrix.md`](admin-ui-paginated-screens-matrix.md) | Volume tiers (complementary) |
| [`sql-business-limits-policy.md`](sql-business-limits-policy.md) | Repository-layer limits (complementary) |
