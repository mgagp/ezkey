# JPA Transaction Design Notes

Brief design notes for JPA transaction and persistence context usage in Ezkey. Intended to prevent recurring issues and guide future audits.

---

## Lessons Learned (Bootstrap / Optimistic Locking Investigation)

### 1. Self-Invocation Bypasses Proxy — Extra Sessions

**Issue:** When a Spring bean calls itself (e.g. `this::privateMethod` or `this.helper()`), the call does not go through the proxy. AOP interceptors such as `@Transactional` are not applied.

**Effect:** Each repository call runs in its own auto-commit session. Shared persistence context is lost. Example: enrollment saved in one session, admin saved in another → `TransientPropertyValueException` because the enrollment is not visible when the admin is flushed.

**Mitigation:** Place `@Transactional` on the entry point (e.g. event listener) so the whole flow runs in one transaction. Avoid passing `this::method` to executors or callbacks when that method must be transactional.

**Future:** Audit for self-invocation patterns that bypass transactional boundaries. Higher risk under multi-thread and high transaction load.

### 1b. ApplicationReadyEvent order vs encryption-key FKs

**Issue:** Moving `KeyRotationService.initializeKeysetSync()` from `@PostConstruct` to `ApplicationReadyEvent` (so `@Transactional` applies) put it in the same listener set as Admin MFA bootstrap. Unordered listeners can run bootstrap first. Enrollment insert then writes `*_encryption_key_id` while `ezkey_encryption_key` is still empty → FK violation, transactional rollback, ShedLock still held, `bootstrap-init` never sees credentials.

**Mitigation:** Shared `@Order` values in `ApplicationReadyStartupOrder`: keyset sync (0), initial global admin (1), MFA bootstrap (2).

---

### 2. Nested @Transactional Anti-Pattern

**Issue:** Multiple service layers each annotated with `@Transactional`. When Service A calls Service B, each creates a transaction boundary. On exception propagation, inner transaction rollback can cause "Transaction Already Rolled Back" and obscure diagnostics.

**Mitigation:** Prefer a single transactional boundary at the top-level use case (controller/facade). Inner services should not declare `@Transactional` unless they explicitly need a separate transaction (e.g. `REQUIRES_NEW` for isolated work).

**Future:** Audit for stacked `@Transactional` across service layers. Document a clear rule (e.g. "transaction at facade only" or "one boundary per request").

---

## Transaction boundary policy (summary)

- **Prefer one clear boundary per use case** (e.g. controller entry or a single facade/service method), unless a **separate** transaction is required (`REQUIRES_NEW` for audit, invalid-state commit, batch isolation, etc.).
- **Do not inject the same service as a proxy** (`@Lazy` self-reference) to work around proxy limits—**split** responsibilities or use a small collaborator / `*TxHelper` when an independent transaction is genuinely needed.
- **`*TxHelper` beans** are acceptable when they encode a **single**, well-named `REQUIRES_NEW` concern; if a helper becomes a grab-bag, prefer a **narrower service** or clearer split (pragmatic, not dogmatic).
- **Self-invocation** (`this.method`, `this::` into executors) **does not** go through the Spring proxy—put `@Transactional` on the **public entry** that actually runs the flow, or move work to another bean.

