# Code scanning (CodeQL SAST) — campaign notes

Lightweight hygiene lane for **GitHub CodeQL / code-scanning** triage and config decisions.

This folder is peripheral to product vision / ADR / backlog execution. It records per-pass SAST
triage (fix / dismiss / defer / config) so cold sessions can see *why* an alert was acted on —
without inventing `I-*` / `TB-*` / GitHub issues per routine item. Aligns with
[`../../../methodology/README.md`](../../../methodology/README.md) § *Three rules worth keeping*
(hygiene vs program).

## Scope

Use this folder for:

- CodeQL alert triage campaign notes (`YYYY-MM-DD-pass-N.md`),
- decisions that land primarily as dismissals, `paths-ignore`, or model-pack barriers,
- pointers into the durable policy in [`../../../../docs/SECURITY_POSTURE.md`](../../../../docs/SECURITY_POSTURE.md)
  § Code scanning policy.

Do **not** use this folder for live DAST / API fuzzing — that stays in
[`../security-pentest/`](../security-pentest/) (`security-pentest-curated`). SCA companion tools
stay out unless methodology explicitly merges lanes. Dependabot campaign notes stay in
[`../dependabot/`](../dependabot/).

## Contents

| Path | Role |
| --- | --- |
| `YYYY-MM-DD-pass-N.md` | Dated triage pass (alerts, lots, dismiss list, decision owners) |
| First instance | [`2026-10-13-pass-01.md`](2026-10-13-pass-01.md) — initial open-alert triage |

## Cadence

- **Monday 10:15 ET** weekly triage (Fred proposes, Christophe decides/executes).
- **Same slot — remediation:** up to **3 real alerts/week** (severity then nearest SLA
  deadline); one fix PR each via cloud agent. Security/crypto → Christophe review; behavior
  change → Marc's go; **no deploy**. (**2026-10-19**, Marc.)
- **2026-11-13, proposed, not adopted:** extend this slot to Scorecard SARIF and Dependabot
  alerts, one grouped issue per rule. Monday 10:15 stays CodeQL.
- **2026-12-03:** Jenkins lab plugin image is the pinned `FROM` in `ezkey-jenkins/docker/Dockerfile.plugin-build` (Maven JDK 21, multi-arch `tag@sha256`). `ezkey-auth-api/Dockerfile.debug` removed (leftover after native-image removal, `26405c25a`). Security review follow-up, #1347 convention. Dependabot: separate `docker` entry for `/ezkey-jenkins/docker` ignores maven major, minor, and patch (JDK 21 stays); digest-only refresh confirmed after merge.
- **2026-12-03, later the same day (Marc):** the Playwright test image is pinned by digest too, because each tag bump reopened its dismissed alert (243). `scripts/check-playwright-image.sh` (CI, `version-alignment`) fails when the image and the locked `@playwright/test` differ. PAM lab alerts stay dismissed.
- **Weekday light:** new high/critical alerts (do not wait for Monday).
- **2026-10-19:** Monday slot moved from 09:17 ET to avoid Dependabot curated collision — see
  [`../README.md`](../README.md) § *Cadence & automation* and
  [`docs/SECURITY_POSTURE.md`](../../../../docs/SECURITY_POSTURE.md) § Code scanning policy.

## Operating contract

1. Pull open alerts (`state=open`) and triage against source on `main`.
2. Classify: fix lot / false positive dismiss / won't fix / used in tests / defer with issue.
3. Record decisions here; durable rules go in `docs/SECURITY_POSTURE.md` (and `AGENTS.md` when
   merge-ready or logging mandate wording changes) in the same PR.
4. Do not invent `I-*` / `TB-*` per alert — escalate only when the operator funds a program-sized
   redesign (or a deferred hardening idea such as PAM `/tmp`).

## Related

- Policy: [`../../../../docs/SECURITY_POSTURE.md`](../../../../docs/SECURITY_POSTURE.md) § Code scanning policy
- Config: [`.github/codeql/codeql-config.yml`](../../../../.github/codeql/codeql-config.yml),
  [`.github/workflows/codeql.yml`](../../../../.github/workflows/codeql.yml)
- LogSanitizer production wrap: [#801](https://github.com/mgagp/ezkey/issues/801)
- CLI TLS deferral: [#802](https://github.com/mgagp/ezkey/issues/802)
- Sibling DAST lane: [`../security-pentest/README.md`](../security-pentest/README.md)
