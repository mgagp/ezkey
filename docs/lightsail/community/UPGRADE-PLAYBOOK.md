# Community upgrade playbook (ezkey.online)

Executable kept-DB upgrade procedure for the **community** instance. Written for a **cold
collaborator agent** that reads only this repository: prerequisites, exact commands, checks,
expected results, evidence to record, stop conditions, and rollback.

**Audience:** Deploy (operator / rootbeer-local agent with SSH). Cloud agents document and open
PRs; they do not touch the host, Cloudflare, or AWS.

**Canon companions:**

- [`../community-host.md`](../community-host.md) § *Non-destructive upgrade (checklist)* A–I,
  § *Window model (one go, three guards)*, § *Window rules*
- Ledger: [`DEPLOYED.md`](DEPLOYED.md)
- Scripts: [`../../../scripts/lightsail/window/`](../../../scripts/lightsail/window/)
- Image export: [`../../../experimental-hybrid/scripts/export-backend-images-to-lightsail.sh`](../../../experimental-hybrid/scripts/export-backend-images-to-lightsail.sh)
- Grants: [`../../../scripts/db/verify-grants.sh`](../../../scripts/db/verify-grants.sh)
- Admin UI Pages: [`../../../scripts/cloudflare/deploy-admin-ui-production.sh`](../../../scripts/cloudflare/deploy-admin-ui-production.sh)
- API Shield: [`../../cloudflare/auth-api-schema-validation.md`](../../cloudflare/auth-api-schema-validation.md),
  [`../../cloudflare/integration-api-schema-validation.md`](../../cloudflare/integration-api-schema-validation.md)

**Not this playbook:** Host OS H1/H2/H3 (AL2023 `dnf upgrade --releasever=…`). Cold-start
checklist: [`product-docs/global/hygiene/host-os/README.md`](../../../product-docs/global/hygiene/host-os/README.md).

**Placeholders only.** Never paste origin IPs, secrets, tokens, PEM contents, or keystores into
tickets, chat, or git. Use `<ssh-host>`, `<compose-dir>`, `<operator-backup-dir>`,
`<operator-window-dir>`, `<pages-token>`, `<shield-token>`.

Signed: **Deploy**.

---

## 1. Window model

### One go

Marc writes **one go** in the **Deploy** thread for the announced window (target SHA named).
That go covers exactly what Marc writes. Another bot's relayed go does **not** count.

