# Auth API Cloudflare schema validation (community)

Manual workflow for Cloudflare **API Shield schema validation** on the Auth API
(`auth-api.ezkey.online`). This is ingress *shape* enforcement (method, path, request body).
It does **not** verify Ed25519 signatures. Cryptographic authority for installation branding
stays on the enrolled client (`POST /api/v1/enrollments/instance-info`).

Authority: `TB-2026-06-02-auth-api-cloudflare-schema-first-slice`,
`I-2026-06-02-openapi-spec-lifecycle-and-cloudflare-validation`.

## What you upload

1. Refresh the host-neutral canonical spec from a running Auth API (after a clean-start when the
   contract changed):

   ```bash
   ./scripts/update-specs.sh --auth-only
   ```

2. Package a deployment-localized artifact (separately runnable; does not change the canonical
   spec). Default is the community host:

   ```bash
   ./scripts/package-auth-api-cloudflare-schema.sh
   # or: --community
   # or: --server https://auth-api.ezkey.online
   # or: EZKEY_AUTH_CLOUDFLARE_SERVER_URL=https://auth-api.ezkey.online ./scripts/package-auth-api-cloudflare-schema.sh
   ```

   Output: `specs/auth-api/deployments/community-cloudflare-openapi.json` with **exactly one**
   server: `https://auth-api.ezkey.online`.

   Cloudflare API Shield accepts **OpenAPI 3.0 only**. The packaging step downlevels the
   canonical 3.1 spec (`type: ["string","null"]` → `type: string` + `nullable: true`) and sets
   `openapi` to `3.0.3`. Do not upload `specs/auth-api/openapi-spec.json` — that 3.1 file fails
   with Cloudflare error 50010.

3. Do **not** hand-edit the JSON. Regenerate it before each upload.

## Operations that must appear once

Cloudflare must list each of these **once**, under `auth-api.ezkey.online` only:

| Method | Path | Notes |
| ------ | ---- | ----- |
| GET | `/api/v1/public/instance-info` | Unsigned, display-only |
| POST | `/api/v1/enrollments/bind` | Enrollment bind |
| POST | `/api/v1/enrollments/verify` | Enrollment verify |
| POST | `/api/v1/enrollments/instance-info` | Integration-signed installation trust surface |
| POST | `/api/v1/auth-attempts/pending` | Device poll |
| POST | `/api/v1/auth-attempts/respond` | Device approve/deny |

If you see the same path twice (localhost plus a public host, or a second public hostname),
the uploaded artifact is not the localized package. Stop and regenerate.

## Cloudflare upload

Preferred path (Git Bash, repo-root `.env` with `CLOUDFLARE_API_SHIELD_TOKEN`):

```bash
./scripts/cloudflare/upload-auth-api-schema.sh --list
./scripts/cloudflare/upload-auth-api-schema.sh --upload --package
./scripts/cloudflare/upload-auth-api-schema.sh --delete <schema-id>
```

Thin alias (same defaults):

```bash
./scripts/cloudflare/upload-auth-api-schema-community.sh --list
./scripts/cloudflare/upload-auth-api-schema-community.sh --upload --package
```

`--list` verifies the zone-scoped token and prints uploaded schemas. `--upload` POSTs
`specs/auth-api/deployments/community-cloudflare-openapi.json` only. `--delete` removes one
schema UUID from `--list` (repeatable). The script never uses `CLOUDFLARE_API_TOKEN`
(Pages) and does not change Block / None mitigation.

Env overrides:
`EZKEY_AUTH_CLOUDFLARE_SCHEMA`, `EZKEY_AUTH_CLOUDFLARE_SCHEMA_NAME`,
`EZKEY_AUTH_CLOUDFLARE_SERVER_URL`, `CLOUDFLARE_ZONE_NAME`.

**Zone:** this community artifact must be uploaded to **ezkey.online**. Set
`CLOUDFLARE_ZONE_NAME=ezkey.online`. If the repo-root `.env` holds `CLOUDFLARE_ZONE_ID`
for the **ezkey.org** zone, unset `CLOUDFLARE_ZONE_ID` for this upload (the id overrides
the name and would publish the community schema on the wrong zone). The upload script
refuses to continue when the resolved zone name is not `ezkey.online`.

Dashboard remains valid for the first bind and for Set action. Labels move; look for
**API Shield** / **Schema validation** on the zone that fronts `auth-api.ezkey.online`.

1. Confirm the six operations above appear once under the packaged hostname only.
2. Confirm **Set action** is **Block** (see below). Upload does not change mitigation.
3. Re-upload the packaged schema whenever the API contract changes. A stale schema under
   **Block** rejects legitimate new shapes at the edge (the request never reaches origin).

