# Ezkey Admin API — Agent Notes

This file is intended for coding agents working in `ezkey-admin-api/`.

## Non-negotiables

- All new/updated project content must be **in English**.
- Do not introduce `@Autowired`. Use constructor injection.
- Keep admin authentication **passwordless-only** (no reintroducing password schema).
- Controller authorization is **two checks**, not one annotation — see
  [Authorization at controllers](#authorization-at-controllers).

## Authorization at controllers

`AdminTokenAuthenticationFilter` always grants `ROLE_ADMIN`, then adds
`ROLE_GLOBAL_ADMIN` or `ROLE_TENANT_ADMIN`. `@PreAuthorize("hasRole('ADMIN')")` means
**any authenticated human admin**. It is not tenant isolation and not a Global-only
gate. Reviewers must still look for the function split and the object split. A new
`GET /{id}/…` copied from a neighbor that only has the umbrella will fail the same
way as a missing `canAccess*` (enrollment QR) or a missing `GLOBAL_ADMIN` gate
(encryption keys / SEC-017).

- **`ROLE_ADMIN`:** umbrella for every authenticated human administrator. Do **not**
  remove it from the filter unless every `hasRole('ADMIN')` is migrated in the same
  change.
- **Function split (who may call this class of API):** `hasRole('GLOBAL_ADMIN')` on
  platform surfaces (encryption keys, alerts, audit-chain ops, tenant CRUD). Shared
  operator surfaces (enrollments, integrations, API keys, dashboard) may keep the
  umbrella **or** use `hasAnyRole('GLOBAL_ADMIN','TENANT_ADMIN')`. Annotation honesty
  is optional; it is **not** a substitute for the object check.
- **Object split (which row):** `AccessControlService.canAccess*` (or principal
  `tenantId`) on get-by-id and mutations of tenant-owned resources. Required even
  when the annotation names both type roles. A Tenant Admin has `TENANT_ADMIN`;
  `hasAnyRole('GLOBAL_ADMIN','TENANT_ADMIN')` still admits her to enrollment routes.
  The `ezkey-core` loaders (`getById`, `getApiKey`, `revokeApiKey`, `getAll`, `findAll`)
  are **not** that check: they are tenant-blind. Calling one without the object check
  first is a regression (`ezkey-core/AGENTS.md` § Tenant scope of service loaders).
- **Greenfield note:** if assigning authorities from scratch, issue only the two type
  roles (no umbrella). Isolation still is not a Spring role.
- **Cross-tenant deny (hide existence):** get-by-id style reads (JSON, PNG QR,
  onboarding artifacts) return **HTTP 404** with Problem type
  `https://ezkey.io/problems/admin/resource-not-found` when the caller must not see
  the row (foreign tenant or not found). Do not return 200 with a secret, and do not
  404 with `authorization/access-denied` (that re-leaks). Do not prefer 403 for that
  class of endpoint going forward. Enrollment QR already follows HTTP 404
  (`canAccessEnrollment`). **Known debt (do not mass-change in a drive-by):** JSON
  GET/PATCH/revoke still often return empty 403 on `canAccess*` false; API-key get
  after load is 403 when foreign vs 404 when missing; admin GET foreign is 403,
  onboarding/PATCH foreign is 400. Future execution slices may peel those to 404;
  do not document a deliberate JSON-403 vs mutate-404 split as the product story.
- **Object-check dialects:** three live styles; all can be tenant-correct. Do **not**
  add a fourth (an unscoped load like the old QR). `@PreAuthorize` spelling
  (`ADMIN` vs `GLOBAL_ADMIN` vs `ROLE_GLOBAL_ADMIN`) is noise, not a dialect.
  - **Dialect 1 (default on touch):** `AccessControlService.canAccess*` (or
    `canRevokeEnrollment`) after the role gate. New endpoints and methods you open
    use this. Combine with hide-existence: get-by-id style deny → 404. Enrollment QR
    is dialect 1.
  - **Dialect 2 (legacy, valid):** inline `TENANT_ADMIN` + tenant id on integration
    retire/delete (404). Do not copy onto new methods. Do not delete that check
    without putting dialect 1 in the same change. A later hygiene peel may move
    retire/delete to `canAccessIntegration` while keeping 404.
  - **Dialect 3 (service principal):** acceptable when the service already takes
    `AdminPrincipal` and encodes tenant rules (admin provisioning /
    `getAdminOnboarding`). The controller must not skip that call. Do not invent
    `canAccessAdmin` solely for vocabulary. Foreign-admin deny should match
    hide-existence 404 (today GET 403 / onboarding 400 is known debt).

Do not drop an object check because the annotation looks precise. **Settled
2026-08-20:** keep issuing `ROLE_ADMIN`. Do not remodel assignment or drop the
umbrella from the filter. Annotation honesty (`hasAnyRole('GLOBAL_ADMIN','TENANT_ADMIN')`)
is optional later hygiene and is **not** a substitute for the object check. Provenance:
campaign `product-docs/global/hygiene/java-controller-role-validation/2026-08-16-pass-1.md`.
Proposed elevation to the global ADR log (confirm/challenge): **ADR-0013** and pack
`product-docs/global/decisions/2026-09-16-admin-role-umbrella/`.

## Enrollment QR payload

Enrollment and admin-onboarding QR codes are **JSON** from `QrCodePayloadService`
(`enrollmentProofToken`, `authUrl`). The enrollment id is not an invitation field (ADR-0019). `authUrl` comes from
`ezkey.qr.auth-base-url` (`EZKEY_QR_AUTH_BASE_URL`), required (#1300): `QrAuthBaseUrlStartupCheck`
refuses to start without it and `QrCodeProperties#requireAuthBaseUrl` is the one validator. Never omit
the field. Do **not** revert the generator to pipe-only. Do **not** add a URL
shortener. Canon: [`docs/ENDPOINT.md`](../docs/ENDPOINT.md) (search `ezkey.qr.auth-base-url`).

## Admin session tokens (opaque, not JWT)

Admin sessions are **opaque DB-backed** tokens (`ezkey_admin_tokens`, lookup by
`bearer_token_hash`). Revocation is immediate (`active = false`). Do **not** introduce JWT for
admin sessions: Ezkey is not an IdP, and revocation would still need server state. Stay on a
**single** session token; do **not** add an OAuth Access/Refresh pair. Idle-extend is sliding TTL
(`ezkey.admin.token.expiration-hours`, default 2h) on each validated request — not a second token.
Browser delivery is Mode A Bearer vs Mode B HttpOnly cookie —
[`docs/admin-ui-security.md`](../docs/admin-ui-security.md). Hash-only precedent: ADR-0007 in
[`product-docs/global/architecture-decisions.md`](../product-docs/global/architecture-decisions.md).

## Where the “truth” lives

- **Migrations (Flyway)**: `ezkey-core/src/main/resources/db/migration/`
  - Initial global admin + system tenant are created in `V1__core_domain_and_multi_tenant.sql` (consolidated migrations).
- **Initial global admin identity**: `org.ezkey.admin.service.InitialGlobalAdminService`
- **Admin MFA bootstrap** (system integration + enrollment + recovery codes):
  `org.ezkey.admin.service.AdminBootstrapService`
- **Organization/system tenant config**: `org.ezkey.admin.config.OrganizationProperties`

## Bootstrap invariants (high-signal)

- The migration creates a placeholder global admin (`username = 'admin'`).
- On startup, the placeholder is updated to the configured identity:
  - `ezkey.admin.initial.username`
  - `ezkey.admin.initial.email`
  - `ezkey.admin.initial.first-name`
  - `ezkey.admin.initial.last-name`
- `AdminBootstrapService` creates:
  - a system integration (`isSystemIntegration=true`)
  - a global admin enrollment (EC P-256 keys)
  - recovery codes (hashed in DB; plain text is only available at generation time)
- Recovery-code **regenerate** (`POST /api/v1/admins/{id}/recovery-codes/regenerate`) is a **full
  replace**: unused codes from the previous set are invalidated immediately. Do not add a top-up
  API. Plaintext codes appear only in the generation HTTP response.
- **Reissue activation code** (`POST /api/v1/admins/{id}/activation-code/regenerate`): Global Admin
  only; target must be `PENDING_ACTIVATION`, active, and have no first enrollment. Previous unused
  codes are invalidated. Do not use deactivation or enrollment reset for a lost unused activation
  code.
- **Consume vs reactivate:** first-time onboarding is unauthenticated
  `POST /api/v1/admin/auth/activate`. Operator reactivation of a deactivated admin is
  `POST /api/v1/admins/{id}/activate`. Do not collapse those paths.
- Bootstrap log/export policy: `ezkey.admin.mfa.bootstrap.credentials-output-mode` — `full` (default; proof token + challenge + ASCII QR in logs by design; recovery codes only in `bootstrap-credentials.json` at `0600`) vs `recovery_primary` (no enrollment secrets in logs; recovery codes only in the credentials file).
- Bootstrap credentials path: native `mvn spring-boot:run` and default/`windows` profiles use `${user.home}/.ezkey/bootstrap/bootstrap-credentials.json` (never `/var/lib/ezkey` outside Docker). Docker profiles keep the volume path. `ezkey.admin.bootstrap.export.allow-non-posix-permissions` defaults `false` and is **absent** from default/Docker/prod overlays (fail-closed without POSIX `0600`); **`windows` profile sets `true`** (startup WARN + write-time WARN). Never enable on Docker/prod.
- Bootstrap enrollment TTL: `ezkey.admin.mfa.bootstrap.enrollment-expiration-hours` (default **24**, minimum **1**). Bind after expiry is refused; re-issue via recovery code → recover → reset enrollment (reset refreshes `expiresAt` for the **bootstrap** initial global admin only). After bind, Admin API (not Auth API) strips proof token/challenge from `bootstrap-credentials.json`; delete the file once recovery codes are stored safely. Auth API must not mount the credentials volume.
- **Bootstrap transaction:** the transaction is owned by `LockingTaskExecutor` (`TransactionTemplate`), not by an annotation on `bootstrapAdminMfa()`. Keep the lock-conflict retry loop in `bootstrapAdminMfa()` outside any transaction: inside one, every retry would fail with `25P02`. See `docs/plan/JPA_TRANSACTION_DESIGN_NOTES.md`.
- **Bootstrap startup order:** `ApplicationReadyEvent` listeners must keep keyset empty-table sync (`ApplicationReadyStartupOrder.KEYSET_SYNC`) before MFA bootstrap. Enrollment insert writes `*_encryption_key_id` FKs; a missing `ezkey_encryption_key` row fails clean-start.
- **Bootstrap lock conflict (#1766):** a `40P01`/`55P03` during the bootstrap transaction (partition `ATTACH` holds the same tables in the opposite order) rolls it back, and `bootstrapAdminMfa()` retries the whole transaction 3 times, then fails startup. The admin update is `saveAndFlush`ed before the credentials file export and the credentials log, so no lock conflict can follow the export (a non-lock failure at commit still can). Keep that order. Decision: [`docs/HA-JOB-COORDINATION.md`](../docs/HA-JOB-COORDINATION.md).
- **ShedLock / HA:** Admin API enables ShedLock (`ShedLockConfiguration`). Scheduled jobs use
  `@SchedulerLock`; startup bootstrap shares lock name `ADMIN_STARTUP_BOOTSTRAP`. Table:
  `ezkey_shedlock` (Flyway V5). Strategy: [`docs/HA-JOB-COORDINATION.md`](../docs/HA-JOB-COORDINATION.md);
  local multi-instance exercise: [`docker/README-HA.md`](../docker/README-HA.md).

## Tenant-scoped list endpoints

Operator collection lists use **automatic tenant filtering from the principal** (same pattern as
integrations/enrollments): **one** `GET /api/v1/{resource}` — TenantAdmin sees own tenant only;
GlobalAdmin sees all (optional `tenantId` query where documented, e.g. `GET /api/v1/admins`). Do
**not** invent path-shaped alternatives like `/admins/tenant/{tenantId}` or `/me/peers` for listing.

## Admin MFA credentials vs enrollment GET

Admin MFA enrollments bind to the **system integration** (system tenant). `GET /api/v1/enrollments/{id}`
authorizes via **enrollment → integration → tenant**, so a Tenant Admin gets **403** on admin MFA
rows. Use `GET /api/v1/admins/{id}/onboarding` and `/onboarding/qrcode` (authorize **admin → tenant**).
`GET /enrollments/{id}` remains correct for enrollments on the Tenant Admin’s **own** integrations.
Canon: [`docs/ENDPOINT.md`](../docs/ENDPOINT.md) § When to Use Admin Onboarding API vs Enrollment API.

## Idempotent / bulk no-op

Routine lifecycle actions that match zero eligible records are **200** with a summary (`affectedCount`,
`skippedCount`, `noOp`), not an error. Skip success audit when nothing changed. High-sensitivity
ops (encryption keys / re-encryption) may still audit intent. UI must not claim work that `noOp`
says did not happen. Canon: `docs/ENDPOINT.md` § Bulk enrollment lifecycle.

## Tenant deactivation and update

`Tenant.active` is the runtime master switch (`TenantService.ensureTenantActive`). Do **not**
cascade inactive onto child integrations, enrollments, or API keys. The system tenant cannot be
deactivated **or updated**. `PUT /api/v1/tenants/{id}` is **partial** (null fields ignored) — do
**not** add PATCH or JSON Patch. Canon: [`docs/LIFECYCLE_GOVERNANCE.md`](../docs/LIFECYCLE_GOVERNANCE.md)
§3.1; [`docs/ENDPOINT.md`](../docs/ENDPOINT.md) tenant update/deactivate.

## List / search endpoints are paginated

Admin operator **list** and **search** endpoints return Spring Data `Page<T>` with `Pageable`
(`page`, `size`, `sort`) — not an unpaginated `List`. How-to and response shape:
[`docs/PAGINATION_GUIDELINES.md`](../docs/PAGINATION_GUIDELINES.md). Admin UI consumers use
`usePaginatedFromOrval` + `PaginatedTable` (see `ezkey-admin-ui/AGENTS.md`). Do not reintroduce
full-collection `List` responses for console list screens.
Page size: default 20, maximum 100 (`AdminPaginationConfig.MAX_PAGE_SIZE`); `size > 100` is a 400
`page-size-exceeded` problem, not a silent clamp (#1586 E1).

## Admin API CORS (browser split origins)

Prefix `ezkey.admin.cors.*` — see [`CONFIGURATION.md`](CONFIGURATION.md) §11. Empty
`allowed-origins` means CORS is **off** (same-origin Caddy / clean-start). Set explicit UI origins
for Cloudflare Pages → Admin API; pair `allow-credentials` with Mode B HttpOnly cookies
(`docs/admin-ui-security.md`). Do **not** add browser CORS to Auth API or Integration API.

## Logging and secrets

- **Never** log plaintext recovery codes, admin login challenge codes, temporary recovery tokens, bearer tokens, bootstrap admin email addresses, or raw cryptographic signatures used as proof material. If operators need correlation, log **non-secret** identifiers only (e.g. `enrollmentId`, `authAttemptId`, username). Enrollment reset and onboarding secrets belong in **HTTP responses** only.
- The **only** deliberate exception is optional one-time **bootstrap** bind-material output (`AdminBootstrapService` in `full` mode): enrollment proof token, challenge, and ASCII QR may appear in startup logs. Recovery codes must go to `bootstrap-credentials.json` (`0600`) only. Do not copy that pattern into request/response handlers or enrollment services.

## Running and testing

- Run module:

```bash
mvn spring-boot:run -pl ezkey-admin-api
```

- Safe first validation after Java changes in this repo (from the repository root):

```bash
mvn spotless:apply
mvn checkstyle:check
mvn clean
mvn install -DskipTests
```

- Targeted follow-up tests after the baseline succeeds:

```bash
mvn test -pl 'ezkey-admin-api,!ezkey-tests'
```

## When changing endpoints / DTOs

- Keep REST semantics consistent with `docs/ENDPOINT.md`.
- Update any Bruno collection folders if they are impacted (`bruno/`).
- Prefer adding focused docs to an existing README rather than creating a new `.md`.
- **OpenAPI spec files under `specs/` are generated.** Do not edit `specs/**/openapi-spec.json`, dispatched copies (e.g. Admin UI), or other generated spec files manually. For contract-changing work, the default close-out is: Java + tests → clean-start → `scripts/update-specs.sh` → regenerate clients; for this module alone, `scripts/update-specs.sh --admin-from-build` replaces the clean-start (CI fails on drift, #698). See `.cursor/rules/openapi-specs.mdc`.
