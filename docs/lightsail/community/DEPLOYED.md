# Community deploy ledger (ezkey.online)

**Source of truth** for what is live on the **community** surface (deploy SHA / timing).
Public product hostnames (served vs not served, DNS, expected `/` codes): see
[`../community-host.md`](../community-host.md) § *Product hostnames (ezkey.online)*.

- **Admin UI** — Cloudflare Pages (not a VM container)
- **APIs / Demo Login** — Lightsail Docker host behind Caddy

Normative rules: [`../VERSIONING_AND_DEPLOY_TRACEABILITY.md`](../../VERSIONING_AND_DEPLOY_TRACEABILITY.md).

History of this file (git log) is the deploy history. Update **only after** a successful
publish — see that doc § *Update procedure*.

**Traceability lock:** record the **full git SHA**. Docker `*:latest`, npm `0.0.0`, and
actuator/health with no version string are **not** deploy identity.

**Window rules** (compose flags, `verify-grants.sh` stdin, `--apis-only`, Rootbeer `.env`,
tenant integrations, Admin UI publish order, Admin UI revocation, manual DNS):
[`../community-host.md`](../community-host.md) § *Window rules*.

**Upgrade playbook** (cold-agent executable window: one go, three guards, commands, rollback):
[`UPGRADE-PLAYBOOK.md`](UPGRADE-PLAYBOOK.md). Scripts:
[`../../../scripts/lightsail/window/`](../../../scripts/lightsail/window/).

## Current

| Field | Value |
|-------|-------|
| **Surface** | community (ezkey.online) |
| **Full git SHA** | `cbe1b7511bf754ee34b50a9e770ecd752ecd3875` |
| **Short SHA** | `cbe1b751` |
| **Deployed at (UTC)** | 2026-12-10T19:22:38Z |
| **Operator** | Deploy |
| **Note** | Supervised window 2026-12-10 America/Toronto, from `9a61b7de` (Flyway V36) to `cbe1b751` (Flyway V38), one go from Marc for the announced window and target SHA (playbook, three guards; option A: `--stop-apis-first`, demo-login included). Scope: #1764 / #1771 partition attach (`create_monthly_partition` replaced by V37 then V38), #1778 audit chain gap check in its own transaction, #1733 client IP truncation in application logs, Admin UI #1774 contact-email "recommended" label, plus dependency and docs merges already on `main`. `demo-login` moved to `cbe1b751` (code identical to `9a61b7de`; SDK demo script removed only); `connector-smtp` stayed at `490181e1`. No compose / Caddyfile / `.env` change. Guard 1 (TS `20261210-1358`): DB dump 2 039 801 bytes, `pg_restore --list` 1336 lines, SHA-256 verified, copied off the VM; key archive copied off the VM and removed from the VM; Lightsail snapshot `pre-cbe1b751-20261210-1358` available; images tagged `:rollback-pre-cbe1b751`. Deploy: `d3-deploy.sh --sha cbe1b7511bf754ee34b50a9e770ecd752ecd3875 --stop-apis-first --with-migration --with-db-grants --services admin-api,auth-api,integration-api,demo-login`; consumers stopped 14:20:08 ET (2026-12-10T19:20:08Z); migration exit 0, V37 and V38 applied (both `CREATE OR REPLACE FUNCTION create_monthly_partition`, no table/column change); db-grants exit 0; recreate one at a time: admin-api 30 s, auth-api 30 s, integration-api 33 s, demo-login 30 s (time to healthy); grants OK; keyset unchanged (version 1, same kid). Outage: **~1 min 54 s** for the three APIs (stopped 19:20:08Z, integration-api healthy 19:22:02Z), **~2 min 26 s** including demo-login (healthy 19:22:34Z). Admin UI (Pages project `admin-ui-ezkey-online`, branch `main`) published from `cbe1b751` as deployment `4df03b7a` (previous `2b05b4fb`, `9a61b7de`); the served bundle shows the #1774 "(recommended)" / "(recommandé)" label. API Shield unchanged: no upload, community OpenAPI artifacts identical to the uploaded schemas (Auth `74f12587…`, Integration `91a00c73…`). Public smoke 14:24:52 ET: admin-api 401, auth-api **403**, integration-api 401, demo-login `/healthz` 200, Admin UI `/` and `/login` 200; `instance-info` `gitShortSha` `cbe1b75`; logs: no ERROR, 0 `Using generated security password`, 0 secret-like lines, Caddy 0 errors since deploy. Guard 2 (trusted proxies): GO at 16:30 ET — 2 distinct public client IPv4 addresses on admin-api, Caddy and audit agree, none private, Docker, or Cloudflare edge; both seen 15:06–15:08 ET, when Marc did the two Admin UI logins from two egress networks. Guard 3: Admin UI MFA login by Marc succeeded (audit `ADMIN_LOGIN` SUCCESS with paired `AUTH_ATTEMPT_PENDING`/`AUTH_ATTEMPT_RESPOND`, 15:06–15:08 ET); **Demo Login not performed** (Marc lost his enrollment; under discussion with the team) — Marc considers the guards conclusive. An `ENROLLMENT_REVOKED` audit row at 15:09 ET is noted without attribution. Rollback path: V37/V38 change no mapped column; dump `pre-cbe1b751-20261210-1358` and snapshot kept; rollback needs Marc's separate go. The Caddy row correction and the 10 Dec OS patch record are in separate docs PR #1783. — Deploy |

