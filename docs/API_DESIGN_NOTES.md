# API Design — Inconsistencies Worth Investigating

## 1. Enrollment field naming redundancy

Every field on the Enrollment DTO is prefixed with `enrollment`: `enrollmentId`, `enrollmentName`,
`enrollmentStatus`, `enrollmentActive`. No other entity does this — `Integration` uses `id`, `code`,
`active`. This adds noise and makes mapping/display code more verbose. Worth considering a DTO
normalization pass on the backend.

## 2. Two distinct codes both named "challenge"

| Current name | Role | Suggested name |
|---|---|---|
| `challengeCode` / `authAttemptChallenge` / `authAttemptChallengeResponse` | Code of one sign-in request (2 digits by default): shown on the initiating screen, typed on the device, where it selects the request ([ADR-0021](../product-docs/global/architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist)) | `signInCode` |
| `enrollmentChallenge` / `challengeResponse` | Binding code (6 digits, e.g. `654321`) typed once, at device enrollment | `enrollmentBindingCode` |

The naming does not distinguish the two roles. A rename is a contract change; none is planned.

## 3. `enrollmentProofToken` optionality unclear

The field is `enrollmentProofToken?: string` (optional) in the DTO. It is present in the CREATE
response, but it is unclear whether the GET by ID also returns the full token or a masked/redacted
version after binding completes. If it is omitted after binding, the UI's "Copy Token" feature would
silently show nothing to the admin. Worth confirming the contract.

## 4. No aggregate stats endpoint — dashboard requires 10+ round-trips

The dashboard currently fires 10 parallel `size=1` queries just to get counts. A single
`GET /api/v1/dashboard/stats` endpoint returning all tenant metrics in one payload would be far more
efficient and simpler to maintain. This is a **Phase 3 candidate**.

## 5. ~~`Integration.logo` is in the model but unused~~ [RESOLVED by Phase 1]

Logo was removed from the integration model in the Flatten Integration Entity work.

## 6. ~~`api.delete()` and 204 No Content~~ [RESOLVED]

`fetchApi` returns early on `204` and non-JSON bodies.

## 7. ~~Integration i18n adds complexity~~ [RESOLVED by Phase 2]

Integration now has a single `name` and optional `description` on the entity and DTOs; the
`ezkey_integration_i18n` table was removed.

---

**Priority summary:** Item 3 is the most likely to cause an observable bug at runtime.
The others are design quality issues that won't block functionality but will accumulate as
maintenance friction.