### Replace a schema (upload new, then delete old)

When the Auth contract changes on a kept-DB community window (decided per API by the
preflight in [playbook § 4.1](../lightsail/community/UPGRADE-PLAYBOOK.md#41-host-pre-check-read-only-covered-by-the-window-go)):

1. Use **only** `CLOUDFLARE_API_SHIELD_TOKEN`. Unset `CLOUDFLARE_API_TOKEN` (Pages),
   `CLOUDFLARE_ZONE_ID`, and `CLOUDFLARE_ACCOUNT_ID` for the call. Set
   `EZKEY_CLOUDFLARE_SKIP_ENV_FILE=1` and `CLOUDFLARE_ZONE_NAME=ezkey.online`. Never mix the
   Pages token and the Shield token in the same shell invocation.
2. `--list` and record the current schema id(s).
3. `--upload --package` (regenerates the community artifact first). `--list` again and record
   the **new** id. Mitigation stays **Block** — the upload scripts do **not** change WAF
   mitigation; do not change it silently.
4. Run the functional checks below (and the window Guards). Leave the previous schema id in
   place for now. While both schemas are listed, do **not** require “each operation once” —
   that check belongs only after the old schema is deleted (step 5).
5. **Delete the old schema id** only as a **separate step**, after the new format is deployed
   **and** proof of validation is on record: Marc has confirmed in the Deploy thread a
   successful **Global Admin login** to the community instance (not only that schemas are
   listed or `enabled`). Before that delete go, run the *Functional checks after upload*
   (including a negative probe that yields Cloudflare **403** / Error **1020** under Block)
   while both schemas are still listed, and record the result in the window evidence /
   [`DEPLOYED.md`](../lightsail/community/DEPLOYED.md). Deletion is not automatic at the end
   of the window. Then `--delete <old-id>`, `--list`, and **only then** confirm each Auth
   operation appears **exactly once** under `auth-api.ezkey.online` (Cloudflare API Shield
   operation list for that hostname, or the API equivalent). Record that “once” check in the
   ledger (#1847 item 5).
6. If an external client sees Cloudflare 403/1020 while both schemas are active because they
   disagree on a required field, do not silently change mitigation to **None**. Prefer completing
   Marc's Global Admin confirmation and then deleting the stale schema.

### Set action (community / ezkey.online)

**Mitigation is Block** on zone `ezkey.online`. That is the current state and the recommended
default. The first setup used **None** (log only) out of caution. After testing, the operator
switched the zone to **Block** on 2026-11-15: best security posture, validated by a first run.
Post-upgrade smoke on `c6d89274` passed under **Block** (bind with and without `enrollmentId`,
Admin UI). Schema re-uploaded in the 2026-11-22 `91dc5fe3` window; mitigation stayed **Block**
([`../lightsail/community/DEPLOYED.md`](../lightsail/community/DEPLOYED.md)).

- Cloudflare labels: **Block** = reject non-compliant requests (current posture); **None** =
  allow them through and log; **Default** follows the zone default (**Block** on
  `ezkey.online`).
- Schema-valid traffic still reaches origin. **Block** rejects shape mismatches only.

**Rollback.** If legitimate clients get an unexplained Cloudflare **403**, the request never
reached origin. Check Cloudflare security events, temporarily set mitigation to **None**
(log), fix and re-upload the schema, then return to **Block**. Do not leave the zone on
**None**.

## Functional checks after upload

Exercise the live community Auth API **through** the Cloudflare hostname, not localhost.

1. **Public unsigned metadata**

   ```bash
   curl -sS -D - -o /tmp/community-instance-info.json \
     https://auth-api.ezkey.online/api/v1/public/instance-info
   ```

   Expect HTTP 200 and the usual branding JSON. This path has no request body; it mainly confirms
   the hostname and GET operation are recognized.

2. **Bruno (optional)** — Select collection environment **`community`**
   (`bruno/environments/community.bru`). Replay `public-auth/get-public-instance-info` for the
   positive path. For a schema **mismatch** (the mobile app cannot send one), use
   `cloudflare-schema/negative-bind-wrong-enrollment-id-type`. `./scripts/bruno-health.sh --suite g0`
   remains the **local** public-surface smoke — do not treat it as Cloudflare evidence.

3. **Enrolled trust surface (when you have a live enrollment)** — `POST /api/v1/enrollments/instance-info`
   with a real `enrollmentProofToken` from Demo Device or mobile. Expect HTTP 200 and
   `instanceInfoPayloadSignedByIntegration`. Then confirm the mobile/Demo Device client still
   verifies the signature. Cloudflare passing the request is not that verification.

4. **MFA write path (when convenient)** — one bind or one pending/respond is enough to confirm
   schema-valid writes still reach origin under **Block**. A Cloudflare 403 / 1020 on a
   known-good client means the uploaded schema does not match the live contract (see rollback
   above).

5. **Cloudflare logs** — look for schema-validation events on `auth-api.ezkey.online`. Note
   any drop or mismatch (extra property, type, missing required field). Record them in the TB
   close-out.

## Reading responses: origin vs Cloudflare

Two RFC 9457-shaped JSON bodies can come back from `https://auth-api.ezkey.online`. They are
**not** the same contract.

**Origin (Auth API)** — the request reached Spring. `type` is under `https://ezkey.io/problems/`
(Auth catalog: `https://ezkey.io/problems/auth/…`, plus
`https://ezkey.io/problems/system/audit-chain-heartbeat-degraded`). Example from a schema-valid
but unbound pending probe (HTTP 400):

```json
{
  "type": "https://ezkey.io/problems/auth/auth-attempt-binding-failed",
  "title": "Request not acceptable",
  "status": 400,
  "detail": "The authentication request could not be processed.",
  "path": "/api/v1/auth-attempts/pending"
}
```

**Cloudflare edge** — API Shield / WAF blocked before origin. Schema **Block** on a type mismatch
returns HTTP **403** Error **1020**. Clients that send `Accept: application/json` or
`application/problem+json` get Cloudflare's structured error (not the HTML 1020 page). Markers:
`cloudflare_error: true`, `error_code: 1020`, `error_name: "firewall_rule_blocked"`, `ray_id`,
and `type` under `https://developers.cloudflare.com/…`. Example (HTTP 403):

```json
{
  "type": "https://developers.cloudflare.com/support/troubleshooting/http-status-codes/cloudflare-1xxx-errors/error-1020/",
  "title": "Error 1020: Access denied",
  "status": 403,
  "detail": "The request was blocked by a Cloudflare firewall rule configured by the site owner.",
  "cloudflare_error": true,
  "error_code": 1020,
  "retryable": false,
  "ray_id": "a2fe09d80bbda2ae"
}
```

How to tell them apart: Ezkey `type` prefix vs `cloudflare_error` / Cloudflare `type` URL / HTTP
403 1020. A Spring ProblemDetail means the request **reached origin** — not schema-Block evidence.

Operator / Bruno: this distinction is the check. End-user apps (mobile, Demo Device lab UI) should
**not** special-case 1020 copy, `what_you_should_do`, or `ray_id` as Auth API domain errors. A
well-formed client must not produce a schema violation; if one appears in production it is schema
drift or an edge false positive. The request never reached origin — check Cloudflare security
events, temporarily set mitigation to **None** (log), fix and re-upload the schema, then return
to **Block**. Client-facing
attribution for authenticator clients: branch on HTTP status and `type`; **do not display**
`detail` or `title` verbatim — map Ezkey `type` under `https://ezkey.io/problems/` to local copy;
otherwise a generic unreachable / request-failed string
([`CLIENT_BEHAVIOUR_CONTRACT.md`](../CLIENT_BEHAVIOUR_CONTRACT.md) §7). Do not retry 1020
(`retryable: false`).

Cloudflare format and `Accept` negotiation:
[Error responses](https://developers.cloudflare.com/fundamentals/reference/error-responses/).

## What this does not prove

- Ed25519 verification of `instanceInfoPayloadSignedByIntegration`
- Admin API schema validation (Integration is a sibling runbook:
  [integration-api-schema-validation.md](integration-api-schema-validation.md))
- Automated schema deploy from Lightsail
- That a hostname outside zone `ezkey.online` already has **Block** applied (use **Block** when
  that host gets a schema; same rollback)

## Related

- Packaging script: [`scripts/package-auth-api-cloudflare-schema.sh`](../../scripts/package-auth-api-cloudflare-schema.sh)
- Upload: [`scripts/cloudflare/upload-auth-api-schema.sh`](../../scripts/cloudflare/upload-auth-api-schema.sh)
- Upload alias: [`scripts/cloudflare/upload-auth-api-schema-community.sh`](../../scripts/cloudflare/upload-auth-api-schema-community.sh)
- Canonical refresh: [`scripts/update-specs.sh`](../../scripts/update-specs.sh)
- Cloudflare docs index: [README.md](README.md)
