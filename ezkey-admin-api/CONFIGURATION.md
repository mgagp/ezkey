# Configuration Reference — ezkey-admin-api

Admin API is the management plane for Ezkey: initial bootstrap, admin authentication (with MFA),
tenant and integration management, enrollment lifecycle, and audit log chain. It runs the
**only** scheduled jobs in the cluster (key rotation, re-encryption, audit chain, token cleanup).

> **Shared properties** (encryption, audit integrity/chain, organization, QR, enrollment, core)
> are documented in [ezkey-core/CONFIGURATION.md](../ezkey-core/CONFIGURATION.md).

> **Datasource:** Docker/default role is `ezkey_admin` (`SPRING_DATASOURCE_USERNAME` /
> `SPRING_DATASOURCE_PASSWORD`). See
> [`docs/DATABASE_ROLE_PERMISSIONS_MATRIX.md`](../docs/DATABASE_ROLE_PERMISSIONS_MATRIX.md).

---

## Quick Overview

| Property | Docker env var | Default | Obligation |
|---|---|---|---|
| `ezkey.admin.initial.username` | `EZKEY_ADMIN_INITIAL_USERNAME` | `admin.docker` | requis |
| `ezkey.admin.initial.email` | `EZKEY_ADMIN_INITIAL_EMAIL` | `admin@ezkey.local` | requis |
| `ezkey.admin.initial.first-name` | `EZKEY_ADMIN_INITIAL_FIRST_NAME` | `Admin` | requis |
| `ezkey.admin.initial.last-name` | `EZKEY_ADMIN_INITIAL_LAST_NAME` | `Docker` | requis |
| `ezkey.admin.mfa.mode` | — | `dev` | requis [docker] |
| `ezkey.admin.mfa.bootstrap.credentials-output-mode` | `EZKEY_ADMIN_MFA_BOOTSTRAP_CREDENTIALS_OUTPUT_MODE` | `FULL` | optionnel |
| `ezkey.admin.mfa.bootstrap.enrollment-expiration-hours` | `EZKEY_ADMIN_MFA_BOOTSTRAP_ENROLLMENT_EXPIRATION_HOURS` | `24` | requis (≥1) |
| `ezkey.admin.token.rotation-on-login` | — | `true` | optionnel |
| `ezkey.admin.token.expiration-hours` | — | `2` | optionnel |
| `ezkey.admin.token.cleanup.enabled` | — | `true` | optionnel |
| `ezkey.admin.recovery.codes-count` | — | `5` | optionnel |
| `ezkey.admin.rate-limit.enabled` | — | `true` | optionnel |
| `ezkey.admin-operations.rate-limit.enabled` | — | `true` | optionnel |
| `ezkey.runtime.require-rate-limits` | `EZKEY_RUNTIME_REQUIRE_RATE_LIMITS` | `false` (Lightsail compose: `true`) | recommandé [prod] |
| `ezkey.security.admin.max-global-admins` | — | `3` | optionnel |
| `ezkey.security.admin.login-decoy-key` | `EZKEY_ADMIN_LOGIN_DECOY_KEY` | *(empty: derived from the audit HMAC key)* | optionnel |
| `ezkey.admin.bootstrap.export.enabled` | — | `false` | optionnel |
| `ezkey.trusted-proxies.required` | — | `false` | optionnel [prod] |
| `ezkey.trusted-proxies.cidrs` | — | *(empty list)* | optionnel |
| `ezkey.admin.cors.allowed-origins` | `EZKEY_ADMIN_CORS_ALLOWED_ORIGINS` | *(empty list)* | optionnel |
| `ezkey.admin.auth.browser-session-cookie-enabled` | `EZKEY_ADMIN_AUTH_BROWSER_SESSION_COOKIE_ENABLED` | `false` | optionnel |
| `ezkey.admin.auth.browser-session-cookie-name` | `EZKEY_ADMIN_AUTH_BROWSER_SESSION_COOKIE_NAME` | `EZKEY_ADMIN_SESSION` | optionnel |
| `ezkey.admin.auth.browser-session-cookie-secure` | `EZKEY_ADMIN_AUTH_BROWSER_SESSION_COOKIE_SECURE` | `true` | optionnel |
| `server.servlet.session.cookie.name` | — | `EZKEY_ADMIN_API_SESSION` | recommandé |
| `ezkey.auth-attempt.expiry-scheduler.enabled` | — | `true` | optionnel |
| `ezkey.auth-attempt.expiry-scheduler.fixed-delay-ms` | — | `60000` | optionnel |

---

## Properties by Functional Group

### 1. Bootstrap — Initial Global Admin (`ezkey.admin.initial.*`)

**Description:** seeds the first Global Admin account on first startup. The system bootstraps
only if no Global Admin exists yet. Identifiable operator identity is required
(not `admin` or `root`).

**Defined in:** `InitialGlobalAdminProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.admin.initial.username` | `String` | *(none)* | requis | Username for the initial Global Admin. Must identify an individual. Forbidden values: `admin`, `administrator`, `root`, `superuser`, `super`, `user`, `test`, `demo`. |
| `ezkey.admin.initial.email` | `String` | *(none)* | requis | Email for the initial Global Admin (operator-visible audit trail). Must be valid format. |
| `ezkey.admin.initial.first-name` | `String` | *(none)* | requis | First name (identifiable Global Admin identity). |
| `ezkey.admin.initial.last-name` | `String` | *(none)* | requis | Last name (identifiable Global Admin identity). |

**Docker values (docker-compose.yml defaults):**

