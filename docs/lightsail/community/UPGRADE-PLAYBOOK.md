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
If Deploy briefs a helper to execute, paste Marc's go **verbatim with its timestamp** into
the helper brief; paraphrase is invalid (same rule as Host OS H1 — see
[`host-os/README.md`](../../../product-docs/global/hygiene/host-os/README.md) § *Go semantics
(H1)* / *Helper brief*; #1847 item 7).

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

- Always **Git Bash**, never `cmd.exe`. See
  [`.cursor/rules/windows-agent-shell.mdc`](../../../.cursor/rules/windows-agent-shell.mdc).
- `MSYS_NO_PATHCONV=1` **only** for `docker exec` commands that carry a `/path`.
- Quote flags a CRLF `sed` could truncate (example: `uname '-r'`).
- **PowerShell agent shell:** PowerShell rewrites `$vars` and quotes inside an inline
  `bash -lc '…'` string. Pattern used on community windows: write a `.sh` file, copy it to
  the workstation, run
  `& 'C:\Program Files\Git\bin\bash.exe' C:/Users/<operator>/<dir>/<script>.sh`, then clean
  the temp dir (#1847 item 9). Do not rely on a one-line `-lc` string for multi-step window
  work.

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
- **Throwaway worktree:** use a detached worktree at `$SHA` (do not modify the main operator
  checkout beyond `git fetch` / `git worktree add`). After the window, confirm the main
  checkout branch and SHA are unchanged (`git rev-parse`). When a Shield script must read the
  repo-root `.env` from the worktree, add a **symlink** to that `.env` inside the worktree —
  never open, print, or copy it (#1847 item 10).

---

## 4. Steps (generic)

### 4.0 Target (local, read-only)

```bash
git fetch origin
[ "$(git rev-parse origin/main)" = "$SHA" ] || echo "STOP: main moved — reconfirm target"
git worktree add --detach "$WT" "$SHA"
git -C "$WT" rev-parse HEAD   # must equal $SHA
```

A published GitHub **Release** is not required to deploy from an annotated tag when Marc's go
names that tag (community may deploy from the tag while the release is still a draft — record
the decision in the window plan).

**Derive the delta `$PREV..$SHA`** and put it in the announced plan. `$PREV` is the ledger's
current SHA; a service can be on an older one (read the ledger note).

```bash
git diff --stat "$PREV" "$SHA" -- '*db/migration*' experimental-hybrid scripts/db \
  specs/*/deployments ezkey-admin-ui ezkey-demo-login ezkey-connectors ezkey_mobile
```

From it, name: migrations (and whether a dump is the only rollback), services to recreate,
compose / Caddyfile / grants files to sync, `.env` keys, Shield schemas to upload, Pages publish,
and what the published mobile apps cannot do against the new server until a store update. If the
delta adds or retires a protocol generation, follow
[`MOBILE_PROTOCOL_TRANSITIONS.md`](../../MOBILE_PROTOCOL_TRANSITIONS.md) and check an installed app of
the previous generation after the deploy.

**Guard 3 client, before the window:** name the app or build, check its version on the device, and,
if a build or install is needed, check `adb devices` and have the APK ready before the outage.

### 4.1 Host pre-check (read-only; covered by the window go)

```bash
./scripts/lightsail/window/rh.sh --window-dir "$EZKEY_WINDOW_DIR" \
  h0-state.sh --sha "$SHA"
# Record from the script output (names / counts / versions only — never key material):
#   Flyway max rank/version (expected = previous ledger value)
#   DB owner (datname|owner) for a possible dump restore --db-owner
#   CHALLENGE key names; any *CHALLENGE_DIGITS*=1 → STOP (admin-api @Min(2))
#   Keyset metadata: version|length|last_updated (community-host.md § B.3–B.4)
#   SHA-256 of the three compose files and of Caddyfile.ezkey-online on the VM
# The Flyway line is rank|version, for example 43|44.
```

Compare those hashes to the worktree at `$SHA`:

```bash
cd "$WT"
sha256sum experimental-hybrid/lightsail/docker-compose.yml \
  experimental-hybrid/lightsail/docker-compose.javamelody.yml \
  experimental-hybrid/lightsail/docker-compose.connector-smtp.yml \
  experimental-hybrid/lightsail/Caddyfile.ezkey-online
# scripts/db is not hashed by h0-state.sh — compare separately when grants change:
sha256sum scripts/db/apply-grants.sql scripts/db/verify-grants.sh
```

**Mounted Caddyfile pre-check (#1847 item 3):** also compare
`docker exec ezkey-exp-caddy sha256sum /etc/caddy/Caddyfile` to the worktree
`Caddyfile.ezkey-online`. Record both hashes and `same` / `drift`. Any drift goes into the
announced plan ([`community-host.md`](../community-host.md) § D.3) even when this window does
not change Caddy.

**`.env` key names only (never print values):** compare key names in the target
`experimental-hybrid/lightsail/.env.ezkey-online.example` with the live VM `.env`. Example
presence checks (counts only; do not `cat` or echo the line):

```bash
# On the VM, from <compose-dir> (via rh.sh / SSH Git Bash):
grep -c '^EZKEY_QR_AUTH_BASE_URL=' .env
# Expected for community: 1. Do not print the value.
```

`h0-state.sh` lists only a few key **names** today and does **not** include
`EZKEY_QR_AUTH_BASE_URL` — treat QR (and any new compose-injected keys) as a separate name-only
check. Optional script improvement: #1847 / open scripts follow-up.

**API Shield per API (#1847 item 4):** from the worktree at `$SHA`, no token and no Cloudflare
call. Each baseline is the SHA-256 of the package **last uploaded** for that API, read from
[`DEPLOYED.md`](DEPLOYED.md): walk back to the latest window that uploaded it (a window with no
upload keeps the earlier one).

```bash
cd "$WT"
./scripts/lightsail/window/s0-shield-check.sh --sha "$SHA" --prev "$PREV" \
  --auth-baseline <hex> --integration-baseline <hex>
```

| Verdict (one line per API) | Action in the announced plan |
|---|---|
| `CHANGED` | Upload that API's schema (§ 4.6) |
| `UNCHANGED` | No upload for that API (full 64-character match) |
| `PREFIX-MATCH` | Not proven: confirm the full SHA-256 (§ 4.6) before leaving that API out |
| `UNKNOWN` | Not proven: fix what the line says and rerun; never read it as unchanged |

Exit 0 means both APIs were packaged, not that nothing changed: read both lines.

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

The community instance is **built from the target SHA** on the operator machine and exported
with `export-backend-images-to-lightsail.sh`. Published GHCR evaluation images
(`ghcr.io/mgagp/ezkey-*:X.Y.Z`) are for adopters evaluating a release — see
[`EVALUATION_WITH_IMAGES.md`](../../EVALUATION_WITH_IMAGES.md) — not the community kept-DB
path.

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

### 4.3b Manual compose sync (when the announced plan lists a compose file)

Do this **before** `d3-deploy.sh`, only when the announced plan lists
`docker-compose.yml` (or another compose file) and under the window go
([`community-host.md`](../community-host.md) § C.4, D.3, E.3–E.4):

1. Copy the target file to the VM under a **candidate** name (never overwrite the live file
   first), for example `docker-compose.yml.candidate-<short>`.
2. On the VM: `diff -u docker-compose.yml docker-compose.yml.candidate-<short>`. The diff must
   match the announced plan. Any unexpected hunk **stops** the step and returns to Marc.
3. Backup: `cp -p docker-compose.yml docker-compose.yml.bak.pre-<short>-<TS>` (mode 600).
4. Replace the live file with the candidate content, then `$C config -q` from `<compose-dir>`.
5. Do **not** use blind `--sync-operator-files` (Forbidden, § 2).

### 4.3c Caddy-only change (separate go unless Marc's window go names it)

No automatic Caddy recreate in a typical API window. When the plan is Caddyfile-only (or a
Caddyfile drift must be closed under Marc's Caddy go):

1. Backup the live `Caddyfile.ezkey-online` on the VM (`cp -p`, timestamp suffix).
2. `diff` the candidate against the live file; unexpected hunks stop the step.
3. Validate with a **throwaway** container, for example
   `docker run --rm -v "$PWD/Caddyfile.ezkey-online.candidate:/etc/caddy/Caddyfile:ro" <caddy-image> caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile`
   (use the pinned community Caddy image digest from [`DEPLOYED.md`](DEPLOYED.md)).
4. Write **in place** so the bind-mount inode stays the same:
   `cat Caddyfile.ezkey-online.candidate > Caddyfile.ezkey-online` — never `mv` / `cp` over the
   live path as the primary apply.
5. Recreate **caddy alone**:
   `$C up -d --no-deps --no-build --force-recreate caddy`.
6. Verify: `docker exec ezkey-exp-caddy sha256sum /etc/caddy/Caddyfile` equals the target;
   Caddy logs clean; public smoke as needed.

Do **not** use `d3-deploy.sh --also-caddy` for a Caddy-only change: without an explicit
`--services` list it also recreates the three APIs (#1847 item 2). The three API proxies carry
`response_header_timeout 95s` (#784).

### 4.4 Deploy (host, one service at a time)

Announce the precise start time (functional outage) **before** running the deploy, read from the
clock (`date`), not estimated afterwards.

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

**`--stop-apis-first` / `demo-login` (#1847 item 1):** `d3-deploy.sh --stop-apis-first` still
stops `demo-login` together with the three APIs even when `demo-login` is not in `--services`,
and nothing restarts it. Until a separate **scripts** PR fixes `d3-deploy.sh`, when the plan
leaves `demo-login` on its previous image: after deploy run
`docker start ezkey-exp-demo-login` and check `https://demo-login.ezkey.online/healthz` = 200.
When `demo-login` **is** in `--services`, recreate covers it — still verify `/healthz` = 200.

After recreate, when the compose delta added env to a service, confirm the **container** sees
it (compose without `env_file` will not inject a `.env` key that the compose file never
references). Example for QR on integration-api:

```bash
docker exec ezkey-exp-integration-api printenv EZKEY_QR_AUTH_BASE_URL
# Expect the public Auth API base URL. Do not paste the value into chat/git.
# integration-api logs: no "QR sign-in payload not built" warning line.
```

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

Upload **only** the API that § 4.1 marked `CHANGED`.

**Confirming a `PREFIX-MATCH`** (the ledger often holds only 8 characters): in a second throwaway
worktree at the SHA of the window that uploaded that API, run its
`./scripts/package-<api>-api-cloudflare-schema.sh --community --output <temp-file>` and
`sha256sum <temp-file>`. The result must start with the ledger prefix; pass all 64 characters as
the baseline to § 4.1. If it does not, or stays unproven, treat that API as changed.

```bash
cd "$WT"
unset CLOUDFLARE_API_TOKEN CLOUDFLARE_ZONE_ID CLOUDFLARE_ACCOUNT_ID
export CLOUDFLARE_API_SHIELD_TOKEN=<shield-token> \
  CLOUDFLARE_ZONE_NAME=ezkey.online EZKEY_CLOUDFLARE_SKIP_ENV_FILE=1
./scripts/cloudflare/upload-auth-api-schema-community.sh --list
# Only if Auth is CHANGED:
./scripts/cloudflare/upload-auth-api-schema-community.sh --upload --package
# Only if Integration is CHANGED:
./scripts/cloudflare/upload-integration-api-schema-community.sh --upload --package
./scripts/cloudflare/upload-auth-api-schema-community.sh --list   # note new ids
# For each uploaded API, record the full hash in DEPLOYED.md (the next window's baseline):
sha256sum specs/<api>-api/deployments/community-cloudflare-openapi.json
```

The Shield token lives in the operator's gitignored `.env`: export only that key. In Git Bash,
`ln -s` **copies** the file by default; if a link is needed use `MSYS=winsymlinks:nativestrict`
and check with `ls -l`, otherwise delete the copy.

Upload **before** Guard 3 when clients already send the new shape. Mitigation stays **Block** —
do not change WAF mitigation silently. See the schema docs § *Replace a schema*.

**Do not delete old schemas yet.** Deletion is a **separate step** after Guards. Required
proof before `--delete <old-id>` (#1847 item 5): Marc confirms in the Deploy thread a
**successful Global Admin login** on the community instance (the validation evidence — not
only that schemas are listed/`enabled`). Then `--delete`, `--list`, and confirm each operation
appears **exactly once** under its hostname (dashboard operation list or API equivalent). See
[`auth-api-schema-validation.md`](../../cloudflare/auth-api-schema-validation.md) and
[`integration-api-schema-validation.md`](../../cloudflare/integration-api-schema-validation.md)
§ *Replace a schema*. Deletion is not automatic at window close. A confirmed login meets the
precondition; it is **not** the go to delete, which Marc gives explicitly.

To list operations per host: `GET /zones/<zone-id>/api_gateway/operations` on the Cloudflare API
with the Shield token. A positive check of the Integration schema needs an API key; a keyless
probe returns 403 and does not tell the schemas apart. Have the key ready, or record that the
check was not made.

### 4.7 Public smoke, Guard 2, Guard 3

Wait until **all** recreated APIs (and `demo-login` when in scope) are healthy, then:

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
**Name the app** used for Guard 3 in the announced plan (for example Pixel Debug build vs Play
update). Evidence helper (counts only): `g3-smoke-evidence.sh`.

**Mobile ordering:** publish or update the mobile apps only **after** the server window and any
required edge (API Shield) schema uploads. Store publishes are outside the Deploy window go and
need their own owner go — see
[`MOBILE_PLAY_PUBLISHING.md`](../../../ezkey_mobile/docs/MOBILE_PLAY_PUBLISHING.md) and
[`IOS_TESTFLIGHT.md`](../../../ezkey_mobile/docs/IOS_TESTFLIGHT.md).

**Audit chain after the outage:** expect `AUDIT_CHAIN_HEARTBEAT_STALE`, which resolves itself when
checkpoints advance ([`ALERTS.md`](../../ALERTS.md)). A Global Admin then declares the interruption
(cause `PLANNED_SYSTEM_UPGRADE`).

`g3-smoke-evidence.sh` takes the window start as a positional argument, not `--sha`.

Non-blocking log checks: `h3-logs.sh`, `h4-logs.sh` — expect 0
`Using generated security password` (#737).

### 4.8 Report and cleanup

- Update [`DEPLOYED.md`](DEPLOYED.md) in a window docs PR (Marc merges): full SHA, UTC time,
  Flyway before→after, measured outage, Pages and Shield ids, kid unchanged (yes/no), guards,
  which services moved and which stayed, compose sync if any.
- Cleanup: remote/local image tars, throwaway worktree, `/tmp` script artefacts.
- Do **not** delete the dump or the snapshot in the same window. After a successful window,
  **propose** older pre-intervention snapshots to Marc for deletion; delete only after his go.
- **Snapshot retention by lineage (#1847 item 6):** keep the latest pre-intervention snapshot
  of **each** lineage (OS `pre-al-*` and app `pre-<sha>-*`) **plus** the previous known-good
  app snapshot; list the kept set in [`DEPLOYED.md`](DEPLOYED.md). Same rule as
  [`host-os/README.md`](../../../product-docs/global/hygiene/host-os/README.md). Do not apply a
  single “keep only the newest snapshot” reading across lineages on the same day.

### Known gaps (2026-12-22 window)

- **Image-only window:** with no Flyway, compose or grants change, use `--apis-only` for the export and
  run `d3-deploy.sh` with `--services` alone, the service that carries the fix first. Each API was out
  for about 30 s and `demo-login` was not stopped.
- **Guard 3 evidence:** `g3-smoke-evidence.sh` counts events only. Check that the Demo Login attempt
  itself is `ACCEPTED` (or `login_approved` in the `demo-login` log): a first test was reported as
  passed while its only attempt had been cancelled.

### Known gaps (2026-12-21 window)

- **Worktree:** a path under `C:\Users\…` fails the mobile build's path-length preflight and can make
  `git worktree remove` fail with "Filename too long" (workaround: delete with a `\\?\` path). Use a
  short path that does **not** exist yet.
- **Wrong build:** `git worktree add` failed on an existing directory, unnoticed, and an APK was built
  from an old branch. Never filter its output, and check `git rev-parse HEAD` equals `$SHA` before
  **any** build.
- **Script noise (not fixed):** `h3-logs.sh` prints rate-limit configuration lines that bury the
  signal; `g2b-trusted-proxies.sh` emits `awk` escape warnings.
- **`.env` name comparison:** `CLOUDFLARE_*` keys of the example are operator-side and expected to be
  absent from the VM.
- **Timing:** `g1-snapshot.sh` polls about 3 minutes; the outage was about 2 min 30 s.

### Known gaps (2026-12-14 window)

- **§4.4 `--stop-apis-first` / `demo-login`:** the 2026-12-11 gap recurred on the `1fec3938` → `c2e509c7` window: `demo-login` was stopped even though it was not in `--services`, and nothing restarted it. Mitigated again with `docker start ezkey-exp-demo-login` (healthy 17:23:30Z). Tracked in **#1847 item 1** (script fix still open — keep the manual restart until a separate scripts PR lands).
- **Caddy-only recreate:** procedure promoted to § 4.3c. `d3-deploy.sh --also-caddy` without `--services` also recreates the three APIs — do not use it for Caddy-only work (#1847 item 2). Historical closeout: 2026-12-14 13:18 ET under Marc's Caddy go (`response_header_timeout` 95s, #784).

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
  8 Dec upload). Closed by #1847 item 4: it now packages fresh and compares with the uploaded
  hashes (§ 4.1).

---

## 5. Rollback (separate go unless Marc's window go already named it)

If a mobile app of a new protocol generation is already published, the target must speak every
generation still supported, and none withdrawn for security. Read
[*Rollback once N+1 is published*](../../MOBILE_PROTOCOL_TRANSITIONS.md#rollback-once-n1-is-published)
first.

Image retag alone is enough **only** when Flyway did not drop or reshape mapped columns **and**
did not add a new `CHECK` (or similar) on an existing column that older application code can
violate.

When migrations drop or reshape columns, **or** add a constraint that older images break (for
example V45 `chk_enrollment_device_key_with_algorithm`: old finalize/reset paths write the
device public key without the algorithm column): **dump restore** is required. An image-only
rollback onto the new schema is not valid. Post-dump writes are lost (no SLA).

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

---

## Appendix C — Window `c2e509c7` (V44) → `318504e1` / `v0.3.0` (V46)

**Executed 2026-12-21** ([ledger](DEPLOYED.md)); kept as a record.

Instance of this playbook for the community upgrade to **v0.3.0**. Reconfirm `$SHA` against
Marc's written go at launch. Owner decisions below were recorded in the Deploy thread on
**2026-12-21**; they frame the plan and do **not** replace a separate explicit go for the
docs PR merge or for the live window.

| Field | Value |
|-------|-------|
| Previous (ledger Current at authorship) | `c2e509c717071b6cb1c4e75429362cf76e8c2bbd` (Flyway V44) |
| Target | `318504e174f7712565e2ea305fa6372c64afd329` (tag `v0.3.0`, Flyway V46) |
| `origin/main` after the tag (at authorship) | `b76d0223` (#1945, `sites/ezkey-org/` only) — not the deploy target |
| demo-login | **Deploy** at target (QR sign-in / Demo Login path, #1892) |
| connector-smtp | **Stay** at `490181e1` |
| Compose | Sync `docker-compose.yml` only: adds `EZKEY_QR_AUTH_BASE_URL` (plus comment) to **integration-api**. Other compose files, Caddyfile, and `scripts/db` unchanged for this delta |
| Caddyfile | No change expected (`dc3d9866…` at `c2e509c7` and at `v0.3.0`); still run the mounted-hash pre-check (§ 4.1) |
| `.env` keys | `EZKEY_QR_AUTH_BASE_URL` already in `.env.ezkey-online.example` at `c2e509c7` (passed to admin-api and auth-api). 0.3.0 adds it to **integration-api** via compose — confirm name presence on the VM and **inside** the integration-api container after recreate |
| Admin UI Pages | **Required** — `npm ci` in `ezkey-admin-ui` before publish (§ Known gaps 2026-12-10) |
| API Shield Auth + Integration | **Both upload required** (artifacts Auth `052dbdb7…` → `c29dc1bc…`, Integration `a07fc2df…` → `24b08d58…`). Live schema ids at authorship: Auth `74f12587…`, Integration `56faa988…` — become the “old” ids after upload; note **new** ids from `--list`. Delete old only after Global Admin login confirmation |
| ezkey.org | **Outside this window** |
| Guard 3 (Pixel) | **Debug app 0.3.0** (Marc, 2026-12-21) |
| Snapshots | Keep the three current snapshots until an explicit rotation go (Marc, 2026-12-21) |
| GitHub Release `v0.3.0` | May still be a **draft**; deploy from the annotated tag is allowed when the go names `318504e1` / `v0.3.0` (Marc, 2026-12-21) |
| Rollback | Dump restore (V45 CHECK on existing enrollment columns; image-only rollback invalid) |

### Migrations

| Version | Effect |
|---------|--------|
| V45 | Adds `device_key_algorithm` on enrollment; CHECKs tie key ↔ algorithm; `SET LOCAL lock_timeout = '2s'` |
| V46 | QR sign-in selector / auto-accept columns on auth_attempt + integration; `SET LOCAL lock_timeout = '2s'` |

No columns dropped. `--stop-apis-first` remains justified (lock_timeout / writer posture).

### Owner decisions (Marc, Deploy thread, 2026-12-21)

1. Target = `318504e1` (commit of tag `v0.3.0`), not later `main` tip.
2. Leave `connector-smtp` at `490181e1`.
3. Open the runbook / #1847 docs PR **before** the live 0.3.0 window.
4. Deploy from tag `v0.3.0` is allowed while the GitHub release is still a draft.
5. Guard 3 uses the Pixel **Debug** 0.3.0 app.
6. Keep the three current snapshots until an explicit rotation go.

### Mandatory for this window

1. Guard 1 dump is the rollback path — non-optional (CHECK constraints, not only DROP COLUMN).
2. Manual compose sync (§ 4.3b) before `d3-deploy.sh` so integration-api receives
   `EZKEY_QR_AUTH_BASE_URL`.
3. `--stop-apis-first` + `--with-migration` + `--with-db-grants`.
4. Recreate: admin-api, auth-api, integration-api, **demo-login**. Leave connector-smtp,
   postgres, caddy, collector alone.
5. Post-recreate: integration-api `printenv EZKEY_QR_AUTH_BASE_URL`; no QR warning in logs;
   `demo-login` `/healthz` = 200.
6. Admin UI publish (`npm ci` first); Shield Auth + Integration **upload**; do **not** delete
   old schemas in the same automatic closeout.
7. Guard 3: Admin UI MFA + Demo Login with **Pixel Debug 0.3.0** (QR scan). Mobile store
   publish stays outside this window go (server + edge schemas first).
8. After Marc confirms successful Global Admin login: delete old Shield schemas; `--list`;
   each operation once under its hostname.

### Expected compose / artifact hashes (repo, for pre-check)

| File | At `c2e509c7` | At `v0.3.0` / `318504e1` |
|------|---------------|---------------------------|
| `docker-compose.yml` | `6a8d1c05…` | `46d93fc4…` (QR lines on integration-api) |
| `Caddyfile.ezkey-online` | `dc3d9866…` | `dc3d9866…` (unchanged) |
| Auth community OpenAPI artifact | `052dbdb7…` | `c29dc1bc…` |
| Integration community OpenAPI artifact | `a07fc2df…` | `24b08d58…` |

### Open for a separate scripts PR (#1847)

This docs PR does **not** change scripts. Still open:

- Item 1: fix `d3-deploy.sh` so `--stop-apis-first` does not leave `demo-login` stopped when
  it is not in `--services` (manual restart remains until then).
- Optional: `h0-state.sh` also hashes `scripts/db/*` and reports presence (name only) of
  `EZKEY_QR_AUTH_BASE_URL`.

— Deploy