**Previous window (`9a61b7de`).** Supervised window 2026-12-08 America/Toronto, from `28a1adbb` (Flyway V32) to `9a61b7de` (Flyway V36; merge of docs PR #1716, which added `docs/lightsail/community/UPGRADE-PLAYBOOK.md` and `scripts/lightsail/window/`), one go from Marc for the window (playbook, three guards). Program context: #1646 (on-screen code selects the pending attempt); the published mobile app is incompatible with the new API format, which is expected. `demo-login` moved to `9a61b7de`; `connector-smtp` stayed at `490181e1`. Guard 1 (TS `20261208-0833`): DB dump 1 996 844 bytes, `pg_restore --list` 1341 lines, SHA-256 verified, copied off the VM; Lightsail snapshot `pre-9a61b7de-20261208-0833` available; images tagged `:rollback-pre-9a61b7de`; key archive copied off the VM and removed from the VM. Deploy: APIs stopped 08:40:25 ET (2026-12-08T13:40:25Z); Flyway 32 → 36 (V33 partition attach without writer deadlock; V34 drop challenge optional flags; V35 drop auth attempt context columns; V36 drop integration pending attempt policy); grants OK; back up 08:42:54 ET (2026-12-08T13:42:54Z); outage **2 min 29 s**. Because V34–V36 drop columns and `ddl-auto=none`, rollback needs the dump restore, not image retag alone. Admin UI (Pages project `admin-ui-ezkey-online`, branch `main`) published from `9a61b7de` as deployment `2b05b4fb` (previous `d7381d98`, `28a1adbb`). API Shield: new Auth schema `74f12587-5d85-40fe-8cd6-05782b1588a0` and new Integration schema `91a00c73-fbf9-4517-84f9-72b0701c05bf` uploaded; after Marc confirmed access and gave an explicit go, the old schemas `dbaf1673-3320-42a5-9d50-6251dd7d683e` (Auth) and `e2c8947b-ba12-4888-b77c-e1a64d9ab45b` (Integration) were deleted at about 09:04 ET; afterwards `--list` shows `schema_count` 2 (only the two new schemas, both enabled); mitigation unchanged (Block). Public verification after deploy and after Shield deletion: smoke admin-api 401, auth-api **403**, integration-api 401, demo-login `/healthz` 200, Admin UI `/` and `/login` 200; `instance-info` `gitShortSha` `9a61b7d`; logs: no ERROR, no `Using generated security password` warning. Guard 2 (trusted proxies): GO — admin-api saw 2 distinct public client IPv4 addresses from two egress networks (Caddy and audit agree). First Guard 2 check was NO-GO because the Admin UI browser stayed on one network while only the phone switched; a second Admin UI browser login from the other network made it GO. Guard 3 (final smoke by Marc): Admin UI MFA login as Global Admin succeeded, and the mobile Debug app in the new API format succeeded, including after a recovery code and enrollment reset, on home Wi-Fi and on 5G. ezkey.org publication planned later, outside this window. After Marc approved the cleanup list, at about 09:07 ET on 2026-12-08 the ten older Lightsail snapshots were deleted: `pre-28a1adbb-20261201-1302`, `pre-490181e1-20261201-1115`, `pre-al-2023.12.20261127-20261202-0941`, `pre-f7d798ae-20261124-1925`, `pre-pgvol-align-20261124-1505`, `pre-pg19-20261124-0807`, `pre-h1-20261123`, `post-91dc5fe3-20261122-1903`, `pre-91dc5fe3-20261122-1526`, `pre-c6d8-20261115-1242`. Two remain, both available: `pre-9a61b7de-20261208-0833` and `pre-al-2023.12.20261204-20261207-1901`. Compose on the VM: the three files. Host: `<static-ip ezkey-online-community>`. Post-window read-only checks on 2026-12-08 at 09:53 ET (America/Toronto), after Marc's go for the complementary operations S-1 and S-2 from the pre-publication security review. S-1 (API Shield, Shield token only, GET only): `--list` shows `schema_count` 2, Auth `74f12587-5d85-40fe-8cd6-05782b1588a0` and Integration `91a00c73-fbf9-4517-84f9-72b0701c05bf`, both enabled; zone schema-validation default mitigation `block`, override none. The exported schema sources are not byte-identical to the packaged artifacts because Cloudflare reformats the stored copy, but their canonical JSON (`jq -S`) is identical to the artifacts on `main` (`5f19043e`). Artifact SHA-256: Auth `052dbdb78a7dd9d7a33ad436e3d8b359dc939c288b35f0b8f8e8590e769fc52e`, Integration `eb49967820bc9f0c2a5311f40e4504f3d55283cac83e8f9ddaf9efe93fed1053`. Canonical (`jq -S`) SHA-256, identical for export and artifact: Auth `305be6c288d763f3114b031b954f51cb46c831d20124e7942c794ffdf684b5dc`, Integration `fcc94eb06a06abb21fed203c2713f2c8a939e0268274efa788b0764ec5a3846e`. The Auth artifact committed at `9a61b7de` was stale; the upload ran with `--package`, which regenerated it, and #1721 later committed that regenerated artifact. S-2 (rate-limit guard, names and booleans only): `EZKEY_RUNTIME_REQUIRE_RATE_LIMITS` is present once in the VM `.env` and is `true`, no `*RATE_LIMIT*ENABLED` key is `false`, and the variable is `true` inside the admin-api, auth-api and integration-api containers.

**Previous window (`28a1adbb`).** Supervised window 2026-12-01 13:02–14:18 America/Toronto (2026-12-01T18:02Z–19:18Z), from `490181e1` (Flyway V32) to `28a1adbb` (Flyway still V32), one go from Marc for the whole window (runbook v5, three guards). Scope: #1625 Auth API respond (single connection) and permit-all allow-list guard, #1624 Admin UI login 429 warning and false 24 h integrity gap, plus the dependency and docs merges already on `main` at the tip used for this window. No new Flyway migration, no compose / Caddyfile / `.env` change, no Caddy or JavaMelody collector recreate, no API Shield upload (community OpenAPI artifacts unchanged). `demo-login` and `connector-smtp` left at `490181e1`. Guard 1: `pg_dump` (verified with `pg_restore --list`, copied off the VM, checksum OK), separate key archive off the VM, snapshot `pre-28a1adbb-20261201-1302` (name in ET), images tagged `:rollback-pre-28a1adbb`. Images built on the operator machine with the revision label and shipped with `export-backend-images-to-lightsail.sh --target community --apis-only --remove-remote-tars` (admin-api, auth-api, integration-api only). Order: one service at a time with `--no-deps --no-build --force-recreate`: admin-api 30 s, auth-api 30 s, integration-api 30 s (time to healthy). Keyset unchanged (version 1, same kid). `verify-grants.sh` passed with `EZKEY_POSTGRES_CONTAINER=ezkey-exp-postgres`. Flyway remained 32/32. Guard 2 (trusted proxies): two egress networks gave two distinct client IPs in the Caddy admin-api access log (`/api/v1/admin/auth/*` only) and in the audit log for `ADMIN_API` events, same set, none private, Docker, or Cloudflare edge. Guard 2 compares only those admin-api events, because Caddy logs only `/api/v1/admin/auth/*` (`log_skip` on other paths; auth-api, integration-api and demo-login have no access log); `INTEGRATION_API` `AUTH_ATTEMPT_CREATED` rows from an internal creator (expected private IP) are excluded. Guard 3: operator Admin UI login (`admin.community`, MFA) and Ezkey app authentication on the Pixel, both passed. Public probes: admin-api 401, auth-api **403**, integration-api 401, demo-login `/healthz` 200, Admin UI `/` and `/login` 200. #737 check: 0 `Using generated security password` lines in all containers. Admin UI (Pages project `admin-ui-ezkey-online`, branch `main`) published from `28a1adbb` as deployment `d7381d98` (previous `11647322`, `490181e1`), with `_headers` from the build. API Shield schemas unchanged (`dbaf1673` Auth, `e2c8947b` Integration); mitigation unchanged. ezkey.org not republished. Compose on the VM: the three files, unchanged. Host: `<static-ip ezkey-online-community>`. After this window `origin/main` moved to `14fa8b6d` (#1627, mobile iOS only); the served runtime SHA remains `28a1adbb`.

**Previous window (`490181e1`).** Supervised window 2026-12-01 11:15–11:38 America/Toronto (2026-12-01T16:15Z–16:38Z), from `f7d798ae` (Flyway V31) to `490181e1` (Flyway V32), one go from Marc for the whole window (runbook v5, three guards). Scope: #1586 hardening (admin login decoy key, rate-limit startup guard, `cap_drop: ALL` / `no-new-privileges` on the app containers, collector and connector), #1604 R5 per-IP wait cap, Caddy `defer` (#1554) and pinned image digest (#1546), V32 re-encryption batch heal, auth-api 403 on unknown routes (78880612), Admin UI changes since `f7d798ae`. Guard 1: `pg_dump` (verified with `pg_restore --list`, copied off the VM, checksum OK), separate key archive off the VM, snapshot `pre-490181e1-20261201-1115` (name in ET), images tagged `:rollback-pre-490181e1` (migration, admin-api, auth-api, integration-api, demo-login, connector-smtp, JavaMelody collector, caddy). `.env`: two keys added (`EZKEY_ADMIN_LOGIN_DECOY_KEY` empty, derived from the audit HMAC key; `EZKEY_RUNTIME_REQUIRE_RATE_LIMITS=true`), backup `*.bak.pre-490181e1` (mode 600); `EZKEY_DB_CRYPTO_PASSWORD` unchanged. The three compose files and `Caddyfile.ezkey-online` synced from `490181e1` after a diff (sha256 equal to the repo). Images built on the operator machine with the revision label and shipped with `export-backend-images-to-lightsail.sh --target community --include-demo-login --remove-remote-tars` (connector included, no `--apis-only`). Order: db-grants (exit 0), migration (exit 0, V32 applied), then one service at a time with `--no-deps --no-build --force-recreate`: admin-api 30 s, auth-api 30 s, integration-api 33 s, demo-login 30 s, connector-smtp 33 s (time to healthy); then caddy (pinned digest, `cap_drop: ALL` + `NET_BIND_SERVICE`, `DAC_READ_SEARCH`) and the JavaMelody collector (same 2.9.0 image, recreated for `cap_drop`). Postgres not recreated. Keyset unchanged (version 1, same kid). `verify-grants.sh` passed with `EZKEY_POSTGRES_CONTAINER=ezkey-exp-postgres`. Guard 2 (trusted proxies): two egress networks gave two distinct client IPs in the Caddy log and in the audit log (app view), same set, none private or Cloudflare. Guard 3: operator Admin UI login (`admin.community`, MFA) and Demo Login authentication from the Ezkey app on the Pixel, both passed. Public probes: admin-api 401, auth-api **403**, integration-api 401, demo-login `/healthz` 200, Admin UI `/` and `/login` 200; `instance-info` reports `gitShortSha` `490181e`. #737 check: 0 `Using generated security password` lines in all containers. Admin UI (Pages project `admin-ui-ezkey-online`, branch `main`) published from `490181e1` as deployment `11647322` (previous `17e34806`, `f7d798ae`), with `_headers` from the build. API Shield: Auth schema re-uploaded as `dbaf1673-3320-42a5-9d50-6251dd7d683e` (response fields `productVersion`, `gitShortSha` added); previous Auth schema `e4643f88` deleted after the checks; Integration schema `e2c8947b` unchanged (no re-upload); mitigation unchanged. ezkey.org not republished (already live from `50fa9661`). Compose on the VM: the three files. Host: `<static-ip ezkey-online-community>`.

**Previous window (`f7d798ae`).** Supervised window 2026-11-24 14:25–14:58 America/Toronto (2026-11-24T19:25Z–19:58Z), from `91dc5fe3` to `f7d798ae`, one go per step. Scope: Spring Boot 4.1.2 → 4.2.0 (Spring Framework 7.1.0, Flyway 12.11.0), Temurin 25 JRE base digest refresh, #1462 lazy EncryptionOperations, #1448 Integration API concurrent API key fix, #1455 enrollment Name / User ID (Admin UI). No Flyway migration (still V31), no `.env`, Caddyfile, or compose change, no OpenAPI change (API Shield schemas not re-uploaded). The Rootbeer lab CleanStart stack was rebuilt on the same SHA first (PostgreSQL 19, Flyway V31, keyset and HMAC checks green). Snapshot `pre-f7d798ae-20261124-1925` (name in UTC) first; `.env` and the three compose files backed up as `*.bak.pre-f7d798ae` (mode 600); images tagged `:rollback-pre-f7d798ae` (migration, admin-api, auth-api, integration-api at `91dc5fe3`; connector-smtp at `c6d89274`; demo-login at `91dc5fe3`). Images built on the operator machine with the revision label and shipped with `export-backend-images-to-lightsail.sh --target community` (connector included, no `--apis-only`, no `--remote-up`, no `--sync-operator-files`). Order: db-grants (exit 0), migration (exit 0, no-op), then one service at a time with `--no-deps --no-build --force-recreate`: admin-api **34.3 s**, auth-api **31.7 s**, integration-api **32.0 s**, connector-smtp **31.5 s** (time to healthy; email delivery only for the connector). Keyset unchanged (version 1, same kid). `verify-grants.sh` passed with `EZKEY_POSTGRES_CONTAINER=ezkey-exp-postgres`. Public probes on canon (admin-api 401, auth-api 404, integration-api 401, demo-login `/healthz` 200, Admin UI `/` and `/login` 200). Admin UI (Pages project `admin-ui-ezkey-online`) published from `f7d798ae` as deployment `17e34806` (previous `b5e55858`, `91dc5fe3`); headers and CSP unchanged; operator login and MFA passed. ezkey.org not republished (no site change since #1453, already live). Not changed in this window: demo-login stays at `91dc5fe3` (no code change), JavaMelody collector stays on its 2026-11-15 build (Temurin 21 base refresh deferred to its own step), postgres and caddy not recreated. Compose on the VM: the three files. Host: `<static-ip ezkey-online-community>`.

**Previous window (`91dc5fe3`).** Supervised window 2026-11-22 15:26–19:06 America/Toronto (2026-11-22T20:26Z–2026-11-23T00:06Z), from `c6d89274` (Flyway V29) to `91dc5fe3` (Flyway V31). Keyset unchanged (v1). DB role passwords rotated (#1017) with `scripts/db/rotate-role-passwords.sh` (merged in #1447). Demo Login is deployed and replaces the Acme demo app; the Demo Login integration is in its own tenant. Acme demo app, its volumes, DNS record, and integrations are retired; keys were revoked in the Admin UI (MFA), not by SQL. Admin UI (Cloudflare Pages project `admin-ui-ezkey-online`, production branch `main`, API base `https://admin-api.ezkey.online`) published from `91dc5fe3`. ezkey.org published from `91dc5fe3`. Auth API Shield schema refreshed; mitigation remains Block. `EZKEY_ADMIN_CORS_ALLOWED_ORIGINS` is the Admin UI origin only (`https://admin-ui.ezkey.online`); legacy `EZKEY_EVALUATOR_*` keys removed. Compose on the VM remained three files: `docker-compose.yml` + `docker-compose.javamelody.yml` + `docker-compose.connector-smtp.yml` (a transitional fourth file was used 2026-11-24 between the PostgreSQL 19 window and the volume name alignment; see § PostgreSQL). Host OS was Amazon Linux 2023.12.20261102 during that window (no OS window; see § Host OS for the later H1). Stack SHA unchanged by the 2026-11-23 H1 and the 2026-11-24 PostgreSQL 19 window. Host: `<static-ip ezkey-online-community>`.

## Email delivery (opt-in SMTP connector)

Enabled 2026-11-15 ~19:15 ET / America/Toronto (~2026-11-16T00:15Z), after the `c6d89274`
API upgrade (git history of this file). Opt-in
([ADR-0018](../../../product-docs/global/architecture-decisions.md#adr-0018--connector-spi-for-external-services)):
the on-screen QR stays the path when this connector is absent.
Runbook: [`../community-host.md`](../community-host.md) § *Email delivery connector (Amazon SES)*.

| Field | Value |
|-------|-------|
| **Overlay** | `docker-compose.connector-smtp.yml` |
| **Service** | `ezkey-exp-connector-smtp` |
| **Image** | `ezkey-connector-smtp`, built from `490181e10ca465cddb0d560ea52eea59ed42aa16` (`490181e1`); stayed through the `28a1adbb`, `9a61b7de`, and `cbe1b751` windows (no recreate). Prior: `f7d798ae` (recreated alone 2026-11-24, 31.5 s) |
| **Version** | `0.2.0-SNAPSHOT` |
| **Contract** | v1 |
| **Template** | `enrollment-qr` (en, fr) |
| **Provider** | AWS SES, region `ca-central-1`, **sandbox** (verified recipients only) |
| **Sender** | `no-reply@mail.ezkey.org` |
| **Admin API** | Recreated with the connector overlay (~32 s). Stack SHA unchanged (`c6d89274`). |
| **Proof** | Operator end-to-end test send from Admin UI succeeded. |

**Compose on this VM.** Every `docker compose` command uses all three files:
`docker-compose.yml` + `docker-compose.javamelody.yml` + `docker-compose.connector-smtp.yml`.
The 2026-11-22 window (`91dc5fe3`) kept this set. Recreating admin-api without
`docker-compose.connector-smtp.yml` drops email delivery with no error. The image line above is
the connector build live on the community host (`490181e1`); the **Current** row is the stack SHA.

**Secrets.** SMTP credentials stay in `connector-smtp.env` (mode 600) on the VM only. The delivery
token stays in the VM `.env`. Neither file is in git.

**Rollback.** Recreate admin-api with only `docker-compose.yml` and `docker-compose.javamelody.yml`,
then remove the connector container. Integrated delivery resumes.

## PostgreSQL

Major line change 18 → 19 ([#1421](https://github.com/mgagp/ezkey/issues/1421) lot 2, after
#1474). Runbook: [`../community-host.md`](../community-host.md) § *PostgreSQL major upgrades (#1421)*.

| Field | Value |
|-------|-------|
| **Line** | PostgreSQL 19, image `postgres:19-alpine` |
| **Window** | 2026-11-24, supervised; API outage 08:18:12–08:29:42 America/Toronto (2026-11-24T13:18:12Z–13:29:42Z), **11 min 30 s** |
| **Method** | Lightsail snapshot first; `pg_dump -Fc` of `ezkey_db` and `pg_dumpall --globals-only` with the PostgreSQL 19 client; restore onto a **fresh** volume on `postgres:19-alpine`. The previous PostgreSQL 18 volume is kept as the fallback. Dumps stay off git. |
| **Flyway** | Schema already at V31: no-op on restart. Flyway 12.4.0 logged the expected warning that PostgreSQL 19.0 is newer than its latest verified version; not a failure. Flyway 12.11.0 (Spring Boot 4.2.0, `f7d798ae` window) still logs it; accepted. Posture: follow the Flyway version Spring Boot manages, no separate pin. Check the schema with `installed_rank` (31). |
| **Keyset** | Unchanged (version 1). The kid value stays in operator notes. |
| **Checks** | Public API probes healthy after the window; functional tests by Isabelle and Marc passed. |
| **Stack SHA** | Unchanged (`91dc5fe3`) by this window; moved to `f7d798ae` in the 2026-11-24 afternoon app window, see **Current**. |
| **Volume name alignment** | Done 2026-11-24, 10:23:48–10:25:42 America/Toronto (2026-11-24T15:23:48Z–15:25:42Z), **1 min 54 s**: PostgreSQL 19 data copied back into the stock `postgres-data` volume; temporary host-only override removed. A first attempt at 10:19 was rolled back (1 min 53 s) on a false `verify-grants.sh` failure (lab container name default; set `EZKEY_POSTGRES_CONTAINER=ezkey-exp-postgres`). |
| **Leftovers** | Pre-alignment backup volumes and the previous compose file backup may remain on the host. Snapshot `pre-pgvol-align-20261124-1505` was deleted 2026-12-08 ~09:07 ET with Marc's approved cleanup list (see **Current**). |

**Compose on this VM.** Main's stock three files (`docker-compose.yml` +
`docker-compose.javamelody.yml` + `docker-compose.connector-smtp.yml`), `postgres:19-alpine` on
`postgres-data`, no override. Decision: no migration-specific override survives the upgrade
(Marc, 2026-11-24, [#1421](https://github.com/mgagp/ezkey/issues/1421)).

## Host OS

Host OS hygiene lane: [`product-docs/global/hygiene/host-os/README.md`](../../../product-docs/global/hygiene/host-os/README.md)
(#909). Update these fields after each H1/H2/H3 campaign (not on app-only deploys). Signal:
`./scripts/lightsail/os-patch-check.sh --target community` (rootbeer-local only). Campaign notes:
[`campaigns/`](../../../product-docs/global/hygiene/host-os/campaigns/).

| Field | Value |
|-------|-------|
| **Blueprint / line** | Amazon Linux 2023 (`amazon_linux_2023`) |
| **releasever (locked)** | `2023.12.20261209` |
| **Kernel (`uname -r`)** | `6.1.193-244.420.amzn2023.x86_64` |
| **Last H1 (security patch)** | 2026-12-10 (also 2026-12-07, 2026-12-02, 2026-11-23) |
| **Last H2 (AL2023 minor + reboot)** | never |
| **Last H3 (major / new instance)** | never |
| **Last pre-intervention snapshot** | `pre-al-2023.12.20261209-20261210-1333` (manual; automatic snapshots off; retained). Older snapshots still kept pending Marc rotation: `pre-9a61b7de-20261208-0833`, `pre-al-2023.12.20261204-20261207-1901`. |
| **Host OS note** | H1 done 2026-11-02: AL2023.12.20261102, kernel 6.1.189. 2026-11-15 #1177 applied: hybrid PQ key exchange on the operator SSH channel; authentication still classical. 2026-11-22 app window did not patch the OS (releasever unchanged). H1 done 2026-11-23: AL2023.12.20261102 / kernel 6.1.189-236.400 → AL2023.12.20261120 / kernel 6.1.190-237.442, outage 11:08:52–11:12:03 America/Toronto (2026-11-23T16:08:52Z–16:12:03Z, **3 min 11 s**), snapshot `pre-h1-20261123`. H1 done 2026-12-02: `2023.12.20261120` → `2023.12.20261127`, kernel `.442` → `.446`, snapshot `pre-al-2023.12.20261127-20261202-0941`, outage **1 min 53 s**, `BEHIND=0` after — see campaign note. H1 done 2026-12-07: `2023.12.20261127` → `2023.12.20261204`, kernel `.446` → `6.1.192-240.417` (glibc 2.34-231, openssl-libs 3.5.8 among 43 packages), snapshot `pre-al-2023.12.20261204-20261207-1901`, outage **1 min 55 s** (19:05:17–19:07:12 America/Toronto), `BEHIND=0` after — see campaign note. H1 done 2026-12-10: `2023.12.20261204` → `2023.12.20261209`, kernel `6.1.192-240.417` → `6.1.193-244.420` (23 packages: kernel, containerd, runc, glibc, dbus, systemd, libyaml among them; Docker client/engine unchanged), snapshot `pre-al-2023.12.20261209-20261210-1333`, outage **1 min 36 s** (13:38:00–13:39:43 America/Toronto), `BEHIND=0` after — see campaign note. |

## Historical note — admin `challenge_required` (2–3 Dec 2026)

Targeted SQL on the live community database set `ezkey_admin.challenge_required = true` on
**nine** admin accounts (ED-16 immediate measure; dump taken first; no container restart). Ledger
style only: account identities stay in operator notes, not here. Flyway **V34** (applied in the
`9a61b7de` window, 2026-12-08) dropped that column; this note is history only — the product rule is
challenge-required for every admin login. Do not run ED-16 rollback SQL after V34.

## Transport TLS (post-quantum key exchange)

Hybrid X25519MLKEM768 (classical X25519 + ML-KEM-768) protects recorded HTTPS against a future
quantum break of the key exchange. It is negotiated per hop only when both ends support it.
Re-probe after any Caddy image refresh or Cloudflare TLS change:
`./scripts/lightsail/tls-pq-probe.sh` (edge) and
`./scripts/lightsail/tls-pq-probe.sh --origin --target community` (origin; rootbeer-local only).
Map: [`V-2026-09-15-post-quantum-crypto-posture`](../../../product-docs/global/vision/V-2026-09-15-post-quantum-crypto-posture.md) § TLS layer (#1174).

| Field | Value |
|-------|-------|
| **Last probe (UTC)** | 2026-11-03T15:29Z (workstation OpenSSL 3.5.7; host OpenSSL 3.5.8) |
| **Client → Cloudflare edge** | **X25519MLKEM768** on `admin-api`, `auth-api`, `integration-api`, `demo-acme` (`.ezkey.online`); negative control (X25519 only) → X25519. TLS 1.3, `TLS_AES_256_GCM_SHA384`. |
| **Origin (Caddy accepts)** | **X25519MLKEM768** on the same four SNI names, probed on the host against `127.0.0.1:443`; control → X25519. TLS 1.3, `TLS_AES_128_GCM_SHA256`. |
| **Cloudflare → origin (Cloudflare chooses)** | Not observable from outside. Cloudflare Automatic Key Exchange prefers X25519MLKEM768 toward origins that support it ([changelog 2026-07-21](https://developers.cloudflare.com/changelog/post/2026-07-21-automatic-origin-key-exchange/), [docs](https://developers.cloudflare.com/ssl/post-quantum-cryptography/pqc-to-origin/)). Documented behaviour + proven origin capability; not directly proven. |
| **Caddy** | `v2.11.9`, image `caddy:2-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0` (pinned digest; same pin on `main` in `experimental-hybrid/lightsail/docker-compose.yml`); community Caddyfile has no `curves` override (Caddy ≥ 2.10 defaults). |
| **Not covered** | Local `docker-compose.with-proxy.yml` Caddy is plain HTTP (no TLS hop). Ezkey mobile and PIA/SDK client stacks decide their own hop. Admin SSH channel: see note. |
| **Admin SSH note** | 2026-11-15 #1177 applied. Hybrid PQ key exchange on the operator SSH channel; authentication still classical. Drop-in `/etc/ssh/sshd_config.d/40-pq-kex.conf` (`root:root` `0600`) on OpenSSH 9.9p1, crypto policy `DEFAULT`. `sshd -T` `kexalgorithms` starts with `mlkem768x25519-sha256`, then `sntrup761x25519-sha512@openssh.com`, then the previous classical list (including `curve25519-sha256`). Classic fallback stays. Rebuilds install the same file from `bootstrap-host.sh`. |

**Probe hostnames.** The 2026-11-03 row names `demo-acme`. That hostname was retired on
2026-11-22. The next probe uses `demo-login` in its place.

## Optional tag

After updating this table, operators may move lightweight tag `deploy/community` to the same
full SHA. Tags are convenience only; this file remains SOOT.