```properties
ezkey.admin.initial.username=${EZKEY_ADMIN_INITIAL_USERNAME:admin.docker}
ezkey.admin.initial.email=${EZKEY_ADMIN_INITIAL_EMAIL:admin@ezkey.local}
ezkey.admin.initial.first-name=${EZKEY_ADMIN_INITIAL_FIRST_NAME:Admin}
ezkey.admin.initial.last-name=${EZKEY_ADMIN_INITIAL_LAST_NAME:Docker}
```

---

### 2. Admin MFA (`ezkey.admin.mfa.*`)

**Description:** controls MFA enforcement mode for admin logins and the bootstrap that creates
Integration Zero and Enrollment Zero at first startup ("Eat Your Own Dog Food").

**Defined in:** `AdminMfaProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.admin.mfa.mode` | `String` | `dev` | requis [docker] | `dev` = MFA optional; `prod` = MFA required for all admins. Always `prod` in docker profile. |
| `ezkey.admin.mfa.bootstrap.enabled` | `boolean` | `true` | optionnel | Create Integration Zero and Enrollment Zero at startup if absent. |
| `ezkey.admin.mfa.bootstrap.auto-enrollment` | `boolean` | `true` | optionnel | Automatically create Enrollment Zero for the Global Admin. Convenient in dev; consider `false` in production. |
| `ezkey.admin.mfa.bootstrap.credentials-output-mode` | `BootstrapCredentialsOutputMode` | `FULL` | optionnel | `FULL` = proof token, challenge, ASCII QR in logs (by design) + JSON export including recovery codes. `RECOVERY_PRIMARY` = no enrollment secrets in logs; recovery codes only in `bootstrap-credentials.json` (`0600`). |
| `ezkey.admin.mfa.bootstrap.enrollment-expiration-hours` | `int` | `24` | requis (≥1) | Pending bind/verify TTL for the **bootstrap** global-admin enrollment only (create and recover→reset for that admin). Minimum **1** (Bean Validation). Ordinary enrollments use `ezkey.enrollment.pending-expiration-days`; reset does **not** apply this bootstrap TTL to them. |

**Enum values for `credentials-output-mode`:**

| Value | Description |
|---|---|
| `FULL` | Dev/demo and Docker clean-start: bind material in logs; recovery codes in the credentials file (`0600`). |
| `RECOVERY_PRIMARY` | Production-oriented: no enrollment secrets in logs; recovery codes in the credentials file only. |

---

### 3. Admin Tokens (`ezkey.admin.token.*`)

**Description:** admin session token lifetime and rotation policy. Sliding expiration extends the
token on each validated request within the window.

**Defined in:** `AdminTokenRotationProperties`, `AdminTokenCleanupProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.admin.token.rotation-on-login` | `boolean` | `true` | optionnel | Deactivate all previous tokens on new login. Limits to one active token per admin; stolen tokens expire on the next legitimate login. |
| `ezkey.admin.token.expiration-hours` | `int` | `2` | optionnel | Token TTL in hours, also used as the sliding window: each validated request extends expiry by this amount. |
| `ezkey.admin.token.cleanup.enabled` | `boolean` | `true` | optionnel | Enable the scheduled job that removes expired/inactive tokens. |
| `ezkey.admin.token.cleanup.schedule` | `String` | `0 0 * * * *` | optionnel | Cron schedule for token cleanup (default: every hour). |

---

### 4. Recovery Codes (`ezkey.admin.recovery.*`)

**Description:** emergency admin access when a device is lost. Recovery codes are single-use,
BCrypt-hashed, 106-bit entropy (format: `XXXX-XXXX-…`). They grant a short-lived temporary
token for enrollment re-binding only.

**Defined in:** `AdminRecoveryProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.admin.recovery.codes-count` | `int` | `5` | optionnel | Number of recovery codes generated per admin. |
| `ezkey.admin.recovery.temp-token-duration-minutes` | `int` | `30` | optionnel | Temporary recovery token validity in minutes. |

---

### Admin / Integration rate-limit policy map

Cross-cutting families (device vs integration throughput vs admin sensitive ops vs login):
[rate-limit-baseline-policy.md](../product-docs/global/rate-limit-baseline-policy.md). Sections 5–7 below
are the Admin API property detail.

