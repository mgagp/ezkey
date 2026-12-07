# Admin login audit actions (SIEM / operations)

Ezkey records **Admin API** authentication steps in the audit log (`event_type` = `ADMIN_LOGIN`). The **`event_action`** string is the stable field for filters, exports, and SIEM rules.

## Current action strings

| `event_action` | Typical `event_status` | When |
|----------------|------------------------|------|
| `login_success` | SUCCESS | Historical rows only: the single-call blocking `/login` was removed (#1648). |
| `login_mfa_requested` | SUCCESS | `/login` returned `status: pending` and created an MFA attempt (not a full session yet). |
| `login_mfa_session_issued` | SUCCESS | `/passwordless-wait` completed and issued a bearer session. |
| `login_mfa_expired` | FAILURE | `/passwordless-wait` ended: attempt expired or was cancelled. |
| `login_mfa_rejected` | FAILURE | Device rejected the request. |
| `login_mfa_timeout` | FAILURE | No device response within the wait window (HTTP 408 class outcome). |
| `login_mfa_challenge_mismatch` | FAILURE | The device signed a response, but the code entered on it did not match (attempt `INVALID`, HTTP 400 `challenge-mismatch`, #1465). |
| `login_mfa_invalid_signature` | FAILURE | **Legacy** — older rows only: the same wrong-code-on-device case, mislabelled before #1465. |
| `login_mfa_invalid_challenge` | FAILURE | The `challengeCode` sent to `/passwordless-wait` was missing, unexpected or did not match the attempt (HTTP 401, before any device outcome). |
| `login_mfa_error` | ERROR | Unexpected processing failure (including bad `authAttemptId` / admin link when applicable). |
| `login_session_issuance_refused` | FAILURE | The device approved, but the final database revalidation found the administrator, its enrollment or its tenant no longer operational (#1586). The client gets the generic 401 `invalid-credentials`; `error_message` holds the internal reason (`ADMIN_NOT_OPERATIONAL`, `ENROLLMENT_NOT_OPERATIONAL`, `TENANT_NOT_OPERATIONAL`). |
| `login_refused_before_mfa` | FAILURE | `/login` refused the username before MFA (unknown, inactive, pending activation, tenant deactivated, no bound device). The client gets the anti-enumeration decoy, a pending response that ends like an unanswered attempt; no MFA request exists. `error_message` holds the internal reason; `auth_attempt_id` stays null (#1586 A10). |
| `login_refused_attempt_cap` | FAILURE | `/login` refused an eligible administrator because 3 attempts are already waiting (HTTP 409 `auth-attempt-pending-exists`, ADR-0021). An unknown name refused the same way is recorded as `login_refused_before_mfa`. |
| `login_failure` | FAILURE | Unexpected response status from `/login` (should be rare). |
| `login_pending` | SUCCESS | **Legacy** — older rows only; new pending flows use `login_mfa_requested`. |

## Correlation with the auth attempt

Every `ADMIN_LOGIN` row of the two-call flow carries `auth_attempt_id` (#1477):
`login_mfa_requested` takes the `authAttemptId` returned by `/login`, and the `/passwordless-wait`
rows (`login_mfa_session_issued` and every `login_mfa_*` failure or error) take the
`authAttemptId` of the request when it resolves to an admin login attempt. When it does not
(unknown id, or an attempt that is not an admin login), the column stays null and
`event_details` reads `Unresolved authAttemptId: <id>`, so an unauthenticated caller cannot tie an
admin-login row to an unrelated attempt. A SIEM joins them to the `AUTH_ATTEMPT_PENDING` and
`AUTH_ATTEMPT_RESPOND` rows of the same attempt on that field instead of on time. Rows written
before this change have it null. Historical `login_success` rows and `login_failure` do not carry it.

## Semantics: SUCCESS vs FAILURE vs ERROR

- **SUCCESS** — The audited **step** completed as intended (including `login_mfa_requested`: the server accepted creation of the MFA request).
- **FAILURE** — Expected business or terminal outcome (expired MFA, rejected, invalid challenge, etc.).
- **ERROR** — Unexpected exception while handling the request; correlate with application logs.

## Cutover note for `login_pending`

Existing databases may still contain `event_action = login_pending`. New events from pending `/login` responses use **`login_mfa_requested`**. Queries that must match both should use `event_action IN ('login_pending', 'login_mfa_requested')` during a transition period.
