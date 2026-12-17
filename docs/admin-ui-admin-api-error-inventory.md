# Admin UI — Admin API RFC 9457 `type` inventory (Phase 2 quick wins)

This document lists `https://ezkey.io/problems/...` URIs emitted by **ezkey-admin-api** that the Admin UI may surface. It classifies each type for i18n:

- **Static `detail` (quick win):** A single stable English `detail` from production code paths, or a fixed exception message. Safe to prefer curated **en**/**fr** strings when policy allows.
- **Dynamic `detail`:** Message includes variable data (IDs, names, counts). **Do not** prefer generic i18n over `detail` when specifics matter; templating is a follow-up.
- **Parameterized problems (RFC 9457 extension):** Some responses include a **`parameters`** object (JSON) alongside `type`, `title`, `status`, and `detail`. Keys are **camelCase**; values are **scalars** (string, number, or boolean) suitable for client-side interpolation. The Admin UI maps `type` to `errors.*` keys and passes `parameters` into i18next (see [`getTranslatedApiError`](../ezkey-admin-ui/src/lib/api-error-i18n.ts)). English **`detail`** remains a fallback for logs and clients that ignore `parameters`.
- **Keys in UI:** All listed types have entries under [`ezkey-admin-ui/src/locales/en/errors.json`](../ezkey-admin-ui/src/locales/en/errors.json) (and `fr`) for fallback when `detail` is absent and for types where `getTranslatedApiError` prefers the catalog (see [`api-error-i18n.ts`](../ezkey-admin-ui/src/lib/api-error-i18n.ts)).

## Prefer curated locale over non-empty `detail`

These are allowlisted in `shouldPreferI18nOverDetail` because messages are fixed and redundant with the catalog:

| `type` (suffix) | Notes |
| ----------------| ----- |
| `authentication/*` | Pilot coverage |
| `admin/rate-limit-exceeded` | Fixed filter detail (#1621). Login and passwordless-wait show the login-page warning instead of this catalog string. Other screens use `errors.admin.rate-limit-exceeded` so the English `Retry-After` detail is not shown. |
| `domain/integration-has-enrollments` | Fixed `IntegrationHasEnrollmentsException` message |
| `domain/pending-encryption-key-exists` | Fixed message from key introduction path |
| `domain/encryption-rotation-disabled` | Fixed message when `ezkey.encryption.rotation.enabled` is false |
| `domain/encryption-reencryption-disabled` | Fixed message when `ezkey.encryption.reencryption.enabled` is false |
| `domain/integrity-validation-disabled` | Fixed message when `ezkey.audit.integrity.nightly.enabled` is false |
| `domain/integrity-async-job-busy` | Fixed message when Integrity async slot or heavy-crypto gate is busy (async start + report GETs + operator retroactive POST + seal-archive pre-verify #781); response includes `Retry-After: 60` |
| `domain/heavy-action-busy` | Fixed message when a re-encryption trigger finds the cross-replica heavy-action slot held (#791); `busyHolder` names the holder; response includes `Retry-After: 60` |
| `integration/system-integration-auto-accept` | Single fixed message; 409 on `POST /integrations/{id}/auto-accept` for the system integration (#1892). The Admin UI locale entry arrives with slice 4 |
| `enrollment/system-integration-create-not-allowed` | Single fixed message |
| `enrollment/active-verified-enrollment-exists` | Single fixed message; `parameters.existingEnrollmentId` (#1404) |
| `enrollment/deactivated-enrollment-holds-name` | Single fixed message; `parameters.existingEnrollmentId` (#1404) |
| `enrollment/cannot-delete-with-history` | Single fixed message |
| `enrollment/cannot-delete-linked-as-admin` | Single fixed message. Shared by delete and re-enroll; the type still says "delete". Re-enroll does not add a second type (#1788) |
| `enrollment/reenroll-source-not-revoked` | Curated locale wins over `detail`: the server detail names the current status enum, which the UI must not show (#1788) |
| `enrollment/reenroll-replacement-pending` | Single fixed message; `parameters.existingEnrollmentId` (#1788) |
| `enrollment/reenroll-pending-name-conflict` | Best-effort same-name refusal; `parameters.existingEnrollmentId` (#1788) |

## Catalogued types with dynamic or variant `detail` (detail wins when present)

| Category | Examples |
| -------- | -------- |
| `admin/*` | `invalid-argument` often includes duplicate name / validation specifics |
| `authorization/*` | Limits, tenant messages vary |
| `domain/integration-code-already-exists` | Includes code and tenant name |
| `domain/api-key-limit-exceeded` | Includes limit and integration id |
| `domain/auth-attempt-state-conflict` | Multiple reason strings |
| `domain/integration-lifecycle-state`, `domain/system-integration-lifecycle` | State-specific text |
| `enrollment/enrollment-inactive` | May include enrollment id / status |
| `enrollment/self-revocation-not-allowed` | Revoke vs delete wording |
| `enrollment/system-integration-revocation` | Revoke-all vs deactivate-all wording |
| `validation/*` | Bean validation / request specifics |
| `admin-provisioning/*` | Mostly static per `type` suffix; some `invalid-request` paths use `e.getMessage()` |

## Parameterized `type` values (`parameters` extension)

| `type` (suffix) | `parameters` | Notes |
| ----------------| --------------| ----- |
| `admin-provisioning/global-admin-limit-reached` | `maxGlobalAdmins` (number) | Creating a global admin when the active global admin count is at the configured maximum |

## Maintenance

When adding a new problem `type` in **ezkey-admin-api**, add matching keys under `errors` in **en** and **fr**, and update this table if the type is user-visible from the Admin UI.

## Peripheral API problem types (`Auth API` / `Integration API`)

These URIs originate from **`ezkey-auth-api`** / **`ezkey-integration-api`** (mobile + machine clients), not **`ezkey-admin-api`**.

| Stable `type` URI suffix | Typical HTTP status | Typical consumer | Translation posture |
|---|---|---|---|
| `system/audit-chain-heartbeat-degraded` | `503 Service Unavailable` | Mobile MFA polling (`Auth API /pending`), Integrations minting MFA attempts (`Integration API POST /auth-attempts`) | **Admin UI catalogs usually omit** unless we later surface delegated integration telemetry — track server logs + alerts (`AUDIT_CHAIN_HEARTBEAT_STALE`) + lifecycle incidents (`/api/v1/audit-logs/lifecycle/incidents`). Response includes **`Retry-After` header (60 seconds)** aligned with degraded guidance. |

See [`docs/AUDIT_LOG_INTEGRITY.md`](AUDIT_LOG_INTEGRITY.md) and [`docs/ENDPOINT.md`](ENDPOINT.md) for semantics of heartbeat supervision vs declared gaps.