- **Open the transaction inside a distributed lock, never around it**, so the lock outlives the commit. `LockingTaskExecutor` does this (#1259).
- **A `catch` inside `@Transactional` cannot recover a database error:** the transaction is rollback-only, and PostgreSQL rejects further statements. Recover in a separate transaction, and prove it on PostgreSQL, because H2 can hide this. See [`stabilization-lessons`](../../product-docs/global/hygiene/stabilization-lessons/README.md).

**Baseline inventory (2026-04):** [`SERVICE_LAYER_SPRING_AUDIT_2026-04.md`](SERVICE_LAYER_SPRING_AUDIT_2026-04.md) — sectioned findings for follow-on coding sessions.

**Hygiene refresh (2026-08):** [`../java-transactional-boundaries-assessment-2026-08.md`](../java-transactional-boundaries-assessment-2026-08.md) — self-invocation / `*TxHelper` / placement. **Documented exception:** `AuthAttemptWaitService` plus `AdminAuthAttemptTxHelper` (`REQUIRES_NEW`) so wait can poll a committed pending row for the device respond. That pair confirms the rule; it is not a self-invocation smell. Since #1603 the wait bean polls in short read-only `TransactionTemplate` calls and pauses outside any transaction (the former class-level `NOT_SUPPORTED` still held a connection): [`../SECURITY_POSTURE.md`](../SECURITY_POSTURE.md) § *Waits and database connections*.

---

## Audit TODO

- [x] Scan for self-invocation of `@Transactional` methods (e.g. `this::`, lambdas capturing `this`) — see [`SERVICE_LAYER_SPRING_AUDIT_2026-04.md`](SERVICE_LAYER_SPRING_AUDIT_2026-04.md) §2 (e.g. bootstrap `LockingTaskExecutor` + `this::`).
- [x] Scan for `@Transactional` on multiple service layers in the same call chain — same document §2 and §5 backlog; ongoing review when adding services.
- [x] Document transaction boundary policy (where `@Transactional` is allowed) — **this section** + linked audit.

---

## Implementation Notes (Optimistic Locking / Partial Update — March 2026)

### Phase 0: Version Column + PATCH Admin

**Scope:** Add `@Version` to updatable entities (Tenant, EzkeyAdmin, Enrollment, ApiKey), implement `PATCH /api/v1/admins/{id}` for partial profile update with optimistic locking.

### Issues Encountered

1. **Bootstrap-init broken** — `AdminBootstrapService.bootstrapAdminMfa()` passed `this::doBootstrapAdminMfa` to `LockingTaskExecutor`. The lambda invokes the method on `this`, bypassing the proxy. If `@Transactional` was only on `doBootstrapAdminMfa`, it was never applied. Result: enrollment and admin saved in separate auto-commit sessions → `TransientPropertyValueException` when linking admin to enrollment.
   - **Fix:** Place `@Transactional` on the entry point `bootstrapAdminMfa()` so the entire flow (including the executor’s task) runs in one transaction.

2. **Enrollment status constraint** — `EnrollmentBindService` / `EnrollmentVerifyService` mark expired enrollments as `EXPIRED` via `EnrollmentTxHelper.markExpiredAndEmitAudit()`. V1’s check constraint only allowed `CREATED`, `BOUND`, `VERIFIED`, `INVALID`, `REVOKED`. Constraint violation on `UPDATE`.
   - **Fix:** V45 adds `EXPIRED` to `ezkey_enrollment_enrollment_status_check`.

3. **Entity version defaults** — New `version` columns must have `DEFAULT 0` in migration so existing rows get a valid version. JPA `@Version` expects non-null.

### Test Gaps (Phase 0)

- **Unit:** `AdminProvisioningServiceTest` covers `updateAdmin` (success, stale version, not found). ✅
- **Controller:** `AdminProvisioningControllerTest` — PATCH tests added (success, stale version, not found). ✅
- **Integration:** `AdminProvisioningSecurityTest` — happy path (200) and stale version (409). ✅

### Proposed Next Action

1. **Close Phase 0 test gaps** (before extending to other entities):
   - Add controller-level tests for `PATCH /api/v1/admins/{id}` in `AdminProvisioningControllerTest`.
   - Add at least one integration test in `ezkey-tests` (e.g. happy path + 409 on stale version).
2. **Done (2026-04):** Baseline inventory in [`SERVICE_LAYER_SPRING_AUDIT_2026-04.md`](SERVICE_LAYER_SPRING_AUDIT_2026-04.md).
3. **Phase 1 (future):** Extend partial update + optimistic locking to Tenant, Enrollment, or ApiKey if needed.
