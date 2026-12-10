# Enrollment workflow gaps (follow-up backlog)

This note captures product/backend workflows that are **not** covered by generic enrollment metadata editing (`PATCH /api/v1/enrollments/{id}`) or standard lifecycle actions (deactivate, reactivate, revoke, delete).

## Administrator MFA enrollment reset

**Exists today:** Administrators who lose a device use recovery codes → recovery token → `POST /api/v1/admin/enrollments/reset` to unbind and receive new bind credentials. Documented in `docs/ENDPOINT.md` and `docs/ADMIN_UI_RECOVERY.md`.

## General (non-admin) enrollment: device replacement / forced rebind

**Gap:** There is no Admin API equivalent to admin recovery for **arbitrary** integration enrollments (e.g. “unbind this device and issue new proof token + challenge for the same logical user”). Such a change affects cryptographic binding (`device_public_key`, proof token material) and must not be done via free-form metadata edits.

**Product decision (Ezkey):** Revoke stays irreversible. Re-enrolling a REVOKED enrollment has a dedicated action `POST /api/v1/enrollments/{id}/reenroll` with a mandatory reason and a `replaces_enrollment_id` link, because revoke + create left no link and no reason (supersedes "no additional API surface", #1788). The new row gets a new proof token, key pair and challenge. No credential is reused.

**Order matters (#1404):** revoke first, then create. Create refuses a name that a `VERIFIED` enrollment still holds, even deactivated, because the new invitation could never finish verify. A deactivated enrollment blocks authentication already, so revoking it first costs the user nothing.

**Operator guidance:** The re-enroll reason is mandatory even though the action creates a new row rather than destroying one: it is a sensitive re-issue, and the audit row is the link an operator reads later. The reason is best-effort at rest because `AuditLogService.log` swallows a failed write (#1767, #1788). A same-name pending invitation on the integration is a best-effort 409, not the per-source lock (#1788).