Default posture (unless Marc's written go names otherwise):

| Inside a typical window go | Outside unless Marc's go names it |
|----------------------------|-----------------------------------|
| Guard 1 backups (dump, key archive, snapshot, rollback tags) | Rollback of any kind |
| Stop / migration / recreate as planned | Dump restore or snapshot→new instance |
| Admin UI Pages publish (when UI changed) | Snapshot deletion (propose after success; wait for Marc's go) |
| API Shield **upload** of new schemas (when contract changed) | ezkey.org publish |
| Three guards + public smoke + report | Old Shield schema **deletion** (separate step; see below) |

**Old API Shield schema deletion** (for example Auth `dbaf1673…`, Integration `e2c8947b…`) is a
**separate step**, not automatic at the end of the window. Delete the old schemas only once
**both** are true: (1) the new schemas are uploaded and the new format is deployed, and
(2) Marc has confirmed in the Deploy thread a **successful Global Admin access** to the
community instance. Until that confirmation, leave the old schemas in place.

If `origin/main` is no longer the announced target SHA at launch: **stop** and reconfirm the
target with Marc.

### Three guards only (no extra gates)

1. **Fresh DB backup** before any change: `pg_dump -Fc` verified (`pg_restore --list`), copied
   off the VM with SHA-256 OK; separate key archive off the VM; Lightsail snapshot `available`;
   image tags `:rollback-pre-<short>`. When migrations drop columns, the dump **is** the
   rollback path — it is not optional.
2. **Trusted proxies** once after deploy: **two Admin UI browser logins**, each from a
   **different egress network**, so two distinct client IPs appear on **admin-api** (Caddy
   logs only `/api/v1/admin/auth/*`; compare audit `api_name='ADMIN_API'`; exclude internal
   `INTEGRATION_API` `AUTH_ATTEMPT_CREATED`). Auth-api / mobile traffic is informational only
   and does **not** satisfy Guard 2 — Caddy does not access-log those paths. Never print the
   IPs.
3. **Final smoke:** Admin UI `admin.community` passwordless + MFA (human on their device), plus
   the Demo Login / app path named in the window plan.

Stop only when a guard fails or a hard check fails (migration non-zero, new keyset materializing,
API never healthy). Do not invent extra approval gates.

---

## 2. Parameters

```bash
SHA=<full-target-git-sha>
SHORT=${SHA:0:8}          # backup / snapshot / rollback tag stem
PREV=<full-previous-deployed-sha>
TS=$(date +%Y%m%d-%H%M)
WT=<throwaway-worktree-at-$SHA>          # not the main checkout
# On the host, from <compose-dir>:
C="docker compose -f docker-compose.yml -f docker-compose.javamelody.yml -f docker-compose.connector-smtp.yml"
```

Operator-machine env (gitignored paths, never committed):

```bash
export EZKEY_WINDOW_DIR=<operator-window-dir>
export EZKEY_WINDOW_BACKUP_DIR=<operator-backup-dir>
export LIGHTSAIL_SSH_HOST=<ssh-host>   # usually the Host alias from community-host.md § 3
export AWS_PROFILE=ezkey-lightsail
```

### Forbidden

`down -v`, `--clean-start`, `--remove-orphans` (during a window), blind `--sync-operator-files`,
`--remote-up`, `source .env`, `set -x` near secrets.

### Git Bash (Windows)

- `MSYS_NO_PATHCONV=1` **only** for `docker exec` commands that carry a `/path`.
- Quote flags a CRLF `sed` could truncate (example: `uname '-r'`).

---

## 3. Prerequisites (operator machine)

- Coordinate with any lab Clean Start on Rootbeer: building retags `ezkey-*:latest` in local
  Docker.
- AWS profile `ezkey-lightsail`, region `ca-central-1`, instance `ezkey-online`.
- Pages credentials: `~/.config/ezkey/cloudflare-pages.env` (`CLOUDFLARE_API_TOKEN`,
  `CLOUDFLARE_ACCOUNT_ID` only; mode 600). Shield token (`CLOUDFLARE_API_SHIELD_TOKEN`) stays
  separate (export or repo-root `.env` for Shield scripts only). Read key-by-key; never source
  wholesale; never display. Pages and Shield tokens are **never** mixed in the same call.
- Scripts present under `scripts/lightsail/window/` (this repo).

---

## 4. Steps (generic)

### 4.0 Target (local, read-only)

```bash
git fetch origin
[ "$(git rev-parse origin/main)" = "$SHA" ] || echo "STOP: main moved — reconfirm target"
git worktree add "$WT" "$SHA"
git -C "$WT" rev-parse HEAD   # must equal $SHA
```

### 4.1 Host pre-check (read-only; covered by the window go)

```bash
./scripts/lightsail/window/rh.sh --window-dir "$EZKEY_WINDOW_DIR" \
  h0-state.sh --sha "$SHA"
# Record from the script output (names / counts / versions only — never key material):
#   Flyway max rank/version (expected = previous ledger value)
#   DB owner (datname|owner) for a possible dump restore --db-owner
#   CHALLENGE key names; any *CHALLENGE_DIGITS*=1 → STOP (admin-api @Min(2))
#   Keyset metadata: version|length|last_updated (community-host.md § B.3–B.4)
```

### 4.2 Guard 1 — backups

```bash
./scripts/lightsail/window/rh.sh --window-dir "$EZKEY_WINDOW_DIR" \
  g1-backup-host.sh --sha "$SHA" --ts "$TS"
./scripts/lightsail/window/rl.sh --window-dir "$EZKEY_WINDOW_DIR" \
  g1-copy.sh --sha "$SHA" --ts "$TS" --backup-local "$EZKEY_WINDOW_BACKUP_DIR"
./scripts/lightsail/window/rl.sh --window-dir "$EZKEY_WINDOW_DIR" \
  g1-snapshot.sh --sha "$SHA" --ts "$TS"
./scripts/lightsail/window/rh.sh --window-dir "$EZKEY_WINDOW_DIR" \
  g1-rmkeys.sh --sha "$SHA" --ts "$TS"
```

**Stop** if dump, off-VM copy, checksum, snapshot `available`, or rollback tags are missing.
**Evidence:** dump bytes, `pg_restore --list` line count, Flyway before, `sha256sum -c` OK,
snapshot name `pre-<short>-<ts>` state `available`.

### 4.3 Images (local, worktree `$WT`)

```bash
cd "$WT"
export OCI_IMAGE_REVISION=$SHA
docker compose -f docker/docker-compose.yml build migration admin-api auth-api integration-api
# Build demo-login / connector-smtp only when the window plan includes them.
docker build -f ezkey-demo-login/Dockerfile \
  --label "org.opencontainers.image.revision=$SHA" -t ezkey-demo-login:latest .
for i in ezkey-migration ezkey-admin-api ezkey-auth-api ezkey-integration-api ezkey-demo-login; do
  [ "$(docker inspect --format '{{ index .Config.Labels "org.opencontainers.image.revision" }}' $i:latest)" = "$SHA" ] \
    || echo "STOP $i"
done
# Dry-run first, then ship. Include migration when Flyway changes (no --apis-only).
./experimental-hybrid/scripts/export-backend-images-to-lightsail.sh \
  --target community --include-demo-login --remove-remote-tars --dry-run
./experimental-hybrid/scripts/export-backend-images-to-lightsail.sh \
  --target community --include-demo-login --remove-remote-tars
```

Omit `--include-demo-login` / omit connector build when the plan leaves them on the previous SHA.
`--apis-only` skips the migration image — use only when Flyway did not change.

### 4.4 Deploy (host, one service at a time)

Announce the precise start time (functional outage).

**Order when Flyway runs:** stop schema consumers (if DROP COLUMN) → **migration** →
**db-grants** → recreate APIs. Compose makes `db-grants` depend on `migration`
(`service_completed_successfully`); do not invert that order.

```bash
./scripts/lightsail/window/rh.sh --window-dir "$EZKEY_WINDOW_DIR" \
  d3-deploy.sh --sha "$SHA" \
  --stop-apis-first \
  --with-migration \
  --with-db-grants \
  --services admin-api,auth-api,integration-api,demo-login
```

Drop `--stop-apis-first` only when the migration does not take `ACCESS EXCLUSIVE` locks that
hurt live writers / when images stay schema-compatible. Drop `--with-migration` /
`--with-db-grants` when the window is image-only (`--apis-only` path).

Do **not** recreate postgres, caddy, the JavaMelody collector, or connector-smtp unless the
announced plan names them.

**Stop** if migration exit ≠ 0, logs show `Materializing` / `Generating new keyset`, or a
service never becomes healthy. On a failed migration with a partial schema: **do not** restart
old images on that schema — go to § 5 (dump restore), after Marc's separate go.

**Evidence:** Flyway max version after, `org.opencontainers.image.revision` = `$SHA` on recreated
containers, kid/version unchanged, `verify-grants.sh` with
`EZKEY_POSTGRES_CONTAINER=ezkey-exp-postgres` and `</dev/null` → all checks passed.

### 4.5 Admin UI (local, Pages token only)

When the Admin UI changed:

```bash
cd "$WT"
unset CLOUDFLARE_API_SHIELD_TOKEN CLOUDFLARE_ZONE_ID
# Pages token + account id: ~/.config/ezkey/cloudflare-pages.env (or export).
# EZKEY_SKIP_DOTENV=1 skips deprecated repo-root .env (stale VITE_* risk).
EZKEY_SKIP_DOTENV=1 CLOUDFLARE_PAGES_PROJECT=admin-ui-ezkey-online \
  VITE_API_BASE_URL=https://admin-api.ezkey.online \
  VITE_GIT_SHA=$(git rev-parse --short=7 HEAD) \
  ./scripts/cloudflare/deploy-admin-ui-production.sh --build
# Verify dist/_headers; record the Pages deployment id.
```

Publish as soon as the API is healthy, before human tests
([`community-host.md`](../community-host.md) § *Window rules*).

### 4.6 API Shield (local, Shield token only)

When the Auth or Integration contract changed:

```bash
cd "$WT"
unset CLOUDFLARE_API_TOKEN CLOUDFLARE_ZONE_ID CLOUDFLARE_ACCOUNT_ID
export CLOUDFLARE_API_SHIELD_TOKEN=<shield-token> \
  CLOUDFLARE_ZONE_NAME=ezkey.online EZKEY_CLOUDFLARE_SKIP_ENV_FILE=1
./scripts/cloudflare/upload-auth-api-schema-community.sh --list
./scripts/cloudflare/upload-auth-api-schema-community.sh --upload --package
./scripts/cloudflare/upload-integration-api-schema-community.sh --upload --package
./scripts/cloudflare/upload-auth-api-schema-community.sh --list   # note new ids
```

Upload **before** Guard 3 when clients already send the new shape. Mitigation stays **Block** —
do not change WAF mitigation silently. See the schema docs § *Replace a schema*.

**Do not delete old schemas yet.** After Guards and Marc's confirmation of a successful Global
Admin access to the community instance, run `--delete <old-id>` for each previous schema,
then `--list`, and confirm each operation appears once. Deletion is not automatic at window
close.

### 4.7 Public smoke, Guard 2, Guard 3

Wait until **all** recreated APIs are healthy, then:

```bash
./scripts/lightsail/window/rl.sh --window-dir "$EZKEY_WINDOW_DIR" sm-public.sh
# expected: 401 403 401 200 200 200
curl -sS https://admin-api.ezkey.online/api/v1/public/instance-info
# gitShortSha matches ${SHA:0:7}
```

Guard 2: record `WINDOW_START` (UTC) and epoch. Perform **two Admin UI browser logins**
(passwordless path hitting `/api/v1/admin/auth/*`), **each from a different egress network**.
A mobile / Demo Device path on auth-api that sees two networks while the Admin UI browser stays
on one network is **not** enough — Guard 2 only compares admin-api Caddy + `ADMIN_API` audit
IPs. Then:

```bash
./scripts/lightsail/window/rh.sh --window-dir "$EZKEY_WINDOW_DIR" \
  g2b-trusted-proxies.sh "$WINDOW_START" "$EPOCH"
# verdict GO = ≥2 distinct IPs on Caddy and audit, sets equal, none private/Docker/Cloudflare
```

Guard 3: human Admin UI (`admin.community`) + the Demo Login / app path from the plan.
Evidence helper (counts only): `g3-smoke-evidence.sh`.

Non-blocking log checks: `h3-logs.sh`, `h4-logs.sh` — expect 0
`Using generated security password` (#737).

### 4.8 Report and cleanup

- Update [`DEPLOYED.md`](DEPLOYED.md) in a window docs PR (Marc merges): full SHA, UTC time,
  Flyway before→after, measured outage, Pages and Shield ids, kid unchanged (yes/no), guards,
  which services moved and which stayed.
- Cleanup: remote/local image tars, throwaway worktree, `/tmp` script artefacts.
- Do **not** delete the dump or the snapshot in the same window. After a successful window,
  **propose** older pre-intervention snapshots to Marc for deletion; delete only after his go.

### Known gaps (2026-12-14 window)

- **§4.4 `--stop-apis-first`:** the 2026-12-11 gap recurred on the `1fec3938` → `c2e509c7` window: `demo-login` was stopped even though it was not in `--services`, and nothing restarted it. Mitigated again with `docker start ezkey-exp-demo-login` (healthy 17:23:30Z). Still no dedicated GitHub issue for a script fix.
- **Caddy-only recreate:** `d3-deploy.sh --also-caddy` without `--services` also recreates the three APIs. For a Caddyfile-only change (for example `response_header_timeout` 95s, #784), recreate caddy alone with `$C up -d --no-deps --no-build --force-recreate caddy` after syncing the file (a plain `up -d` does not reload a bind-mounted Caddyfile). Closed 2026-12-14 13:18 ET under Marc's Caddy go.

### Known gaps (2026-12-11 window)

- **§4.4 `--stop-apis-first`:** it stops `demo-login` together with the three APIs even when `demo-login` is not in `--services`, and nothing restarts it. When `demo-login` stays on its previous image, restart it after deploy (`docker start ezkey-exp-demo-login`) and check `/healthz`.
- **§4.4 db-grants / grants check:** `db-grants` mounts `~/ezkey/scripts/db` from the VM and `d3-deploy.sh` runs the VM copy of `verify-grants.sh`. On 2026-12-11 that copy dated from 2026-11-22, so the V41 grant was not applied and the check could not see it. Before db-grants, compare the SHA-256 of the VM `scripts/db/apply-grants.sql` and `verify-grants.sh` with the target SHA, and update them from the target when a migration adds tables or grants.

### Known gaps (2026-12-10 window)

Recorded from the supervised `9a61b7de` → `cbe1b751` window; scripts unchanged until a follow-up
fixes them. (Host OS H1 gaps for the same calendar day live in docs PR #1783 / the Host OS
campaign note — different surface.)

- **§4.5 Admin UI:** run `npm ci` in `ezkey-admin-ui` before
  `scripts/cloudflare/deploy-admin-ui-production.sh --build`; a fresh worktree has no
  `node_modules`.
- **Pages credentials:** closed — use `~/.config/ezkey/cloudflare-pages.env` (only
  `CLOUDFLARE_API_TOKEN` / `CLOUDFLARE_ACCOUNT_ID`; see `scripts/cloudflare/load-pages-env.sh`
  and [`docs/cloudflare/README.md`](../../cloudflare/README.md)). Keep `EZKEY_SKIP_DOTENV=1` on
  community Admin UI publishes so a throwaway worktree never needs the Rootbeer repo-root `.env`.
- **`s0-shield-check.sh`:** compares `PREV..SHA` on committed artifacts and reported Auth
  `CHANGED` as a false positive (#1721 committed the regenerated Auth artifact after the
  8 Dec upload); it should compare against the uploaded hashes recorded in
  [`DEPLOYED.md`](DEPLOYED.md).

---

## 5. Rollback (separate go unless Marc's window go already named it)

Image retag alone is enough **only** when Flyway did not drop or reshape mapped columns.

When migrations drop columns: **dump restore** is required. Post-dump writes are lost (no SLA).

```bash
# After Marc's go naming dump restore:
./scripts/lightsail/window/rh.sh --window-dir "$EZKEY_WINDOW_DIR" \
  rollback-dump-restore.sh --sha "$SHA" --ts "$TS" \
  --dump "$EZKEY_WINDOW_BACKUP_DIR/pre-${SHORT}-${TS}/db/ezkey_db.dump" \
  --db-owner <owner-from-4.1>
```

Then republish Admin UI from `$PREV` (or reactivate the previous Pages deployment id), and
re-upload Shield schemas from `$PREV` if old schemas were deleted.

Ultimate net: new instance from snapshot `pre-<short>-$TS` — Marc only; static IP move; update
DNS A and SSH `HostName` ([`community-host.md`](../community-host.md) § Deploy pitfalls).

Image-only helper (no schema change): `rollback-images.sh` — still a separate go.

---

## Appendix A — Upcoming window `28a1adbb` (V32) → `ef3bff15` (V36)

Clearly marked instance of this playbook. Reconfirm `$SHA` against `origin/main` at launch.

| Field | Value |
|-------|-------|
| Previous (live at playbook authorship) | `28a1adbb2cdb13037037911f9b8244806d8eaead` (Flyway V32) |
| Target | `ef3bff1571a46ea8bbff412320d05a10e1dfaf9a` (Flyway V36) |
| demo-login | **Deploy** at target |
| connector-smtp | **Stay** at `490181e1` (Marc: clear; no recreate) |
| Compose / Caddyfile / `.env` keys | No operator sync expected for this delta (verify with `git diff`) |
| Admin UI Pages | **Required** (optional challenge UI removed; i18n) |
| API Shield Auth + Integration | **Upload required**; old ids `dbaf1673…` / `e2c8947b…` deleted only after Marc's Global Admin access confirmation |
| ezkey.org | **Outside this window** — publish later |
| Guard 3 (Pixel) | Debug app in the **new format**, already installed |
| After success | Propose old snapshots to Marc for deletion; delete only on his go |
| Published Play Store app | **Expected incompatible** after the window |

### Migrations

| Version | Effect |
|---------|--------|
| V33 | Partition attach without writer deadlock (`lock_timeout`, autonomous table then `ATTACH`) — no data loss |
| V34 | `DROP COLUMN` enrollment + admin `challenge_required` flags |
| V35 | `DROP COLUMN` auth_attempt `context_title`, `context_message` |
| V36 | Drop integration `pending_attempt_policy` constraint + column |

Consequence: `spring.jpa.hibernate.ddl-auto=none`. An image at `28a1adbb` on schema V36 fails on
queries that map dropped columns. **Rollback requires dump restore.**

### Scope Marc stated as clear (Deploy thread; Coordination relay)

- **connector-smtp** stays at `490181e1`.
- **ezkey.org** is published later, outside this window.
- **Guard 3 on the Pixel** uses the Debug app in the new format (already installed).
- After success, **old snapshots** are proposed to Marc for deletion; deletion waits for his go.
- Old Shield schemas `dbaf1673…` / `e2c8947b…` are deleted only after the new format is deployed
  **and** Marc confirms a successful Global Admin access (separate step; not automatic).

### Mandatory for this window

1. Guard 1 dump is the rollback path — non-optional.
2. `--stop-apis-first` before migration (avoids SQL errors from old images and lock waits).
3. migration then db-grants (`d3-deploy.sh --with-migration --with-db-grants`).
4. Recreate: admin-api, auth-api, integration-api, demo-login. Leave connector-smtp, postgres,
   caddy, collector alone.
5. Admin UI publish; Shield Auth + Integration **upload** before Guard 3 (Debug app sends the
   new respond field). Do **not** delete old schemas in the same automatic closeout.
6. Guard 3: Admin UI MFA (`admin.community`, two-digit challenge now mandatory for all admins)
   plus Pixel Demo Login with the **Debug app (new format, already installed)**.
7. After Marc confirms successful Global Admin access: delete old Shield schemas
   (`dbaf1673…`, `e2c8947b…`); `--list`; each operation once.
8. After success: propose older snapshots to Marc; delete only on his go.

### Historical note (ED-16)

On 2–3 Dec 2026, `ezkey_admin.challenge_required` was set to `true` by targeted SQL on nine
admin accounts (ledger style: counts and outcome only; no personal data). V34 drops that
column; the product rule becomes "challenge required for every admin login." ED-16 rollback
SQL scripts must **never** run after V34.

### Expected outage

Stop four services → migration (seconds on a small DB; measure live) → four recreates
(~30 s each). Plan about **3–4 minutes** of full functional outage.

---

## Appendix B — Claim corrections vs operator draft (2026-12-08)

Verified against the repository when this file landed:

| Draft claim | Correction |
|-------------|------------|
| `community-host.md` § F.1 said run `db-grants` before `migration` | Compose: `db-grants` `depends_on` `migration` with `service_completed_successfully`. Canon and this playbook use **migration then db-grants**. |
| Old Shield schema deletion inside the single window go / automatic closeout | Marc (Deploy thread, 2026-12-08 ~8:19 ET): delete old schemas only after the new format is deployed **and** Marc confirms a successful Global Admin access. Separate step; not automatic. |
| 490181e1 window ran db-grants before migration | That historical order contradicted compose dependency; do not repeat when both run. |

— Deploy
