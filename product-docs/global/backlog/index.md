# Backlog Index

## Purpose

This index provides a lightweight list of active ideas and their current state.

## Current prioritization anchor (read first)

**“What should be next?”** — the release milestone
[`v0.2.0`](https://github.com/mgagp/ezkey/milestone/1) (every open `priority:p1` issue) and the
P1/P2/P3 tiers in [`issue-priority.md`](issue-priority.md) (Marc, 2026-11-29). How ideas relate to
issues (hybrid model, 2026-11-30): same file, § *Ideas, visions and issues*.

**“Where are we?”** — posture reference (canon, no longer the next-work gate since 2026-11-30):

→ [`../vision/V-2026-09-26-public-alpha-posture-closeout.md`](../vision/V-2026-09-26-public-alpha-posture-closeout.md)

**Summary (2026-09-26, amended 2026-10-08):** Public alpha posture closeout — laboratory · discreet ·
alpha ≠ prod · no SLA; public runtime names **`base`** / **`integrity`** (not « eval profile »);
GitHub open; Play Store — **mobile app** may proceed closed testing → **production**; **platform
backends stay alpha/lab**; intention-first. Waves A–C and Wave D (attention freeze) are **closed**.
There is **no remaining P0** on the active backlog. Anonymous evaluator self-registration is
**retired** (2026-11-18, #1365): one onboarding path, two ways to evaluate (clean start, or the
community instance by email). Amendment detail:
[`../vision/V-2026-09-26-public-alpha-posture-closeout.md`](../vision/V-2026-09-26-public-alpha-posture-closeout.md)
§ Amendments 2026-10-08 and 2026-11-18.

Historical September operable-release compass (Waves A–C + freeze D narrative only):
[`../operational-readiness-prioritization-2026-09.md`](../operational-readiness-prioritization-2026-09.md)
— superseded as next-P0 gate by `V-2026-09-26-public-alpha-posture-closeout`.

**Integration lab candidates (reference study, not a roadmap commitment):** [`../integration-lab-candidates-evaluation-2026-10-22.md`](../integration-lab-candidates-evaluation-2026-10-22.md) ([#988](https://github.com/mgagp/ezkey/issues/988)) — one lab at a time; not before Jenkins (#972) M3.

**Earlier summary (2026-08-25 / 2026-09-22):** Wave B integrity cluster R1 **closed** (GitHub #269).
Wave C operator UI residuals **closed**. Wave D was an **attention freeze**, not a backlog item.
Public posture moved the former experimental lab → alpha + community on **ezkey.online** (site PR #609) — see
[`V-2026-09-22-exp1-to-ezkey-online-alpha`](../vision/V-2026-09-22-exp1-to-ezkey-online-alpha.md).
Canon sync 2026-08-24/25 closed delivered-but-stale index rows. Parallel mobile Play track
([`V-2026-08-02-mobile-official-play-release-posture`](../vision/V-2026-08-02-mobile-official-play-release-posture.md))
remains orthogonal to the closed September operability program. Wave B closeout:
[`method-logs/ML-2026-07-03-wave-b-integrity-cluster-closeout.md`](method-logs/ML-2026-07-03-wave-b-integrity-cluster-closeout.md).

## Lab / experimental (folder-local)

| Folder | Issue | Note |
|--------|-------|------|
| [`ezkey-jenkins/`](../../../ezkey-jenkins/) | [#972](https://github.com/mgagp/ezkey/issues/972) | Jenkins auth plugin lab (Integration API ↔ Java SDK); experimental; independent compose — does not delay community-alpha |
| `ezkey-connectors/` (contract from step 2, code from step 3) | [#1206](https://github.com/mgagp/ezkey/issues/1206) | Connector SPI for external services: email first, then SMS and directory; connectors are lab, core changes keep normal rigor. [`V-2026-11-04-connector-spi`](../vision/V-2026-11-04-connector-spi.md), [pack](../decisions/2026-11-04-connector-spi/README.md) |

## Active ideas

| ID | Title | Status | Priority | Components | Last reviewed |
|----|-------|--------|----------|------------|---------------|
| `I-2026-0001` | Per-enrollment local authentication policy for mobile respond | `incubating` | `P3` | `mobile`, `auth-api`, `admin-api`, `admin-ui` | `2026-11-30` |
| `I-2026-0003` | High-availability Docker stack: parity review with `cleanstart.sh` | `incubating` | `P2` (#953) | `infra`, `admin-api`, `auth-api`, `integration-api` | `2026-11-30` |
| `I-2026-08-29-admin-api-remove-m2m-hatch` | Remove the Admin API API-key M2M hatch | `done` | `P1` | `admin-api`, `integration-api`, `demo-acme`, `infra (community)`, `docs`, `ezkey-tests` | `2026-08-29` |
| `I-2026-0010` | Phone-to-phone enrollment transfer ceremony | `ready` | `P3` | `mobile`, `auth-api`, `admin-api`, `admin-ui` | `2026-11-30` |
| `I-2026-11-29-self-service-device-transfer` | Self-service transfer of enrollments to a new phone (same need as `I-2026-0010`) | `captured` | `P3` | `mobile`, `auth-api`, `security` | `2026-12-01` |
| `I-2026-0011` | Bootstrap clean-start: activation-code mode as default | `incubating` | `P1` (#1223) | `admin-api`, `infra`, `bootstrap`, `docs` | `2026-11-30` |
| `I-2026-0012` | Hard-coded Ezkey System user sensitivity audit | `incubating` | `P2` (#1393) | `admin-api`, `core`, `infra` | `2026-11-30` |
| `I-2026-0015` | Business limits on potentially large-volume SQL queries | `incubating` | `P3` | `admin-api`, `auth-api`, `integration-api`, `repositories` | `2026-11-30` |
| `I-2026-0017` | Profile elaboration template, skill, and per-client document workflow | `captured` | `P3` | `docs (product-docs)`, `methodology`, `skills` | `2026-11-30` |
| `I-2026-0018` | Profile generator skill: elaboration document to runtime configs | `captured` | `P3` | `docs (product-docs)`, `methodology`, `skills`, `infra` | `2026-11-30` |
| `I-2026-0019` | Android real-device mobile functional tests | `active` | `P2` (#1175) | `ezkey-mobile`, `ezkey-tests`, `auth-api`, `admin-api`, `docker` | `2026-11-30` |
| `I-2026-0020` | Integration ecosystem shell catalog & publish workflow | `captured` | `P3` | `docs`, GitHub ecosystem, `product-docs (traceability)` | `2026-11-30` |
| `I-2026-0022` | Admin API scheduled jobs catalog (living document) | `incubating` | `P2` (#1583) | `admin-api`, `docs` | `2026-11-30` |
| `I-2026-0023` | Email channel R1: optional operator-triggered delivery | `archived` | `P2` | `admin-api`, `admin-ui`, `infra`, `docs` | `2026-11-30` |
| `I-2026-0024` | SMS channel R1: HTTP adapter SPI + optional operator send | `parked` | `P3` | `admin-api`, `admin-ui`, `infra`, `docs` | `2026-11-25` |
| `I-2026-0025` | Auth API protocol capability versioning | `incubating` | `P2` (#1582) | `auth-api`, `mobile`, `admin-api`, `docs` | `2026-11-30` |
| `I-2026-0027` | iOS app implementation — fresh native rebuild | `ready` | `P1` (#152) | `mobile` | `2026-11-30` |
| `I-2026-05-23-exp1-anonymous-evaluator-onboarding` | EXP1 anonymous evaluator onboarding (retired 2026-11-18, #1365) | `archived` | `P2` | `admin-api`, `admin-ui`, `ezkey-org`, `infra (community)`, `docs` | `2026-05-23` |
| `I-2026-05-31-mobile-android-stack-followups` | Mobile Android stack follow-ups (post-#177) | `active` | `P2` (#1157) | `mobile`, `android`, `ezkey-tests` | `2026-11-30` |
| `I-2026-06-02-openapi-spec-lifecycle-and-cloudflare-validation` | OpenAPI spec lifecycle and Cloudflare validation | `active` | `P1` (#698, #1369) | `auth-api`, `admin-api`, `integration-api`, `specs`, `scripts`, `postman`, `cloudflare`, `sdk`, `mobile` | `2026-11-30` |
| `I-2026-06-03-admin-api-openapi-intra-tag-journey-order` | Admin API OpenAPI intra-tag journey order | `captured` | `P3` | `admin-api`, `docs`, `specs`, `sites/ezkey-org` | `2026-06-02` |
| `I-2026-06-28-audit-archive-export-spi` | Audit archive export SPI: sealed-batch detachment + vendor-neutral immutable retention | `incubating` | `P3` | `core`, `admin-api`, `admin-ui`, `audit`, `infra`, `docs`, peripheral | `2026-06-28` |
| `I-2026-07-05-distilled-admin-platform-starter` | Distilled admin platform starter (Spring Boot + operator UI) | `parked` | `P3` | `admin-api`, `admin-ui`, `docs`, ecosystem GitHub, `sdk-java` | `2026-07-05` |
| `I-2026-07-05-enrollment-integration-key-cycling` | Enrollment integration key cycling via auth-exchange hooks | `incubating` | `P3` | `auth-api`, `core`, `mobile`, `docs`, `crypto` | `2026-07-05` |
| `I-2026-09-15-post-quantum-protocol-evolution` | Post-quantum evolution of the Ezkey protocol (umbrella; medium-term watch, #1165) | `incubating` | `P3` | `auth-api`, `core`, `mobile`, `sdk`, `docs`, `crypto`, `security` | `2026-11-03` |
| `I-2026-0032` | Proof token hash-only storage (tiered hardening) | `incubating` | `P2` (#1299, #296) | `core`, `auth-api`, `admin-api`, `docs`, `crypto` | `2026-11-30` |
| `I-2026-07-10-admin-recovery-codes-exhausted-label-ux` | Admin recovery codes: exhausted-set vs initial-issuance label UX | `done` | `P3` | `admin-ui`, `admin-api`, `docs` | `2026-11-06` |
| `I-2026-07-11-api-key-expires-at-edit` | API key PATCH: edit or clear `expiresAt` | `captured` | `P3` | `admin-api`, `admin-ui`, `core`, `docs` | `2026-11-30` |
| `I-2026-07-12-security-pentest-curated-hygiene` | Security pentest curated hygiene (Schemathesis + ZAP + first-party Nuclei) | `done` | `P2` | `security`, `tooling`, `infra`, `admin-api`, `auth-api`, `integration-api`, `docs` | `2026-08-17` |
| `I-2026-07-17-alert-resolved-retention-purge` | Alert resolved-row retention and purge (no DELETE today by design) | `captured` | `P3` | `core`, `admin-api`, `admin-ui`, `infra`, `docs`, `audit` | `2026-07-17` |
| `I-2026-07-17-desktop-authenticator-reference-app` | Desktop authenticator reference app (mobile-like enrollment and approval) | `parked` | `P3` | `desktop-authenticator`, `demo-device`, `auth-api`, `docs`, `mobile` | `2026-11-24` |
| `I-2026-07-14-admin-ui-native-html-dialog` | Admin UI native HTML `<dialog>` migration | `triaged` | `P3` | `admin-ui` | `2026-11-30` |
| `I-2026-07-18-audit-log-fail-open-exception-swallow` | Audit-log write fail-open (exception swallow) and delivery honesty | `done` | `P1` (#1581) | `core`, `audit`, `admin-api`, `auth-api`, `integration-api`, `docs`, `security` | `2026-12-10` |
| `I-2026-07-18-authentication-wait-evolution` | Authentication wait evolution | `incubating` | `P2` (#992) | `core`, `admin-api`, `integration-api`, `sdk`, `infra`, `docs` | `2026-11-30` |
| `I-2026-07-25-mobile-certificate-pinning-middle-path` | Mobile certificate pinning middle path | `incubating` | `P2` | `mobile`, `auth-api`, `admin-api`, `docs`, `security` | `2026-07-25` |
| `I-2026-07-25-reencryption-batch-resilience-and-ops` | Re-encryption batch resilience and ops hardening | `incubating` | `P2` (#1550, #791) | `core`, `admin-api`, `admin-ui`, `infra`, `docs`, `security` | `2026-11-30` |
| `I-2026-07-26-tink-native-keyset-blob-envelope` | Tink-native keyset blob envelope | `done` | `P2` | `core-security`, `core`, `admin-api`, `auth-api`, `integration-api`, `infra`, `docs`, `crypto` | `2026-08-02` |
| `I-2026-08-02-mobile-play-official-compliance-gate` | Mobile: Play official release compliance gate | `parked` | `P3` (#1580) | `mobile`, `docs` | `2026-12-09` |
| `I-2026-11-24-mobile-android-release-pipeline` | Mobile: automated Android build and Play internal upload pipeline | `captured` | `P2` (#1584) | `mobile`, `ci`, `docs`, `security` | `2026-11-30` |
| `I-2026-08-02-mobile-client-update-mechanism` | Mobile: client app-update mechanism | `parked` | `P3` | `mobile`, `docs` | `2026-11-30` |
| `I-2026-08-02-mobile-installation-version-and-compat-discovery` | Mobile: installation product-version and compatibility discovery | `incubating` | `P2` (#1582) | `mobile`, `auth-api`, `admin-api`, `core`, `docs`, `security` | `2026-11-30` |
| `I-2026-08-09-mobile-signed-instance-info-integrity` | Mobile: signed Public Instance Info integrity | `active` | `P2` | `mobile`, `auth-api`, `core`, `docs`, `security` | `2026-08-25` |
| `I-2026-08-23-auth-unsigned-public-instance-info-retirement` | Auth unsigned public instance-info retirement | `captured` | `P2` (#1582) | `auth-api`, `docs`, `mobile`, `testing`, `security` | `2026-11-30` |
| `I-2026-09-15-mobile-admin-enrollment-account-label` | Mobile admin enrollment account label (bind/pending) | `done` | `P1` | `auth-api`, `admin-api`, `mobile`, `docs` | `2026-09-15` |
| `I-2026-10-13-pam-tmp-log-hardening` | PAM debug logs under `/tmp` (TOCTOU / symlink; CodeQL 123/124) | `done` | `P3` | `pam`, `security`, `docs` | `2026-10-13` |
| `I-2026-10-21-inverted-challenge-code-mode` | Inverted challenge-code mode (mobile shows, integration enters) | `archived` | `P3` | `auth-api`, `mobile`, `integration-api`, `docs`, `security` | `2026-12-02` |
| `I-2026-12-02-third-party-approval` | Approval by a third party, and what-you-see-is-what-you-sign (contextual authentication retired, #1646) | `parked` | `P3` | `auth-api`, `mobile`, `integration-api`, `docs`, `security` | `2026-12-02` |
| `I-2026-12-16-qr-sign-in-fluid-path` | Sign-in by QR scan, with an opt-in fluid path (auto-accept from a known browser; first idea with a decision frame) | `done` | `P1` (#1892) | `auth-api`, `integration-api`, `core`, `mobile`, `sdk`, `demo-login`, `admin-ui`, `docs`, `security` | `2026-12-17` |
| [`I-2026-12-25-browser-proof-lab`](ideas/I-2026-12-25-browser-proof-lab.md) | Browser proof at sign-in after trusted pairing | `captured` | `P3` (#2005) | `core`, `auth-api`, `integration-api`, `demo-login`, `demo-device`, `admin-ui`, `admin-api`, `sdk`, `security` | `2026-12-30` |
| `I-2026-11-01-pam-macos-windows-exploration` | ezkey-pam host-grade level and Mac-native integration (#1112) | `active` | `P3` (#1112) | `pam`, `docs`, `lab:experimental` | `2026-11-30` |
| `I-2026-11-03-enrollment-invitation-links` | Enrollment invitation links (deep links next to the QR code) | `captured` | `P2` | `admin-api`, `admin-ui`, `auth-api`, `mobile`, `sdk-dart`, `infra`, `docs`, `security` | `2026-11-30` |
| `I-2026-11-21-demo-login-reference-integration` | Demo Login replaces the Demo App Acme (TypeScript SDK, SQLite, one Docker image) (#1430) | `active` | `P1` (#1430) | `demo-login`, `sdk`, `infra (community)`, `site`, `docs` | `2026-11-30` |
| `I-2026-11-03-assurance-ladder` | Assurance ladder: proportionate standards posture (exploration) | `triaged` | `P1` (#1220, #1211, #1260) | `docs`, `security`, `mobile`, `lab:experimental` | `2026-11-30` |

## Tracer bullets (draft / ready / in progress)

| ID | Title | Status | Related idea |
|----|-------|--------|--------------|
| [`TB-2026-12-28-central-browser-proof`](TB-2026-12-28-central-browser-proof.md) | Lab A · centralized browser proof at web sign-in | `draft` | [Browser proof](ideas/I-2026-12-25-browser-proof-lab.md) ([#2005](https://github.com/mgagp/ezkey/issues/2005)) |
| `TB-2026-12-02-code-selected-pull-and-coexistence` | Code-selected pull and coexistence (#1646 phases 4 and 5) | `under-review` | — (program [#1646](https://github.com/mgagp/ezkey/issues/1646), ADR-0021) |
| [`TB-2026-12-17-qr-sign-in-fluid-path`](TB-2026-12-17-qr-sign-in-fluid-path.md) | [QR sign-in](../../../docs/QR_SIGN_IN.md) · local routing, consent and browser revocation (#1906) | `done` | `I-2026-12-16-qr-sign-in-fluid-path` ([#1892](https://github.com/mgagp/ezkey/issues/1892)) |
| `TB-2026-11-24-sms-challenge-connector` | Send the enrollment challenge by SMS (parked 2026-11-25) | `archived` | `I-2026-0024` |
| `TB-2026-11-06-connector-delivery-contract-v0` | Connector delivery contract v0 and directory sketch (`#1206` step 2) | `promoted` | `V-2026-11-04-connector-spi` |
| `TB-2026-08-29-admin-api-remove-m2m-hatch` | Remove Admin API API-key M2M hatch | `done` | `I-2026-08-29-admin-api-remove-m2m-hatch` |
| `TB-2026-08-28-admin-first-keyset-bootstrap` | Admin-first keyset bootstrap | `implemented` | `I-2026-07-17-keyset-blob-admin-first-bootstrap` |
| `TB-2026-08-14-mobile-exit-experimental-messaging` | Exit experimental in-app messaging | `under-review` | `I-2026-08-02-mobile-exit-experimental-messaging` |
| `TB-2026-08-14-mobile-play-flexible-in-app-updates` | Soft Play in-app updates | `under-review` | `I-2026-08-02-mobile-client-update-mechanism` |
| `TB-2026-07-12` | Security pentest curated MVP | `done` | `I-2026-07-12-security-pentest-curated-hygiene` |
| `TB-2026-07-11` | Java doctor-curated curator MVP | `active` | `I-2026-07-11-java-doctor-curated-hygiene` (#326) |
| `TB-2026-07-11-mobile-doctor` | Mobile doctor-curated curator MVP | `done` | `I-2026-07-11-mobile-doctor-curated-hygiene` |
| `TB-2026-07-07-auth-attempt-challenge-protection-phase-b` | Auth attempt challenge protection — phase B | `archived` | `I-2026-07-07-auth-attempt-challenge-protection` |
| `TB-2026-08-24-java-melody-collector` | JavaMelody collector (opt-in Docker, baseline + HA) | `under-review` | `I-2026-08-24-java-melody-collector` |
| `TB-2026-05-25-admin-api-key-acceptance-flag` | Admin API key acceptance flag (R1 shipped; removal is `TB-2026-08-29`) | `promoted` | `I-2026-0004` |
| `TB-2026-05-23-exp1-anonymous-evaluator-signup-first-cut` | EXP1 anonymous evaluator signup — first cut (retired 2026-11-18, #1365) | `archived` | `I-2026-05-23-exp1-anonymous-evaluator-onboarding` |
| `TB-2026-0004-mobile-ios-phase2-apple-stack-baseline` | Mobile iOS phase 2 — Apple stack baseline | `draft` | `I-2026-0027` |
| `TB-2026-0002-android-real-device-functional-pilot` | Android real-device functional pilot (Maestro) | `in progress` | `I-2026-0019` |

## Recently completed

| ID | Title | Closed date | Notes |
|----|-------|-------------|-------|
| `I-2026-08-24-java-melody-collector` | JavaMelody collector (opt-in Docker, baseline + HA) | `2026-11-30` | Canon sync 2026-11-30: opt-in compose files and the `javamelody-curated` lane ship. |
| `I-2026-0004` | Admin API: configurable acceptance of API-key authentication | `2026-11-30` | Canon sync 2026-11-30: superseded by the removal of the Admin API M2M hatch (`I-2026-08-29`, done). |
| `I-2026-0013` | Paginated admin screens: functional and operational pertinence review | `2026-11-30` | Canon sync 2026-11-30: delivered by the Tier A/B list tracer bullets; the broader review was not earned by use. |
| `I-2026-0014` | Paginated screens display strategy: foreign keys vs intelligent joins | `2026-11-30` | Canon sync 2026-11-30: delivered by the Tier A/B list tracer bullets; the broader review was not earned by use. |
| `I-2026-07-11-java-doctor-curated-hygiene` | Java doctor-curated continuous hygiene (SpotBugs + Semgrep + narrow PMD) | `2026-11-30` | Canon sync 2026-11-30: the `java-doctor-curated` lane is its home (#326 closed). |
| `I-2026-07-11-mobile-doctor-curated-hygiene` | Mobile doctor-curated continuous hygiene (react-doctor + Semgrep + Detekt) | `2026-11-30` | Canon sync 2026-11-30: the `mobile-doctor-curated` lane is its home. |
| `I-2026-07-17-keyset-blob-admin-first-bootstrap` | Keyset blob: Admin-first bootstrap before peripheral SELECT-only | `2026-11-30` | Canon sync 2026-11-30: `TB-2026-08-28-admin-first-keyset-bootstrap` implemented. |
| `I-2026-08-02-mobile-exit-experimental-messaging` | Mobile: exit experimental release messaging | `2026-11-30` | Canon sync 2026-11-30: the experimental framing is gone from the app copy (`ReleaseNotesScreen` test). |
| `admin-ui-audit-integrity-hard-split-intention` | Audit trail vs Integrity hard split (cut 1) | `2026-09-18` | Compass (no `I-*`/`TB-*`). Docs PR `#562`; implementation PR `#563`. `/integrity` first-class GA page. Cut 2 phase A (density) **delivered** PR `#588`: [`admin-ui-integrity-cut2-phase-a.md`](../admin-ui-integrity-cut2-phase-a.md) + `WALK-2026-09-21-integrity-cut2-phase-a`. Cut 2 phase B+B′ **intention-locked**: [`admin-ui-integrity-cut2-phase-b.md`](../admin-ui-integrity-cut2-phase-b.md) + `WALK-2026-09-21-integrity-cut2-phase-b`. Cut 3 (last verdict, micro-dashboard, verify cap) **intention-locked** (OQ1–OQ3 APPROVED Marc 2026-10-12; OQ4 open for PR 1 design): [`admin-ui-integrity-cut3.md`](../admin-ui-integrity-cut3.md) + `WALK-2026-10-09-integrity-cut3` (#692/#743 #696 #741; D1 supersedes phase-A auto-verify-on-mount; `max-window-days` supersedes provisional 193 h). |
| `TB-2026-08-09-mobile-signed-instance-info` | Signed enrolled instance-info | `2026-08-10` | PR `#445`. Auth `POST /enrollments/instance-info` + mobile Ed25519 verify. Parent `I-2026-08-09` stays `active` for honesty UI + branding-change confirmation. Canon status synced 2026-08-25 after index lag. |
| `TB-2026-08-23-integration-api-cloudflare-schema` | Integration API Cloudflare schema (community) | `2026-08-23` | PR `#479`. Community Integration schema upload; Set action **Block** (maintainer-only). Parent `I-2026-06-02` stays `active` for Admin Cloudflare. Canon status synced 2026-08-25. |
| `TB-2026-06-02-auth-api-cloudflare-schema-first-slice` | Auth API Cloudflare schema-first slice | `2026-08-23` | PR `#478`. Host-neutral Auth spec + community schema; Set action **Block** (maintainer-only). Parent `I-2026-06-02` stays `active`. Canon status synced 2026-08-25. |
| `I-2026-07-17-admin-enrollment-reset-missing-authorization-header-500` | Admin enrollment reset: missing Authorization header returns 500 instead of 401 | `2026-07-19` | PR `#388`. `MissingRequestHeaderException` → RFC 9457 401. Delivered on `I-*` (no `TB-*`). Canon status synced 2026-08-24 after merge closeout gap. Pentest LGbal6. |
| `I-2026-06-23-admin-auth-passwordless-wait-challenge-enforcement` | Enforce challenge presence on `passwordless-wait` | `2026-06-26` | PR `#255` / `#251` / TB `TB-2026-06-23`. SEC-001. Canon status synced 2026-08-24 after merge closeout gap. Residual S3 replay after ACCEPTED stays out of scope. |
| `I-2026-07-10-nightly-integrity-boundary-false-positives` | Nightly integrity: boundary false positives (grid align + alert honesty) | `2026-07-11` | PR `#318` / `#315`. Delivered on `I-*` (no `TB-*`). Canon status synced 2026-08-02 after merge closeout gap. ADR-0009 + design-pack pitfall. |
| `TB-2026-07-06` | Device proof token hash-only storage (Tier 0) | `2026-07-07` | PR `#297` / `#296`. Parent `I-2026-0032` stays `incubating` for Tier 1 / Tier 2. Canon status synced 2026-08-02. |
| `TB-2026-0001` | Mobile local-auth capability discovery | `2026-07-26` | Android capability matrix + three-tier policy direction delivered. Parent `I-2026-0001` stays `incubating` pending operator `ready` decision. Canon status synced 2026-08-02. |
| `I-2026-0029` | Re-encryption: indexed encryption key id columns (replace LIKE scans) | `2026-07-26` | TB `TB-2026-07-26-reencryption-indexed-encryption-key-id-columns`. Four `*_encryption_key_id BIGINT` columns (enrollment ×2, auth_attempt, api_key) + FKs to `ezkey_encryption_key` + composite indexes (V19); `EncryptionEntityListener`/`ReencryptionRecordCipher` write path; `ReencryptionTargetQueryService` equality lookups replace `LIKE 'ENC:{keyId}:%'`. Maven baseline, functional suite (146 tests), and elective suite (15 tests, incl. `ReencryptionFullTriggerConcurrentActivityElectiveTest`) green on clean-start; DB spot-check confirms 100% key-id population across all four columns. |
| `I-2026-07-22-tink-keyset-serialization-api-migration` | Tink keyset serialization API migration | `2026-07-26` | `TinkKeyManager` file + DB keyset codecs migrated to `TinkJsonProtoKeysetFormat`; legacy compatibility tests green; `ApiKeyControllerTest` stubbing fixed; full install green. |
| `TB-2026-07-26-admin-ui-help-corpus-overhaul` | Admin UI contextual help corpus — comprehensive FR/EN pass | `2026-07-26` | 17 topics (3 new); generalized role-scoped rendering (`HELP_EXTRA_SECTIONS`); French corpus-wide "tenant" vs "locataire" standardization. |
| `I-2026-07-26-mobile-installation-scoped-seal-key` | Installation-scoped app seal key (`ezkey_seal_{installationId}`) | `2026-07-26` | TB `TB-2026-07-26-mobile-installation-scoped-seal-key` / PR #412. Replaces single app-wide AES seal key; local at-rest protection of `enrollmentProofToken`/`integrationPublicKey` now follows the MOB-011 installation isolation boundary. |
| `TB-2026-07-25-integrated-delivery-posture` | Integrated delivery posture (Admin UI) | `2026-07-25` | Posture notices + collapsed disclosure + help + canon; SMTP half remains on `I-2026-0023`. |
| `I-2026-07-20-mobile-installation-scoped-enrollment-identity` | Installation-scoped local enrollment identity | `2026-07-23` | TB `TB-2026-07-20-mobile-installation-scoped-enrollment-identity` / PR #401. Collision-free local identity and crypto/storage handles scoped to the installation trust zone; no silent Keystore ensure on pending/respond; orphan-key cleanup after failed verify. |
| `I-2026-07-20-mobile-installation-trust-zone-canon` | Mobile installation trust-zone canon | `2026-07-20` | TB `TB-2026-07-20-mobile-installation-trust-zone-canon`. Installation identified by normalized Auth API URL as the trust zone every enrollment belongs to; foundation for collision-free multi-installation. |
| `I-2026-07-18-audit-log-peripheral-insert-only-hmac-sequence` | Audit-log peripheral INSERT-only via sequence pre-allocation for the HMAC seal | `2026-07-18` | TB `TB-2026-07-18-audit-log-insert-only-hmac-seal`. Single-INSERT seal; peripherals SELECT+INSERT only; functional + `AuditIntegrityElectiveTest` + `verify-grants.sh` green. Resolves `TB-2026-07-16` follow-up. |
| `I-2026-07-18-mobile-hot-language-switch` | Mobile language switch without app restart | `2026-07-18` | TB `TB-2026-07-18-mobile-hot-language-switch` (`promoted`, `single-pass`). Runtime EN/FR switch in Settings, no restart required. |
| `I-2026-0021` | PostgreSQL application role and table permissions matrix | `2026-07-18` | Commit `568f1423` / TB `TB-2026-07-16-postgresql-application-role-split`. `ezkey_migrate` + three runtime roles; Docker/grants wiring; clean-start, grant verification, standard/elective suites, and real-mobile flow passed. |
| `I-2026-07-15-sec-021-recovery-token-privilege-boundary` | SEC-021 recovery token privilege boundary | `2026-07-15` | `#357` / TB `TB-2026-07-15-sec-021-recovery-token-privilege-boundary`. Purpose `SESSION`\|`RECOVERY`; session auth rejects recovery; reset + deactivate-after-use. |
| `I-2026-07-15-sec-022-api-key-object-authorization` | SEC-022/023 API key object authorization | `2026-07-15` | `#362` / TB `TB-2026-07-15-sec-022-api-key-object-authorization`. Tenant Admin cannot get/list/revoke foreign-tenant API keys (`canAccessIntegration`). |
| `I-2026-07-09-encryption-required-read-path-parity` | `encryption.required` read-path parity (at-rest fields) | `2026-07-11` | `Enrollment` / `AuthAttempt` getters via `AtRestEncryptionAccess`; Security Challenge Suivi → Fait. |
| `I-2026-0030` | Admin Dashboard: widget signal model review and realignment | `2026-07-05` | PR #291. Enrollment `invalid`/`revoked` badges; `dashboard-widget-signal-model.md`. Closed on `I-*` (no `TB-*`). |
| `I-2026-0007` | Admin Dashboard: batch health and integrity widgets (Wave B B3) | `2026-07-03` | PR #289 / TB `TB-2026-07-03-dashboard-batch-health-widgets`. Program #269 closed same day. |
| `I-2026-0005` | Checkpoint integrity breaks: remediation + entry conciliation (Wave B B2/B2.6) | `2026-07-03` | PR #287 (B2.6) + earlier B2 chain reconcile. TB `TB-2026-07-02-entry-integrity-conciliation-and-alert-coherence`; investigation predecessor TB `TB-2026-07-02-retroactive-integrity-validation-operability` (`decided`) and TB `TB-2026-06-28-manipulation-integrity-remediation` (`completed`). |
| `I-2026-0006` | Nightly retroactive integrity validation batch (Wave B B1) | `2026-06-29` | PR #270 / TB `TB-2026-06-28-nightly-integrity-validation-batch`. Detective layer + job registry + `AUDIT_INTEGRITY_RUPTURE`; investigation predecessor TB `TB-2026-06-30-integrity-investigation-operability` (`decided`). |
| `I-2026-0002` | Re-encryption batch UI: async button behavior | `2026-06-28` | PR #265 / issue #264. Async manual triggers (202 Accepted); TB `TB-2026-06-27-admin-ui-encryption-reencryption-async`; matrix encryption keys + batches → `implemented`. Origin: Blitz D1. |
| — | Admin UI Tier A/B paginated lists rollout (enrollments, integrations, API keys, audit logs, auth attempts, embedded tenants; quick actions; FK label parity; retire "related details") | `2026-06-23` | Nine `done` tracer bullets under the `I-2026-0013`/`I-2026-0014` umbrella: `TB-2026-06-18-admin-ui-lists-tier-a-enrollments`, `TB-2026-06-18-admin-ui-lists-tier-a-integrations`, `TB-2026-06-18-admin-ui-lists-tier-a-api-keys`, `TB-2026-06-20-admin-ui-enrollments-list-quick-actions`, `TB-2026-06-23-admin-ui-audit-logs-tier-b-labels`, `TB-2026-06-23-admin-ui-auth-attempts-tier-b-labels`, `TB-2026-06-23-admin-ui-tier-a-completion-embedded-tenants`, `TB-2026-06-23-admin-ui-detail-fk-label-parity`, `TB-2026-06-23-admin-ui-retire-related-details`. Parent ideas remain `incubating` pending a broader review pass. |
| `I-2026-0028` | Admin UI operator experience — post–Tier A follow-up | `2026-06-27` | Program closed #236 → P4 + detail FK parity (#261, #263). ML `ML-2026-06-27-admin-ui-operator-experience-program-closeout`. P3 encryption slice spun out → `I-2026-0002` (done 2026-06-28). |
| `I-2026-06-05-admin-enrollment-vs-admin-login-ux-clarity` | Admin enrollment vs admin login UX clarity | `2026-06-06` | PR #192 / issue #191 closed. Lane D first cut: dual-state admin detail, recovery-code gating tooltip, activation/recovery copy (EN/FR). TB `TB-2026-06-05-admin-enrollment-vs-admin-login-ux-clarity-first-cut`. Hygiene #182 first slice co-merged; #182 closed 2026-06-18 (React Doctor campaign #232/#234). |
| `I-2026-06-02-openapi-api-reference-presentation-order` | OpenAPI API reference presentation order | `2026-06-03` | PR #180. Journey-oriented tag/operation order for Admin, Auth, and Integration API specs on Swagger UI and ReDoc (`ezkey.org`); phase 2 in TB `TB-2026-06-02-openapi-presentation-order-phase2`. |
| `I-2026-06-18-demo-device-qr-auth-url-parity` | Demo Device QR authUrl routing parity | `2026-06-18` | PR #222 / issue #223; dual-repo delivery; `TB-*` + `ML-2026-06-18-demo-device-qr-session`. Post-close Jackson/standalone hygiene in consolidation ML. |
| `I-2026-05-29-mobile-stack-modernization` | Mobile stack modernization (#177) | `2026-05-31` | RN 0.85.3, VC5+Nitro, AS3, CI `validate:ci`, ESLint 9, post-merge dep bumps, canonical Android build scripts. Maestro enrollment deferred to `TB-2026-0002`. |
| `I-2026-05-28-admin-ui-orval-upgrade` | Admin UI Orval upgrade (8.5 → 8.13) | `2026-05-29` | PR #175; stepwise ladder; Orval 8.13 with verb-aware config fix at 8.10/8.11. Post-program 8.18 hygiene: PR #234. |
| `I-2026-0016` | Methodology hygiene follow-ups (Tier 2 from 2026-05-08 nomenclature pass) | `2026-05-24` | Closed Tier 2 items E–K: decision recording scopes, phase/component tags, superseded links, optional automation follow-up, corpus completeness audit checklist. Decision record `2026-05-24-artifact-tagging-canonization-conventions.md`. |
| `I-2026-0008` | Rate-limit baseline analysis and generalization | `2026-05-24` | Policy deliverable [`rate-limit-baseline-policy.md`](../rate-limit-baseline-policy.md): four families (device / integration / admin ops / login); honest no-single-baseline outcome; CONFIGURATION cross-links; no code unification R1. Closes Blitz D1 with registry downscope. |
| `I-2026-05-24-admin-ui-vite8-upgrade` | Admin UI Vite 8 upgrade | `2026-05-24` | Delivered via PR #154 / TB-2026-05-24: Vite 8, Vitest 4, Tailwind 4.2.2+, plugin-react v6; Rolldown demo DCE fix in `demo-mode.ts`. First Lane A toolchain chore with GitHub issue workflow. |
| `I-2026-0026` | OpenAPI exposure and API portal posture | `2026-05-22` | Delivered through `TB-2026-0003`: public API portal on `ezkey.org`, `ReDoc CE` pinning, `Integration API` spec publication path, and first prod-like raw-doc hardening on the community host. |

## Parked

| ID | Title | Reason | Next review |
|----|-------|--------|-------------|
| `I-2026-11-05-privacy-obligations-reminder` | Privacy obligations: what to pick up if Ezkey meets real use | **Parked** 2026-11-05 — proportionate reminder; reopen on a real adopter or personal data beyond lab use | On trigger |
| `I-2026-0009` | Global controllers registry | **Dropped** 2026-05-24 — living registry downscoped; drop rationale in [`ideas/I-2026-0009-global-controllers-registry.md`](ideas/I-2026-0009-global-controllers-registry.md); archived stub [`api-controllers-registry.md`](../api-controllers-registry.md) | n/a |
| `I-2026-0031` | SDK dogfood: first-party consumption and honest narrative | **Parked** 2026-06-30 — pre-analysis complete (layers A/B, no Admin UI → Integration SDK); deferred for September operable-release focus. Insight: [`grill-sessions/2026-06-30-sdk-dogfood-grill-me.md`](grill-sessions/2026-06-30-sdk-dogfood-grill-me.md). `I-2026-0004` unchanged. | post–Sept 2026 milestone or distribution trigger |
| `I-2026-07-05-distilled-admin-platform-starter` | Distilled admin platform starter (`ezkey-app-starter`) | **Parked** 2026-07-05 — grill complete (D1–D10); external greenfield starter, not lite platform. Insight: [`grill-sessions/2026-07-05-distilled-admin-platform-starter-grill-me.md`](grill-sessions/2026-07-05-distilled-admin-platform-starter-grill-me.md). | post–Sept 2026 milestone or distribution trigger |
| `V-2026-10-08-global-admin-announcements` | Global Admin announcements (Annonces), dashboard widget v1 | **Parked** 2026-10-08. Locks settled; CR2 amendments recorded; yields to Play closed testing (P1). Stopgap while parked: `EZKEY_ORGANIZATION_DESCRIPTION` (header instance description, redeploy). Mobile Play testers are out of reach by design (they are not tenant admins on the dashboard path). Vision: [`../vision/V-2026-10-08-global-admin-announcements.md`](../vision/V-2026-10-08-global-admin-announcements.md). | Re-entry: (a) more than 5 active Tenant Admins Marc cannot reach by email (anonymous evaluators included) · (b) a planned community reset or upgrade affecting them · (c) an adopter request |
| `I-2026-10-21-inverted-challenge-code-mode` | Inverted challenge-code mode (mobile shows, integration enters) | **Archived** 2026-12-02 — superseded by [ADR-0021](../architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist): codes travel in one direction only (#1646). Idea: [`ideas/I-2026-10-21-inverted-challenge-code-mode.md`](ideas/I-2026-10-21-inverted-challenge-code-mode.md). | n/a |
| `I-2026-07-07-auth-attempt-challenge-protection` | Auth attempt challenge protection strategy (lifecycle minimization) | **Archived** 2026-12-08, not implemented — a 2-digit code of a finished attempt is of no use to an attacker, so no cleanup code is added (#1653). Idea: [`ideas/I-2026-07-07-auth-attempt-challenge-protection.md`](ideas/I-2026-07-07-auth-attempt-challenge-protection.md). | n/a |
| `I-2026-12-02-third-party-approval` | Approval by a third party, and what-you-see-is-what-you-sign | **Parked** 2026-12-02 — outside the interaction invariant ([design principle §18](../design-principles.md)); contextual authentication retired in #1650. Idea: [`ideas/I-2026-12-02-third-party-approval.md`](ideas/I-2026-12-02-third-party-approval.md). | A real adopter with a written use case |
| `I-2026-07-17-desktop-authenticator-reference-app` | Desktop authenticator reference app (mobile-like enrollment and approval) | **Parked** 2026-11-24 (#1491) — the canonical reference stays the mobile app; the desktop role goes to a conforming third-party authenticator on `ezkey_dart` (the Open Authenticator fork), which already carries the key store contract and the tier signaling this idea scoped. Idea: [`ideas/I-2026-07-17-desktop-authenticator-reference-app.md`](ideas/I-2026-07-17-desktop-authenticator-reference-app.md). | Re-entry: (a) no signed desktop build of a conforming authenticator available to adopters · (b) an adopter needs a permissively licensed desktop authenticator it can rebrand · (c) the path for a device that cannot scan cannot be delivered in a third-party desktop client |