**Startup guard (`ezkey.runtime.require-rate-limits`, env `EZKEY_RUNTIME_REQUIRE_RATE_LIMITS`):**
when `true`, the Admin API refuses to start if `ezkey.admin.rate-limit.enabled` or
`ezkey.admin-operations.rate-limit.enabled` is `false` (Integration API: `ezkey.api-key.rate-limit.enabled`;
Auth API: `ezkey.rate-limit.enabled`). An application the guard does not know logs a warning and
is not checked. Default `false`; the Lightsail compose sets `true`, the local Docker stack `false`
(`ezkey-tests/clean-start.sh` sets it from the stack mode). Read by `RateLimitDeploymentGuard`
(`ezkey-core`), not a `@ConfigurationProperties` class (#1586 D4/D5).

**Request body cap:** every POST, PUT or PATCH whose body may reach a JSON reader (JSON or
`+json` in any letter case, or a missing or malformed `Content-Type`) is limited to 256 KiB
(262144 bytes); a larger or chunked body over the cap gets `413` `application/problem+json` with
type `https://ezkey.io/problems/resource/payload-too-large`. Not configurable; enforced by
`RequestBodyLimitFilter` (`ezkey-core`) in the Admin, Integration and Auth APIs (#1586 D1).

**Page size:** paginated reads default to 20 rows and serve at most 100
(`AdminPaginationConfig.MAX_PAGE_SIZE`); `size > 100` gets `400` with type
`https://ezkey.io/problems/admin/page-size-exceeded`. Not configurable; the former
`spring.data.web.pageable.max-page-size` property is no longer set (#1586 E1/E2).

### 5. Admin Login Rate Limiting (`ezkey.admin.rate-limit.*`)

**Description:** protects the admin login endpoint against brute-force. Applied by IP. Includes
a blocking mechanism that locks out IPs after repeated failures.

**Defined in:** `AdminRateLimitProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.admin.rate-limit.enabled` | `boolean` | `true` | optionnel | Global on/off for admin login rate limiting. |
| `ezkey.admin.rate-limit.login.requests` | `int` | `15` | optionnel | Maximum login requests per window (#831). |
| `ezkey.admin.rate-limit.login.window-minutes` | `int` | `1` | optionnel | Rate-limit window in minutes. |
| `ezkey.admin.rate-limit.login.key-strategy` | `String` | `client-ip` | optionnel | Key strategy. Only `client-ip` is implemented. |
| `ezkey.admin.rate-limit.login.block-after-failures` | `int` | `10` | optionnel | Consecutive failures before IP block. `0` disables blocking. |
| `ezkey.admin.rate-limit.login.block-duration-minutes` | `int` | `30` | optionnel | Duration in minutes for an IP block. |
| `ezkey.admin.rate-limit.passwordless-wait.requests` | `int` | `10` | optionnel | Wait/cancel budget per `ip+authAttemptId` (#831 / #833 C2; separate login cache). |
| `ezkey.admin.rate-limit.passwordless-wait.window-minutes` | `int` | `1` | optionnel | Window for the per-attempt (ip+id) wait/cancel bucket. |
| `ezkey.admin.rate-limit.passwordless-wait.ip-requests` | `int` | `20` | optionnel | Per-IP aggregate wait/cancel budget (rotating-id DoS brake). |
| `ezkey.admin.rate-limit.passwordless-wait.ip-window-minutes` | `int` | `1` | optionnel | Window for the per-IP wait/cancel aggregate. |
| `ezkey.admin.rate-limit.backstop.enabled` | `boolean` | `true` | optionnel | Unkeyed per-process caps on login and wait/cancel. Follows ADR-0010 (not distributed). |
| `ezkey.admin.rate-limit.backstop.login.requests` | `int` | `50` | optionnel | Process-wide login budget. |
| `ezkey.admin.rate-limit.backstop.login.window-minutes` | `int` | `1` | optionnel | Window for the login backstop. |
| `ezkey.admin.rate-limit.backstop.passwordless-wait.requests` | `int` | `100` | optionnel | Process-wide wait/cancel budget. |
| `ezkey.admin.rate-limit.backstop.passwordless-wait.window-minutes` | `int` | `1` | optionnel | Window for the wait/cancel backstop. |

N Admin replicas imply N times the backstop headroom; edge rate limiting remains the public-host control.

**`docker` profile values:**

```properties
ezkey.admin.rate-limit.enabled=true
ezkey.admin.rate-limit.login.requests=15
ezkey.admin.rate-limit.login.window-minutes=1
ezkey.admin.rate-limit.login.key-strategy=client-ip
ezkey.admin.rate-limit.login.block-after-failures=10
ezkey.admin.rate-limit.login.block-duration-minutes=30
ezkey.admin.rate-limit.passwordless-wait.requests=10
ezkey.admin.rate-limit.passwordless-wait.window-minutes=1
ezkey.admin.rate-limit.passwordless-wait.ip-requests=20
ezkey.admin.rate-limit.passwordless-wait.ip-window-minutes=1
ezkey.admin.rate-limit.backstop.enabled=true
ezkey.admin.rate-limit.backstop.login.requests=50
ezkey.admin.rate-limit.backstop.login.window-minutes=1
ezkey.admin.rate-limit.backstop.passwordless-wait.requests=100
ezkey.admin.rate-limit.backstop.passwordless-wait.window-minutes=1
```

**`docker-test` profile:** rate limiting disabled (`ezkey.admin.rate-limit.enabled=false`).

---

### 6. Admin Operations Rate Limiting (`ezkey.admin-operations.rate-limit.*`)

**Description:** rate limiting for authenticated admin operations (API key creation, revocation,
update, enrollment reset). Keyed per admin session, not by IP.
A refusal returns 429 whose detail names the configured limit and window, with `Retry-After` set to
the configured window in seconds (#1315).

**Defined in:** `AdminOperationsRateLimitProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.admin-operations.rate-limit.enabled` | `boolean` | `true` | optionnel | Global on/off for admin operations rate limiting. |
| `ezkey.admin-operations.rate-limit.api-key-create.requests` | `int` | `5` | optionnel | API key creation limit per window. |
| `ezkey.admin-operations.rate-limit.api-key-create.window-minutes` | `int` | `15` | optionnel | Window for `api-key-create` (minutes). |
| `ezkey.admin-operations.rate-limit.api-key-revoke.requests` | `int` | `10` | optionnel | API key revocation limit per window. |
| `ezkey.admin-operations.rate-limit.api-key-revoke.window-minutes` | `int` | `15` | optionnel | Window for `api-key-revoke` (minutes). |
| `ezkey.admin-operations.rate-limit.api-key-update.requests` | `int` | `20` | optionnel | API key update limit per window. |
| `ezkey.admin-operations.rate-limit.api-key-update.window-minutes` | `int` | `15` | optionnel | Window for `api-key-update` (minutes). |
| `ezkey.admin-operations.rate-limit.enrollment-reset.requests` | `int` | `3` | optionnel | Enrollment reset limit per window. |
| `ezkey.admin-operations.rate-limit.enrollment-reset.window-minutes` | `int` | `30` | optionnel | Window for `enrollment-reset` (minutes). |

---

### 7. API-key usage rate limiting (Integration API only)

Admin API no longer authenticates API keys and does not apply `ezkey.api-key.rate-limit.*`.
M2M create/wait limits live on [ezkey-integration-api](../ezkey-integration-api/CONFIGURATION.md).

---

### 8. Admin Security Limits (`ezkey.security.admin.*`)

**Description:** hard caps on Global Admin and Tenant Admin count. Prevent accidental lockout
(min floor) and excessive privilege proliferation (max cap). Also holds the admin login response
floor and the source of the login decoy key.

**Defined in:** `AdminSecurityProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.security.admin.max-global-admins` | `int` | `3` | optionnel | Maximum Global Admins in the system. |
| `ezkey.security.admin.min-global-admins` | `int` | `1` | optionnel | Minimum active Global Admins; deactivation blocked below this floor. |
| `ezkey.security.admin.max-tenant-admins-per-tenant` | `int` | `3` | optionnel | Maximum Tenant Admins per tenant. |
| `ezkey.security.admin.min-tenant-admins-per-tenant` | `int` | `1` | optionnel | Minimum Tenant Admins per tenant; deactivation blocked below this floor. |
| `ezkey.security.admin.login-response-floor-ms` | `long` | `250` | optionnel | Minimum time before `POST /api/v1/admin/auth/login` and `POST /api/v1/admin/auth/passwordless-cancel` answer, so a real pending login and the decoy for a refused one take the same time, on login (#1586 R4) and on cancel (#1586 R10). `0` disables it. See [`SECURITY_POSTURE.md`](../docs/SECURITY_POSTURE.md). |
| `ezkey.security.admin.max-concurrent-waits` | `int` | `100` | optionnel | Maximum admin login waits (blocking `POST /api/v1/admin/auth/login`, `POST /api/v1/admin/auth/passwordless-wait`) running at once in this process. Each keeps a request thread for up to the auth-attempt TTL; the default is a third of `server.tomcat.threads.max=300`, so waits never take the threads other routes need. Beyond it: HTTP 429 `rate-limit-exceeded` with `Retry-After: 5`, decided on the request shape and client IP before any username or attempt lookup, so a decoy and a real account get the same refusal (the login floor still applies). Per process, like the rate-limit buckets. `0` disables it (#1603). See [`SECURITY_POSTURE.md`](../docs/SECURITY_POSTURE.md) § Waits and database connections. |
| `ezkey.security.admin.max-concurrent-waits-per-ip` | `int` | `10` | optionnel | Same cap for one client IP (resolved through the trusted-proxy settings), so one source cannot take the whole global cap while a few administrators behind one NAT still can wait. `0` disables it (#1603). |
| `ezkey.security.admin.login-decoy-key` | `String` (Base64) | *(empty)* | optionnel | Secret the login decoy key is derived from (HKDF-SHA256, decoy-specific label), Base64 of at least 32 bytes; env `EZKEY_ADMIN_LOGIN_DECOY_KEY`. Every admin-api replica must get the same value, so a decoy issued by one replica ends on another like a real attempt (#1586 R8). A value that does not decode to 32 bytes stops startup. Empty: derived from the audit HMAC key (`ezkey.audit.integrity.hmac-key-file`, shared by the replicas through the secrets volume); without an active audit key, a per-process key and a startup `WARN`. Never logged. Changing the source (replacing `audit-hmac.key` while this is empty, or setting, changing or clearing this value) changes the decoy key: decoys already issued answer `401` instead of waiting, once, for at most one auth-attempt TTL. Change it on every replica together. See [`docker/README-HA.md`](../docker/README-HA.md). |

---

### 9. Bootstrap Credentials Export (`ezkey.admin.bootstrap.export.*`)

**Description:** exports enrollment credentials (enrollmentId, proof token, challenge, username)
and plaintext **recovery codes** to a JSON file written with owner-only mode (`0600`). This is the
supported channel for bootstrap recovery codes (they are never written to logs). Prefer Docker/demo
profiles; lock down the host path elsewhere.

**Defined in:** `BootstrapExportProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.admin.bootstrap.export.enabled` | `boolean` | `false` | optionnel | Enable/disable full file export. Enabled by default in `docker` and `docker-test` profiles. Plaintext recovery codes are still persisted when present even if this flag is false. |
| `ezkey.admin.bootstrap.export.path` | `String` | `${user.home}/.ezkey/bootstrap/bootstrap-credentials.json` | optionnel | Absolute path for the JSON export file. Parent directory is created if missing. **Non-Docker / native `mvn spring-boot:run`:** user-home default (never `/var/lib/ezkey`). **Docker profiles:** `/var/lib/ezkey/bootstrap/bootstrap-credentials.json` (volume). Admin API only — do not mount this path on Auth API. |
| `ezkey.admin.bootstrap.export.allow-non-posix-permissions` | `boolean` | `false` | optionnel | Java default `false`. **Absent** from default, Docker, and prod overlays (never set there). When `false`: refuse the write if POSIX owner-only (`0600`) is unavailable (fail-closed when recovery codes must be persisted). When `true` (**`windows` profile only**): write anyway; log one WARN at **startup** and one WARN at **write** time (path + exception type only; never secrets). Other failures stay fail-closed. |
| `ezkey.admin.bootstrap.bind-secret-redact.delay-ms` | `long` | `60000` | optionnel | Fixed delay (ms) between Admin API ShedLock passes that strip proof token/challenge once the bootstrap enrollment is BOUND/VERIFIED. |
| `ezkey.admin.bootstrap.bind-secret-redact.initial-delay-ms` | `long` | `15000` | optionnel | Initial delay (ms) before the first scheduled redact pass. |

---

### 10. Trusted Proxies (`ezkey.trusted-proxies.*`)

**Description:** list of trusted proxy CIDR ranges. Client IP extraction for rate limiting and
audit uses `X-Forwarded-For` / `X-Real-IP` / `CF-Connecting-IP` headers **only** when the
direct TCP connection originates from an IP in this list.

**Defined in:** `TrustedProxyProperties`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.trusted-proxies.required` | `boolean` | `false` | optionnel [prod] | When `true`, fail startup if `cidrs` is empty or invalid (SEC-011). Set via **`EZKEY_TRUSTED_PROXIES_REQUIRED=true`** on Docker / Lightsail / `--with-proxy` (not on direct-port clean-start). |
| `ezkey.trusted-proxies.cidrs` | `List<String>` | *(empty)* | optionnel | CIDR ranges of trusted reverse proxies (e.g. `10.0.0.0/8`, `172.16.0.0/12`). In Docker, set comma-separated **`EZKEY_TRUSTED_PROXIES_CIDRS`**. |
| `ezkey.trusted-proxies.trust-cloudflare-connecting-ip` | `boolean` | `false` | optionnel | When `true` and `remoteAddr` is trusted, prefer `CF-Connecting-IP` before walking X-Forwarded-For. Keep **OFF** unless the immediate hop is a declared Cloudflare edge (#1140). Env: **`EZKEY_TRUSTED_PROXIES_TRUST_CLOUDFLARE_CONNECTING_IP`**. |

**YAML example:**

```yaml
ezkey:
  trusted-proxies:
    cidrs:
      - 10.0.0.0/8
      - 172.16.0.0/12
      - 192.168.1.5/32
```

---

### 11. Admin CORS — browser cross-origin (`ezkey.admin.cors.*`)

**Description:** when the Admin UI is served from a **different origin** than the Admin API (for
example static hosting on Cloudflare Pages calling `https://admin-api.ezkey.online`), browsers
enforce CORS. If `allowed-origins` is **empty**, the API does **not** emit CORS response headers
(unchanged behavior for same-origin setups such as the Admin UI behind Caddy in Docker).

**Defined in:** `AdminCorsProperties`, `AdminCorsConfig`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.admin.cors.allowed-origins` | `List<String>` | *(empty)* | optionnel | Exact browser origins (scheme + host + port), e.g. `https://my-app.pages.dev`. Comma-separated in env. |
| `ezkey.admin.cors.allowed-methods` | `List<String>` | `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS` | optionnel | Methods allowed for CORS. |
| `ezkey.admin.cors.allowed-headers` | `List<String>` | `Authorization`, `Content-Type`, `Accept`, `Origin`, `X-CSRF-TOKEN`, `Access-Control-Request-Method`, `Access-Control-Request-Headers` | optionnel | Request headers the browser may send on cross-origin requests. |
| `ezkey.admin.cors.allow-credentials` | `boolean` | `false` | optionnel | Set `true` only if you use credentialed requests (e.g. cookies); requires explicit origins (not `*`). |

**Split deployment notes:**

- List each production UI origin (and preview URLs if you allow them); wildcard `*` is not used for origins.
- The Admin UI still needs an API base URL (e.g. `VITE_API_BASE_URL`); **CSP** `connect-src` on the edge must allow the API origin separately from CORS.

---

### 12. Browser HttpOnly session cookie

**Prefix:** `ezkey.admin.auth.*`

**Servlet session cookie (separate):** `server.servlet.session.cookie.name=EZKEY_ADMIN_API_SESSION` in
`config/application.properties` — Spring’s container session cookie for localhost isolation (#799).
Not the Mode B product cookie `EZKEY_ADMIN_SESSION` below. API modules keep this key under external
`config/`; demos keep theirs in the JAR. **#816:** Admin API is `SessionCreationPolicy.STATELESS`
with `NullRequestCache`, so this cookie is not emitted (401 included). Defense-in-depth attributes:
`http-only=true`, `same-site=strict`, `secure=${EZKEY_SERVLET_SESSION_COOKIE_SECURE:false}` (set
`true` under HTTPS).

**Description:** optional mode for **browser** sessions when the Admin UI and Admin API are on different **HTTPS** origins (e.g. `https://admin-ui.ezkey.online` → `https://admin-api.ezkey.online`). When enabled, successful login and passwordless-wait responses set an **HttpOnly** cookie on the API host with the same opaque value as today’s bearer token; the JSON body **omits** `token` so JavaScript cannot read the secret. The authentication filter accepts **either** `Authorization: Bearer` (priority if present) **or** the session cookie. **Postman and scripts** can keep using Bearer only.

**Defined in:** `AdminBrowserSessionCookieProperties`, `AdminBrowserSessionCookieConfig`, `AdminSessionCookieService`

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.admin.auth.browser-session-cookie-enabled` | `boolean` | `false` | optionnel | Enable HttpOnly cookie + strip token from login JSON. |
| `ezkey.admin.auth.browser-session-cookie-name` | `String` | `EZKEY_ADMIN_SESSION` | optionnel | Cookie name (host-only on API). |
| `ezkey.admin.auth.browser-session-cookie-secure` | `boolean` | `true` | optionnel | `Secure` flag; set `false` only for special local TLS tests. |
| `ezkey.admin.auth.browser-session-cookie-same-site` | `String` | `Strict` | optionnel | SameSite policy for Admin browser session and CSRF cookies. Prefer `Strict` for production split deployments. |
| `ezkey.admin.auth.browser-csrf-cookie-name` | `String` | `EZKEY_ADMIN_CSRF` | optionnel | Readable non-secret CSRF cookie name used by the Admin UI in cookie mode. |
| `ezkey.admin.auth.browser-csrf-header-name` | `String` | `X-CSRF-TOKEN` | optionnel | Header name required on unsafe cookie-authenticated browser requests. |

**Operational pairing:** set `ezkey.admin.cors.allow-credentials=true` and explicit `allowed-origins` for the UI. Build the Admin UI with `VITE_ADMIN_AUTH_USE_HTTP_ONLY_SESSION_COOKIE=true` and `fetch` credentials (see [docs/admin-ui-security.md](../docs/admin-ui-security.md)). If you override the CSRF cookie or header names, mirror them in the Admin UI build variables `VITE_ADMIN_AUTH_CSRF_COOKIE_NAME` and `VITE_ADMIN_AUTH_CSRF_HEADER_NAME`.

**Session rehydration and CSRF:** `GET /api/v1/admin/auth/me` returns non-secret session metadata for a valid cookie or Bearer session. In browser cookie mode, login/passwordless-wait and `/me` also issue a signed double-submit CSRF token. The Admin UI sends that token in `X-CSRF-TOKEN` for unsafe methods (`POST`, `PUT`, `PATCH`, `DELETE`). CSRF validation applies only to requests authenticated by the browser session cookie; explicit Bearer requests remain compatible for tools and recovery flows.

**Cookie `Max-Age` vs token in the database:** On successful login or passwordless-wait, `Set-Cookie` uses a `Max-Age` derived from the response **`expiresAt`** (same instant as for Bearer mode). That initial window comes from **`ezkey.admin.token.expiration-hours`** (see §9 — sliding expiration also **extends the token row** on each validated request). The HttpOnly cookie is **not** re-issued on every API call today, so the browser’s cookie lifetime stays tied to **`expiresAt` at authentication success**. If the cookie expires, the browser stops sending it even though the server might still have considered an extended token valid in edge cases — operators usually fix perceived “short sessions” by increasing **`expiration-hours`** or by planning a future enhancement to refresh `Set-Cookie` when the token slides.

**Concrete example (default `expiration-hours=2`):** Suppose login succeeds at **14:00** UTC. The API creates a token with **`expiresAt` = 16:00** UTC. The `Set-Cookie` header sets **`Max-Age`** to the number of seconds from 14:00 to 16:00 (7200 seconds). The browser keeps sending that cookie on API requests until about **16:00** — then the cookie is gone and the next call behaves as **unauthenticated** unless the user logs in again. If you change **`ezkey.admin.token.expiration-hours`** to `8`, the same login at 14:00 would yield **`expiresAt`** 22:00 and a longer **`Max-Age`** (~8 hours) for that cookie.

---

### 13. Auth-attempt TTL persistence (`ezkey.auth-attempt.expiry-scheduler.*`)

**Prefix:** `ezkey.auth-attempt.expiry-scheduler.*`

**Description:** scheduled job (runs in the **Admin API** process) that bulk-updates `PENDING` /
`READ` auth attempts whose `expires_at` has passed to terminal **`EXPIRED`**, and emits
`AUTH_ATTEMPT_EXPIRED` audit (`event_action` `auth_attempt_expired_scheduler`). Distinct from
explicit cancel (`AUTH_ATTEMPT_CANCELLED`). Device clients do not cancel attempts — Approve/Deny
only; ignore/close relies on this scheduler. See `docs/ENDPOINT.md` and
`AuthAttemptExpiryScheduler`.

**Defined in:** `org.ezkey.authattempt.service.AuthAttemptExpiryScheduler` (`@Value` / `@ConditionalOnProperty`)

| Property | Type | Default | Obligation | Description |
|---|---|---|---|---|
| `ezkey.auth-attempt.expiry-scheduler.enabled` | `boolean` | `true` | optionnel | Enable the TTL persistence job. |
| `ezkey.auth-attempt.expiry-scheduler.fixed-delay-ms` | `long` | `60000` | optionnel | Delay between job runs (ms). |
| `ezkey.auth-attempt.expiry-scheduler.initial-delay-ms` | `long` | `60000` | optionnel | Delay before the first run (ms). |

---

### Delivery connector (`ezkey.admin.connector.delivery.*`)

**Description:** the optional delivery connector ([ADR-0018](../product-docs/global/architecture-decisions.md#adr-0018--connector-spi-for-external-services)). With no URL, Ezkey stays on integrated delivery. Provider credentials stay in the connector. Sending also requires `ezkey.qr.auth-base-url`, since the email names the expected server.

**Defined in:** `DeliveryConnectorProperties`

| Property | Default | Obligation | Description |
|---|---|---|---|
| `url` | *(empty)* | optionnel | Connector base URL. Blank: no connector |
| `token` | *(empty)* | requis with `url` | Bearer token, one per connector. A URL without a token is ignored |
| `plain-http-private-network` | `false` | optionnel | Declares a private network, which allows `http://`. Otherwise an `http://` URL is ignored, because the job carries the QR |
| `connect-timeout` | `3s` | optionnel | Connect timeout for every call |
| `read-timeout` | `20s` | optionnel | Read timeout for a send. Keep it longer than the connector's provider timeout |
| `health-timeout` | `2s` | optionnel | Timeout for a health read |
| `health-cache-ttl` | `10s` | optionnel | How long a health read stays cached |
| `tenant-daily-cap` | `50` | optionnel | Sends per tenant per UTC day. Counts `accepted` and `unknown` |
| `instance-daily-cap` | `200` | optionnel | Sends for the instance per UTC day. Counts `accepted` and `unknown` |

The `docker-test` profile, used by a default clean start, sets both caps to `1000000`, in line with its disabled rate limits.

---

## Shared Properties (ezkey-core)

The following ezkey-core prefixes are also active in Admin API. See
[ezkey-core/CONFIGURATION.md](../ezkey-core/CONFIGURATION.md) for full documentation.

| Prefix | Active in Admin API | Notes |
|---|---|---|
| `ezkey.encryption.*` | ✓ | Rotation and re-encryption jobs run **only** in Admin API. |
| `ezkey.audit.integrity.*` | ✓ | HMAC signing of all audit events. |
| `ezkey.audit.chain.*` | ✓ | Chain checkpoint job runs **only** in Admin API. **`window-minutes`** must stay aligned with Auth API and Integration API profiles — peripherals use it for heartbeat math even though they disable `enabled`. |
| `ezkey.organization.*` | ✓ | Exposed via `GET /api/v1/public/instance-info`. |
| `ezkey.qr.*` | ✓ | Auth URL embedded in enrollment QR codes. |
| `ezkey.enrollment.*` | ✓ | Enrollment expiration and cleanup job. |
| `ezkey.core.*` | ✓ | Crypto algorithm params and auth-attempt settings. |

---

## Profile Matrix

| Property | default | docker | docker-test | docker-base² |
|---|---|---|---|---|
| `ezkey.admin.mfa.mode` | `dev` | `prod` | `prod` | *(inherits)* |
| `ezkey.admin.mfa.bootstrap.auto-enrollment` | `true` | `true` | `true` | *(inherits)* |
| `ezkey.admin.mfa.bootstrap.credentials-output-mode` | `FULL` | `${EZKEY_ADMIN_MFA_BOOTSTRAP_CREDENTIALS_OUTPUT_MODE:full}` | `${EZKEY_ADMIN_MFA_BOOTSTRAP_CREDENTIALS_OUTPUT_MODE:full}` | *(inherits)* |
| `ezkey.admin.mfa.bootstrap.enrollment-expiration-hours` | `24` | `${EZKEY_ADMIN_MFA_BOOTSTRAP_ENROLLMENT_EXPIRATION_HOURS:24}` | `${EZKEY_ADMIN_MFA_BOOTSTRAP_ENROLLMENT_EXPIRATION_HOURS:24}` | *(inherits)* |
| `ezkey.admin.rate-limit.enabled` | `true` | `true` | `false` | *(inherits)* |
| `ezkey.admin-operations.rate-limit.enabled` | `true` | `true` | `false` | *(inherits)* |
| `ezkey.admin.bootstrap.export.enabled` | `false` | `true` | `true` | *(inherits)* |
| `ezkey.admin.bootstrap.export.path` | `${user.home}/.ezkey/bootstrap/…` | `/var/lib/ezkey/bootstrap/…` | `/var/lib/ezkey/bootstrap/…` | *(inherits)* |
| `ezkey.admin.bootstrap.export.allow-non-posix-permissions`³ | *(absent → `false`)* | *(absent → `false`)* | *(absent → `false`)* | *(inherits)* |
| `ezkey.admin.token.expiration-hours` | `2` | `2` | `2` | *(inherits)* |
| `ezkey.audit.chain.window-minutes` | `5` | `5` | `5` | *(inherits)* |
| `ezkey.audit.chain.enabled` | `true` | `true` | `true` | `false` |
| `ezkey.audit.chain.heartbeat.enabled` | `true` | `true` | `true` | `false` |
| `ezkey.encryption.rotation.enabled` | `true` | `true` | `true` | `false` |

² Spring profile `docker-base` is the mechanism for product runtime **base**
(`EZKEY_RUNTIME_PROFILE=base` / clean-start `--runtime=base`). Default runtime is **integrity**
(this profile not loaded). See [`docker/README.md`](../docker/README.md) § Runtime profiles.

³ Profile `windows` sets `allow-non-posix-permissions=true` and the same `${user.home}/.ezkey/bootstrap/…`
path (NTFS has no POSIX `0600`). Default/Docker/prod overlays **omit** the key (Java default `false`).
When `true`, Admin API emits a startup WARN in addition to the write-time WARN.

---

## Docker Environment Variable Reference

| Spring property | Docker env var | docker-compose default |
|---|---|---|
| `ezkey.admin.connector.delivery.url` | `EZKEY_ADMIN_CONNECTOR_DELIVERY_URL` | *(empty: no connector)* |
| `ezkey.admin.connector.delivery.token` | `EZKEY_ADMIN_CONNECTOR_DELIVERY_TOKEN` | *(empty)* |
| `ezkey.admin.connector.delivery.plain-http-private-network` | `EZKEY_ADMIN_CONNECTOR_DELIVERY_PLAIN_HTTP_PRIVATE_NETWORK` | `false` |
| `ezkey.admin.initial.username` | `EZKEY_ADMIN_INITIAL_USERNAME` | `admin.docker` |
| `ezkey.admin.initial.email` | `EZKEY_ADMIN_INITIAL_EMAIL` | `admin@ezkey.local` |
| `ezkey.admin.initial.first-name` | `EZKEY_ADMIN_INITIAL_FIRST_NAME` | `Admin` |
| `ezkey.admin.initial.last-name` | `EZKEY_ADMIN_INITIAL_LAST_NAME` | `Docker` |
| `ezkey.admin.mfa.bootstrap.credentials-output-mode` | `EZKEY_ADMIN_MFA_BOOTSTRAP_CREDENTIALS_OUTPUT_MODE` | `full` |
| `ezkey.admin.mfa.bootstrap.enrollment-expiration-hours` | `EZKEY_ADMIN_MFA_BOOTSTRAP_ENROLLMENT_EXPIRATION_HOURS` | `24` |
| `ezkey.organization.name` | `EZKEY_ORGANIZATION_NAME` | `Ezkey System` |
| `ezkey.organization.description` | `EZKEY_ORGANIZATION_DESCRIPTION` | `Ezkey MFA instance for your organization` |
| `ezkey.organization.about-url` | `EZKEY_ORGANIZATION_ABOUT_URL` | *(empty)* |
| `ezkey.qr.auth-base-url` | `EZKEY_QR_AUTH_BASE_URL` | *(empty)* |
| `ezkey.audit.integrity.instance-id` | `EZKEY_INSTANCE_ID` | `admin-api` |
| `ezkey.trusted-proxies.cidrs` | `EZKEY_TRUSTED_PROXIES_CIDRS` | *(see compose; comma-separated CIDRs)* |
| `ezkey.trusted-proxies.required` | `EZKEY_TRUSTED_PROXIES_REQUIRED` | `false` (direct ports); `true` on Lightsail / `--with-proxy` |
| `ezkey.trusted-proxies.trust-cloudflare-connecting-ip` | `EZKEY_TRUSTED_PROXIES_TRUST_CLOUDFLARE_CONNECTING_IP` | `false` |
| `ezkey.admin.cors.allowed-origins` | `EZKEY_ADMIN_CORS_ALLOWED_ORIGINS` | *(unset)* |
| `ezkey.admin.cors.allow-credentials` | `EZKEY_ADMIN_CORS_ALLOW_CREDENTIALS` | *(unset)* |
| `ezkey.admin.auth.browser-session-cookie-enabled` | `EZKEY_ADMIN_AUTH_BROWSER_SESSION_COOKIE_ENABLED` | *(unset)* |
| `ezkey.admin.auth.browser-session-cookie-name` | `EZKEY_ADMIN_AUTH_BROWSER_SESSION_COOKIE_NAME` | *(unset)* |
| `ezkey.admin.auth.browser-session-cookie-secure` | `EZKEY_ADMIN_AUTH_BROWSER_SESSION_COOKIE_SECURE` | *(unset)* |
| `ezkey.admin.auth.browser-session-cookie-same-site` | `EZKEY_ADMIN_AUTH_BROWSER_SESSION_COOKIE_SAME_SITE` | *(unset)* |
| `ezkey.admin.auth.browser-csrf-cookie-name` | `EZKEY_ADMIN_AUTH_BROWSER_CSRF_COOKIE_NAME` | *(unset)* |
| `ezkey.admin.auth.browser-csrf-header-name` | `EZKEY_ADMIN_AUTH_BROWSER_CSRF_HEADER_NAME` | *(unset)* |

---

## Security Checklist (Production)

1. Set `ezkey.admin.initial.username` to a real individual's identity — not `admin`.
2. Set `ezkey.admin.mfa.mode=prod` to enforce MFA for all admin logins.
3. Set `ezkey.admin.mfa.bootstrap.auto-enrollment=false` or `credentials-output-mode=RECOVERY_PRIMARY`.
4. Set `ezkey.admin.bootstrap.export.enabled=false` unless Docker clean-start automation is needed.
5. Configure `ezkey.trusted-proxies.cidrs` when Admin API is behind a reverse proxy.
6. For split UI/API hosting, set `ezkey.admin.cors.allowed-origins` to the Admin UI origin(s); align CSP `connect-src` on the static host.
7. If using the HttpOnly browser session cookie, set `ezkey.admin.auth.browser-session-cookie-enabled=true`, `ezkey.admin.cors.allow-credentials=true`, keep `SameSite=Strict` unless a documented deployment requires otherwise, and deploy a matching Admin UI build (`VITE_ADMIN_AUTH_USE_HTTP_ONLY_SESSION_COOKIE=true`).
8. Configure `ezkey.encryption.master-key-file` and `ezkey.audit.integrity.hmac-key-file` via volume mounts.

---

## Management port (Actuator)

| Property | Default (IDE) | Docker | Obligation | Description |
|---|---|---|---|---|
| `management.server.port` | `9081` | `9081` | recommandé | Dedicated management port; Actuator is not on `9080`. |
| `management.server.address` | `127.0.0.1` | `0.0.0.0` | recommandé [IDE] | Loopback for IDE/`windows`. Docker profile sets `0.0.0.0` so HAProxy/peers reach the port (#905); local compose publishes `127.0.0.1:9081:9081` on the host. |
| `management.endpoints.web.exposure.include` | `health,info` | `health,info` | recommandé | Product SemVer via `/actuator/info` (`build.version`); `windows` / `docker-dev` also expose `metrics`. Do not expose `env` / `heapdump` / `threaddump`. |

See [`docs/LOCAL_STACK_PORTS.md`](../docs/LOCAL_STACK_PORTS.md). Decision: [ADR-0015](../product-docs/global/architecture-decisions.md#adr-0015-management-port-separation-actuator-javamelody).

---

## JavaMelody (opt-in Docker diagnostics)

JavaMelody is **disabled by default** (`javamelody.enabled=false`). Enable it only via
`./ezkey-tests/clean-start.sh --with-java-melody` (combinable with `--ha`), or on the community /
Lightsail host via `experimental-hybrid/lightsail/docker-compose.javamelody.yml`
(`EZKEY_ENABLE_JAVA_MELODY=true` / `./clean-start.sh --with-java-melody`). Reports are on the
**management port** at `/actuator/monitoring` only (never on the business port). Startup refuses
`javamelody.enabled=true` without `management-endpoint-monitoring-enabled=true`, refuses JM without
`management.server.port`, and refuses equal business/management ports. Community base compose binds
management to `127.0.0.1`; the JM overlay reopens `0.0.0.0` so the collector can scrape. Local
collector UI: `http://127.0.0.1:8088`. Community access is SSH tunnel only
(`Host ezkey-online-metrics`) — see [`docs/lightsail/community-host.md`](../docs/lightsail/community-host.md)
§ Observability and [`docs/SECURITY_POSTURE.md`](../docs/SECURITY_POSTURE.md) § Observability (#846).
Crypto API is out of scope. Operator details: [`docker/README.md`](../docker/README.md) § JavaMelody
collector. Decision: [ADR-0015](../product-docs/global/architecture-decisions.md#adr-0015-management-port-separation-actuator-javamelody).
