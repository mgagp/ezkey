# Ezkey Auth API — Agent Notes

This file is intended for coding agents working in `ezkey-auth-api/`.

## Non-negotiables

- All new/updated project content must be **in English**.
- Do not introduce `@Autowired`. Use constructor injection.
- Auth-API is consumed by **mobile devices** (React Native). Never break the
  `EnrollmentBindResponseDto` or `AuthAttemptPendingResponseDto` contracts without coordinating
  with mobile clients.
- **Errors:** HTTP **4xx/5xx** use **RFC 9457** `ProblemDetail` (`application/problem+json`). Map named
  exceptions in `GlobalExceptionHandler` with **safe** `detail`/`title` strings from
  `AuthApiProblemCatalog` — never copy `Throwable#getMessage()` to the client for security-sensitive
  flows. OpenAPI references `ProblemDetail`; generated specs under `specs/` (and dispatched
  copies) are produced by `scripts/update-specs.sh` after a clean start. When this task changes
  the Auth API contract, run that refresh as part of close-out (see
  `.cursor/rules/openapi-specs.mdc` and root `AGENTS.md`); never hand-edit generated spec files.

## Module responsibilities

| Endpoint | Purpose |
|---|---|
| `GET /api/v1/public/instance-info` | Unsigned public metadata (operators / probes / Bruno `g0`). Same JSON as Admin API. **Not** the official mobile display path. |
| `POST /api/v1/enrollments/bind` | Device claims an enrollment slot (read-once guarantee) |
| `POST /api/v1/enrollments/verify` | Device completes enrollment with crypto keys |
| `POST /api/v1/enrollments/instance-info` | Integration-signed installation branding for enrolled clients (official mobile display path) |
| `POST /api/v1/auth-attempts/pending` | Device polls for a pending auth request |
| `POST /api/v1/auth-attempts/respond` | Device responds (accept/reject) to auth request |

## Running and testing

```bash
# Run module
mvn spring-boot:run -pl ezkey-auth-api

# Safe first validation after Java changes in this repo (from the repository root)
mvn spotless:apply
mvn checkstyle:check
mvn clean
mvn install -DskipTests

# Targeted follow-up tests after the baseline succeeds
mvn test -pl 'ezkey-auth-api,!ezkey-tests'
```

---

## Integration loading in the bind flow

`Integration` has flat `name` and `description` columns on `ezkey_integration` (V7 removed the
historical `ezkey_integration_i18n` table). `EnrollmentBindService.loadIntegration()` uses
standard `integrationRepository.findById()` — there is no i18n child collection to fetch.
`POST /api/v1/enrollments/bind` accepts only `enrollmentId` and `enrollmentProofToken`. Do **not**
reintroduce `language` on the bind body: there is no server-side locale negotiation, and unknown
JSON properties are ignored (that recreates doc/client drift).

For audit tenant resolution on bind/verify/pending/respond, controllers use
`resolveTenantIdForAudit`: if the enrollment is an **admin MFA** enrollment, use the **admin’s
tenant** (so Tenant Admins see onboarding/auth events for their peers); otherwise fall back to the
integration’s tenant via `resolveTenantId()` / `findTenantIdByIntegrationId` (scalar projection —
no full `Integration` load). Keep a **single** system integration for all admin MFA — do **not**
invent per-tenant “system” integrations to fix audit visibility.

---

## Audit logging

All enrollment and auth-attempt endpoints write to `ezkey_audit_log` via `AuditLogService`. The
API name to use in this module is `ApiName.AUTH_API`. Errors thrown from the service layer are
caught, logged, and re-thrown — the audit log is the primary observability mechanism.

## Security invariants

- Challenge-code direction / MFA fatigue / number matching →
  [`docs/SECURITY_POSTURE.md`](../docs/SECURITY_POSTURE.md) § Challenge-code direction
  (Decision #960), amended by
  [ADR-0021](../product-docs/global/architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist)
  (#1646: the code selects the attempt, attempts coexist, codes travel one way only).
- Enrollment bind has a **read-once guarantee**: once bound, the proof token cannot be reused.
  The `findAndLockUnreadById` native query enforces this with `SELECT FOR NO KEY UPDATE`.
- Device public keys are uniqueness-checked by SHA-256 hash (`Enrollment.devicePublicKeyHash`)
  to prevent replay attacks across enrollments.
- **Pending endpoint**: Each request must present a valid signature over `deviceProofToken`. The
  device proof token is **persisted only when a pending attempt is claimed** (200). On **204** (no
  pending), nothing is stored—the same signed token may be reused on later polls until a claim
  occurs; see `AuthAttemptPendingService` Javadoc and `docs/ENDPOINT.md`.
- **Allowlist guard (#1620):** `AuthApiAllowlistGuardTest` compares `SecurityConfig`'s permit-all
  list with the controllers and the OpenAPI spec. A mobile route that is not allowlisted, or an
  allowlisted route that no longer exists, fails the test. Anything outside the list, including
  `/error`, is 403.
- **Respond endpoint**: Invalid device signature or missing device key → generic **409**
  `auth-attempt-state-conflict` with **no** status transition (#912); wrong challenge after a valid
  device signature still marks **INVALID** (conditional on `READ`). The per-`authAttemptId` budget
  (default 1 / 5 min) is consumed only after a valid device signature. The IP ceiling counts
  unproven calls and is refunded once ownership is proven (#918).
- **Verify endpoint**: No enrollment status change until the signature verifies over the
  server-built payload that includes the stored proof token (#1024). A key supplied in the request
  is not that proof. Unknown id, non-`BOUND`, and a bad signature leave the row unchanged. After
  proof, a wrong challenge still invalidates (one-shot). Rate limit is per client IP only; there is
  no shared verify bucket.
- **Pending endpoint rate limit**: with `enrollment-id`, the per-enrollment budget is consumed only
  after a valid proof token and device signature, using the enrollment located by that proof token.
  The filter does not key on the body `enrollmentId` (#1124). Unproven calls use the IP ceiling.
- **Device UX for auth attempts:** Approve and Deny only (`POST /respond`). There is **no**
  device-initiated cancel. Closing or ignoring the prompt leaves `PENDING`/`READ` until TTL; the
  **Admin API** `AuthAttemptExpiryScheduler` persists `EXPIRED` (see `docs/ENDPOINT.md` cancel /
  TTL notes and `ezkey.auth-attempt.expiry-scheduler.*`). Explicit cancel belongs to Admin /
  Integration API callers.
- The `EnrollmentController.resolveTenantId()` fallback uses
  `integrationRepository.findTenantIdByIntegrationId()` (scalar projection) — it does not load a
  full `Integration` entity. Prefer `resolveTenantIdForAudit` at audit call sites (admin MFA
  tenant first).
