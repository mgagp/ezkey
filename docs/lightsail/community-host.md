# Community Lightsail host (ezkey.online) — create & bootstrap

Short runbook for creating a **NEW** Amazon Lightsail VM for the **ezkey.online** community-host evaluation path. This is the **canonical public alpha community host** (not a second lab alongside a retired stack). Former experimental lab hostnames were retired in 2026-10.

**Stack model:** same all-in-one Docker VM as today’s experimental hybrid (Postgres + APIs + Caddy on one Lightsail instance). App layer stays in [`experimental-hybrid/lightsail/`](../../experimental-hybrid/lightsail/) — do not fork Compose/Caddy for this v1.

**Automation style:** AWS CLI only (no Terraform, no CloudFormation), thin Bash under [`scripts/lightsail/`](../../scripts/lightsail/), Git Bash friendly, dry-run by default for create / delete / ports.

**SSH target (#812):** deploy/bootstrap scripts never silent-default to a bare Host alias. Pass `--target community` (→ `ezkey-online`) or set `LIGHTSAIL_SSH_HOST` explicitly; community `--sync-operator-files` installs `Caddyfile.ezkey-online` under that same remote basename (compose bind mount — #863).

**Demo Login users (#1430):** when Marc gives someone access to the demo, create that person's
enrollment in the demo tenant (Admin UI, User ID = username), then
`docker exec ezkey-exp-demo-login node server/cli.js user add <username> --name "<Name>"` on the VM.
The Demo Login API key lives in `.env` (`DEMO_LOGIN_INTEGRATION_KEY` / `DEMO_LOGIN_SECRET_KEY`); do
not put real secrets in this host doc. The Demo Login integration belongs to its own tenant.
Create it as that tenant's admin: a global admin's create lands in the system tenant
(§ *Window rules*). Deployed 2026-11-22; it replaces the Acme demo app
([`community/DEPLOYED.md`](community/DEPLOYED.md)).

**Public cutover context (do not invent product language):** publish repositioned **ezkey.org** first; then community host on **ezkey.online**.

---

## Ownership boundary (monorepo now, extractable later)

Starting these scripts in the **monorepo** is intentional and pragmatic (one clone, reuse the experimental-hybrid image-export path). Longer-term, the **Marc-operated canonical community host** (`ezkey.online`) may move its *operator* scripting into a separate **private** GitHub repo: that instance is owned/operated by Marc and is **not** the same story as the public OSS “how to stand up an experimental hybrid” path (which stays in [`experimental-hybrid/`](../../experimental-hybrid/)).

| Layer | Lives in | Owns |
|-------|----------|------|
| **VM lifecycle** | [`scripts/lightsail/`](../../scripts/lightsail/) (+ this runbook) | create / ports / bootstrap Docker / status / delete |
| **App stack (OSS)** | [`experimental-hybrid/lightsail/`](../../experimental-hybrid/lightsail/) + [`export-backend-images-to-lightsail.sh`](../../experimental-hybrid/scripts/export-backend-images-to-lightsail.sh) | Compose, Caddyfile, clean-start, image save/scp/load |

**Extraction note:** after e2e validation, `scripts/lightsail/` + this runbook may be copied into a private ops repo with minimal edits. Keep the tree **self-contained**. Do **not** scatter community-only secrets, ezkey.online-only DNS checklists, or laptop-specific absolute paths into the public product compose tree beyond the existing OSS pattern (env vars, SSH Host aliases, gitignored PEMs / `.env` on the operator machine).

This PR does **not** create that private repo.

---

## Defaults

| Setting | Default | Override |
|---------|---------|----------|
| AWS CLI profile | `ezkey-lightsail` | `AWS_PROFILE` |
| Region | `ca-central-1` | `LIGHTSAIL_REGION` / `AWS_REGION` |
| Instance name | **`ezkey-online`** | `--name` / `LIGHTSAIL_INSTANCE_NAME` (use **`community-ezkey`** if the preferred name is taken) |
| Blueprint | `amazon_linux_2023` | `--blueprint` |
| Bundle | `medium_3_0` | `--bundle` |
| AZ | `ca-central-1a` | `--az` |
| Key pair name | **`ezkey-online-kp`** | `--key-pair-name` / `LIGHTSAIL_KEY_PAIR_NAME` |
| SSH Host alias | **no silent default** — `--target community` → `ezkey-online` (#812) | `--target community` / `LIGHTSAIL_SSH_HOST` / `--host` |

**Lightsail name uniqueness:** resource names are unique **across types**. The key-pair name **must differ** from the instance name (e.g. instance `ezkey-online` + key pair `ezkey-online-kp`). Using the same string for both fails `CreateInstances` with `InvalidInputException` (“names are already in use”). `create-instance.sh` refuses that combination.

**Static IP (live community host):** Lightsail static IP **`ezkey-online-community`** → **`<static-ip ezkey-online-community>`**, attached to instance **`ezkey-online`**. Resolve the current IPv4 with:

```bash
aws lightsail get-static-ip \
  --static-ip-name ezkey-online-community \
  --profile ezkey-lightsail \
  --region ca-central-1
```

**Decision (2026-10-19):** Marc attached static IP `ezkey-online-community` (`<static-ip ezkey-online-community>`) to `ezkey-online`. Stop/start no longer changes the public IPv4. The address is free while it stays attached. Marc updated the four proxied Cloudflare **A** records (`admin-api`, `auth-api`, `integration-api`, `demo-login`) and SSH aliases `ezkey-online` / `ezkey-online-db` in the same cutover.

**Decision (2026-10-19, origin IP):** The origin IPv4 is **never versioned** in this public repository — use the `<static-ip ezkey-online-community>` marker and the `get-static-ip` command above. Direct origin access is already limited by the Lightsail firewall (HTTPS sources = Cloudflare IPv4 ranges only; see § Open ports). Keeping the address out of git is **defense in depth**, not the primary control.

`scripts/lightsail/` still do **not** allocate, attach, or release static IPs — attach/detach remains an operator/console action. After any attach or detach, update Cloudflare **A** records and SSH `HostName` values immediately (see **Deploy pitfalls**).

**IAM:** workstation profile `ezkey-lightsail` / policy **EzkeyLightsailOperator** (instance lifecycle + ports + key pairs; no static-IP API in that policy). **Decision (2026-10-19, #909):** Marc added `lightsail:CreateInstanceSnapshot`, `GetInstanceSnapshot` / `GetInstanceSnapshots`, and `DeleteInstanceSnapshot` (Resource `*`) for Host OS hygiene pre-intervention snapshots. Lightsail **automatic** snapshots are **not** enabled. `CreateInstanceSnapshot` has been exercised on H1 windows since 2026-11; scoping Resource to the instance ARN is a Christophe follow-up. Snapshot rotation: keep the latest pre-intervention snapshot, delete older ones only on Marc's go. Canon: [`product-docs/global/hygiene/host-os/README.md`](../../product-docs/global/hygiene/host-os/README.md).

---

## Scripts (`scripts/lightsail/`)

| Script | Role |
|--------|------|
| [`create-instance.sh`](../../scripts/lightsail/create-instance.sh) | `create-instances`; dry-run default; `--apply` to create; waits until `running`; refuses existing name |
| [`open-ports.sh`](../../scripts/lightsail/open-ports.sh) | SSH 22 + HTTPS 443 (`open-instance-public-ports` or `--mode put`); dry-run default |
| [`bootstrap-host.sh`](../../scripts/lightsail/bootstrap-host.sh) | SSH Phase 0b/0c: Docker + Compose v2 + `docker` group; installs `/etc/ssh/sshd_config.d/40-pq-kex.conf` (#1177); no clean-start / no image push |
| [`os-patch-check.sh`](../../scripts/lightsail/os-patch-check.sh) | Read-only Host OS signal over SSH (`--target community`); installed vs latest releasever, cumulative Critical/Important on the latest dated release, reboot hint, `docker ps` (#909) |
| [`delete-instance.sh`](../../scripts/lightsail/delete-instance.sh) | Delete by name; `--apply` requires explicit `--name`; community `ezkey-online` also needs `EZKEY_CONFIRM_DELETE=ezkey-online`; never releases static IPs |
| [`status.sh`](../../scripts/lightsail/status.sh) | `get-instance` / `--list` → `get-instances` |
| [`common.sh`](../../scripts/lightsail/common.sh) | Shared defaults and helpers (sourced; not run directly) |
| [`window/`](../../scripts/lightsail/window/) | Kept-DB upgrade window helpers (`--sha` / `--prev` / `--ts`); see [`window/README.md`](../../scripts/lightsail/window/README.md) and [`community/UPGRADE-PLAYBOOK.md`](community/UPGRADE-PLAYBOOK.md) |

These scripts **never** change production DNS or certificates. They **never** commit or print PEMs, Origin CA material, `.env` secrets, or AWS keys.

---

## Product hostnames (ezkey.online)

**Single source of truth** for public `*.ezkey.online` product hostnames (Marc / PR #609;
inventory 2026-10-19). Use the community Caddyfile overlay; do not invent alternate public
hostnames in generic defaults. Other docs should **link here** instead of duplicating this table.

| Host | Role | Served by | DNS | Expected on `/` |
|------|------|-----------|-----|-----------------|
| `admin-ui.ezkey.online` | Admin UI | Cloudflare Pages (custom domain) | Pages | 200 |
| `admin-api.ezkey.online` | Admin API | Caddy on Lightsail | A proxied → `<static-ip ezkey-online-community>` | 401 |
| `auth-api.ezkey.online` | Auth API (QR URL) | Caddy on Lightsail | A proxied → `<static-ip ezkey-online-community>` | 403 (no `/` route) |
| `integration-api.ezkey.online` | Integration API | Caddy on Lightsail | A proxied → `<static-ip ezkey-online-community>` | 401 |
| `demo-login.ezkey.online` | Demo Login (#1430) | Caddy on Lightsail | A proxied → `<static-ip ezkey-online-community>` (created 2026-11-22, manual Cloudflare DNS) | 200 |

Community Caddy site blocks (four hosts only): [`experimental-hybrid/lightsail/Caddyfile.ezkey-online`](../../experimental-hybrid/lightsail/Caddyfile.ezkey-online) (TLS 1.3 Origin CA paths, docs block, reverse_proxy targets). Admin UI is Pages, not Caddy.

### Not served

These names are **not** product endpoints. Do not publish them in defaults, QR URLs, Bruno
environments, or client configs:

| Name | Notes |
|------|--------|
| `ezkey.online` (apex) | No A/CNAME; not an API or UI origin |
| `n.ezkey.online` | No DNS; does not exist |
| `auth.ezkey.online` | No DNS; does not exist (use `auth-api.ezkey.online`) |
| `admin.ezkey.online` | No DNS; does not exist (use `admin-api` / `admin-ui`) |
| `acme.ezkey.online` | No DNS; does not exist (use `demo-login.ezkey.online`) |
| `demo-acme.ezkey.online` | Retired 2026-11-22 with the Demo App Acme (#1430); DNS record removed in that window |
| `api.ezkey.online` | No DNS; does not exist |
| `www.ezkey.online` | CNAME proxied; Cloudflare Single Redirect **301** → `https://ezkey.org/` (not a product origin) |

**Any other `*.ezkey.online` name does not exist** and must not be introduced without updating
this section and the CI allowlist in [`scripts/ops/check-ezkey-online-hosts.sh`](../../scripts/ops/check-ezkey-online-hosts.sh).

**Decision (2026-10-19):** hostname canon and “not served” inventory locked from Edgar’s
read-only probe + live Caddyfile.

**Decision (2026-10-19, www → ezkey.org):** Marc decided that `www.ezkey.online` and
`www.ezkey.org` each return **301** to `https://ezkey.org/` via a Cloudflare Single Redirect
(one `http_request_dynamic_redirect` ruleset per zone, one rule each). Apex `ezkey.online`
remains unchanged (still not served). Applied by Edgar at 16:19 Eastern; verified with
`curl -sI`. Resolves the #894 follow-up “www.ezkey.online DNS — delete orphan A or redirect”
(resolved by redirect; DNS is now CNAME proxied, not an orphan A). Do not record ruleset IDs
or origin IPs in git.

**CI guard:** [`scripts/ops/check-ezkey-online-hosts.sh`](../../scripts/ops/check-ezkey-online-hosts.sh)
(lightsail job in CI) rejects new `*.ezkey.online` labels outside the allowlist above; see
[`scripts/README.md`](../../scripts/README.md) § *Ops — ezkey.online hostname allowlist*.

---

## Ordered path to a working community host

Do these **after** VM create → ports → Docker bootstrap (below). No secrets in git; Origin CA / DNS / Pages stay human OK.

1. **Hostnames** — use the table above (Caddy + DNS + Origin CA SANs must match).
2. **Community Caddyfile on the VM** — Compose bind-mounts `./Caddyfile.ezkey-online`. With `--target community`, [`export-backend-images-to-lightsail.sh`](../../experimental-hybrid/scripts/export-backend-images-to-lightsail.sh) `--sync-operator-files` installs that file under the **same remote basename** as the compose bind (not a renamed remote `Caddyfile` — #812 / #863). Because the file is bind-mounted, plain `docker compose up -d` does **not** recreate caddy — use `--sync-operator-files --remote-up` (bind-mount preflight + sha256 verify + `force-recreate caddy`) or recreate caddy manually after a sync-only pass:
   ```bash
   ./experimental-hybrid/scripts/export-backend-images-to-lightsail.sh \
     --target community --sync-operator-files --remote-up
   # or sync-only, then:
   # ssh ezkey-online 'cd ~/ezkey/experimental-hybrid/lightsail && docker compose -f docker-compose.yml -f docker-compose.javamelody.yml -f docker-compose.connector-smtp.yml up -d --no-deps --no-build --force-recreate caddy'
   ```
3. **Origin CA** — Cloudflare Origin Server cert covering all API + demo hostnames above; place `origin.pem` / `origin-key.pem` in `~/ezkey/experimental-hybrid/lightsail/caddy-certs/` on the VM (`chmod 700` dir, `chmod 600` key). Never commit.
4. **DNS** — manual in the Cloudflare dashboard. The operator token does not edit DNS, and `scripts/lightsail/` never change DNS. **A** records (orange / proxied) for those API/demo names → **`<static-ip ezkey-online-community>`** (resolve via `get-static-ip` above, or `./scripts/lightsail/status.sh`). Admin UI name points at Pages, not the Lightsail IP. Record shapes stay in the hostname table above and in [`docs/cloudflare/admin-ui-pages.md`](../cloudflare/admin-ui-pages.md) § *Custom domain DNS*.
5. **`.env`** — on the VM: copy [`.env.example`](../../experimental-hybrid/lightsail/.env.example) → `.env`, then overlay community URLs/CORS from [`.env.ezkey-online.example`](../../experimental-hybrid/lightsail/.env.ezkey-online.example). **Mode B (Pages cookie)** requires all of:
   - `EZKEY_ADMIN_CORS_ALLOWED_ORIGINS=https://admin-ui.ezkey.online` (Admin UI origin only; marketing origins and `EZKEY_EVALUATOR_*` left with signup, #1368)
   - `EZKEY_ADMIN_CORS_ALLOW_CREDENTIALS=true`
   - `EZKEY_ADMIN_AUTH_BROWSER_SESSION_COOKIE_ENABLED=true`
   - UI build: `VITE_ADMIN_AUTH_USE_HTTP_ONLY_SESSION_COOKIE=true`  
   Recreate Admin API after changing these. Do not leave credentials/cookie flags at `false` for the community cookie path.

   **Operator laptop copy:** the community-host operator environment lives in [`experimental-hybrid/lightsail/.local/`](../../experimental-hybrid/lightsail/) (gitignored, operator-only, never committed). Example: `env.ezkey-online` is the local file to `scp` onto the VM as `.env`. If the local copy may be older than the live VM file, treat the **live `.env` on the VM as source of truth** — compare variable **names** only; never print or log values.
6. **Images** — export with optional demo:
   ```bash
   ./experimental-hybrid/scripts/export-backend-images-to-lightsail.sh --target community --include-demo-login
   ```
7. **Remote clean-start** — **first commissioning only** (destructive: `docker compose down -v` wipes Postgres). Not for upgrades. Requires `EZKEY_CONFIRM_WIPE=ezkey-online`:
   ```bash
   EZKEY_CONFIRM_WIPE=ezkey-online \
     ./experimental-hybrid/scripts/export-backend-images-to-lightsail.sh \
     --target community --include-demo-login --clean-start
   ```
   Or run `./clean-start.sh` on the VM from `~/ezkey/experimental-hybrid/lightsail/` after files are in place (see playbook). For **kept** community DB upgrades, follow **[Non-destructive upgrade (checklist)](#non-destructive-upgrade-checklist)** — do **not** treat `full-exp-environment-upgrade.sh … rolling` / blind `--sync-operator-files --remote-up` as the community default (see that section’s script gap).
8. **Pages Admin UI** — separate Cloudflare Pages project (or branch) for `admin-ui.ezkey.online` with `VITE_API_BASE_URL=https://admin-api.ezkey.online` and Mode B UI flag above. Not automated by `scripts/lightsail/`. Pages tokens come from `~/.config/ezkey/cloudflare-pages.env` (see [`docs/cloudflare/README.md`](../cloudflare/README.md)). Do not source the Rootbeer repo-root `.env` for this build: its `VITE_API_BASE_URL` targets the retired exp1 surface. Set `EZKEY_SKIP_DOTENV=1` and export `VITE_API_BASE_URL=https://admin-api.ezkey.online` plus `CLOUDFLARE_PAGES_PROJECT=admin-ui-ezkey-online`. When the window changes the API and the Admin UI, publish the Admin UI as soon as the API is healthy, before user tests (§ *Window rules*). `dist/_headers` (CSP and the other security headers) is generated by the Vite build from `VITE_API_BASE_URL`: `connect-src` allows exactly that origin, and `npm run build:cloudflare` fails when the variable is empty or not HTTPS ([#1586](https://github.com/mgagp/ezkey/pull/1586) F4; plugin `ezkey-admin-ui/vite/pages-headers.ts`). There is no hand-edited `_headers` file.
9. **API Shield schemas** — community Auth and Integration uploads must target the **ezkey.online** zone. Set `CLOUDFLARE_ZONE_NAME=ezkey.online`. If the repo-root `.env` holds `CLOUDFLARE_ZONE_ID` for the **ezkey.org** zone, unset `CLOUDFLARE_ZONE_ID` before `./scripts/cloudflare/upload-auth-api-schema.sh` or `upload-integration-api-schema.sh` (a zone id overrides the name). Those scripts refuse a resolved zone whose name is not `ezkey.online`. Runbooks: [`docs/cloudflare/auth-api-schema-validation.md`](../cloudflare/auth-api-schema-validation.md), [`docs/cloudflare/integration-api-schema-validation.md`](../cloudflare/integration-api-schema-validation.md).

---

## Mode B (Admin UI cookie) — do not regress

Community Pages Admin UI uses **Mode B** (`credentials: 'include'` + HttpOnly session cookie on the API host). Bootstrap examples must keep:

```bash
EZKEY_ADMIN_CORS_ALLOW_CREDENTIALS=true
EZKEY_ADMIN_AUTH_BROWSER_SESSION_COOKIE_ENABLED=true
EZKEY_ADMIN_CORS_ALLOWED_ORIGINS=https://admin-ui.ezkey.online
```

The allowlist is the Admin UI origin only. Marketing origins and `EZKEY_EVALUATOR_*` left with
anonymous signup (#1368), removed on the VM 2026-11-22. Do not put them back.

Canon: [`docs/cloudflare/admin-ui-pages.md`](../cloudflare/admin-ui-pages.md), [`docs/admin-ui-security.md`](../admin-ui-security.md). Base [`.env.example`](../../experimental-hybrid/lightsail/.env.example) may still show `false` for lab Bearer mode; community overlay is [`.env.ezkey-online.example`](../../experimental-hybrid/lightsail/.env.ezkey-online.example).



## Admin API CORS (do not regress)

The browser caller of Admin API on this host is the Pages Admin UI. Anonymous evaluator signup
was retired (#1368). On the VM since 2026-11-22 the allowlist is the Admin UI origin only, and
the legacy `EZKEY_EVALUATOR_*` keys are absent. Do not restore `https://ezkey.org`,
`https://www.ezkey.org`, or those keys.

```bash
EZKEY_ADMIN_CORS_ALLOWED_ORIGINS=https://admin-ui.ezkey.online
```

Mode B cookie flags stay `true` (section above). After a change, recreate **admin-api** only,
with the three live compose files and without `--remove-orphans`:

```bash
ssh ezkey-online 'cd ~/ezkey/experimental-hybrid/lightsail && docker compose -f docker-compose.yml -f docker-compose.javamelody.yml -f docker-compose.connector-smtp.yml up -d --no-deps --no-build --force-recreate admin-api'
```

Canon overlay: [`.env.ezkey-online.example`](../../experimental-hybrid/lightsail/.env.ezkey-online.example). Ledger: [`community/DEPLOYED.md`](community/DEPLOYED.md).

## Granting access (email request)

Since anonymous signup was retired (#1365, #1369), an email is the only way onto this instance.
ezkey.org (`community-instance.html`) describes the reply (an identifier and a one-time
activation code) but does not guarantee one.

1. A request reaches `info@ezkey.org`. Decide; no reply is owed.
2. As Global Admin in the Admin UI (MFA): create a tenant for the requester, then its Tenant
   Admin, and copy its activation code (a Global Admin can reissue one while the admin is
   pending, `docs/LIFECYCLE_GOVERNANCE.md`).
3. Reply from the mailbox with the Admin UI address, the identifier and the activation code.
   The SES connector is in sandbox (§ *Email delivery connector*), so do not rely on it for an
   unverified address.
4. The requester activates in the Admin UI and enrolls a phone (Ezkey app or Demo Device).

To withdraw access, deactivate the tenant with a reason (audited). Never delete it and never
edit rows by SQL (#1369 decision, 2026-11-18).

---

## Admin login rate limit (Cancel + retry)

**Symptom (2026-10-14):** passwordless login → Cancel on device / Admin UI → immediate retry → HTTP 429 on `admin-api.ezkey.online` (#831). **Cause:** login and `passwordless-wait` shared a 5/min IP bucket. **Fix:** separate wait bucket (keyed `ip+authAttemptId` + per-IP + wait backstop; login cache isolated), login 15/min greedy refill, waiter-secret `passwordless-cancel`, mobile leave-as-deny. Redeploy admin-api (+ Admin UI / mobile when those clients are updated).

**Caddy admin-api access log (#833 C1):** site-level `log` with `format filter` (delete all request/response headers; strip query keys `token` / `proof` / `challenge` / `waiterSecret` / `code`) plus `log_skip` for paths outside `/api/v1/admin/auth/*`. Do **not** write `log @matcher` — Caddy treats that token as a logger name and logs every route. Container stdout is still under Compose `x-logging` (`max-size: 20m`, `max-file: 3`) — see § Docker `json-file` log rotation below. Runtime proof: `scripts/prove-caddy-admin-auth-log.sh` (derives the HTTP proof site from the real Caddyfile log block).

**Access log scope and RCAs (#832, Marc 2026-11-25):** the proxy access log stays limited to admin auth (`/api/v1/admin/auth/*`, the #833 C1 block above). An RCA on that path relies on it; any other path still has no proxy access log, so say so in the RCA. Wider logging and the rest of #832 phase 2 (HSTS, timeouts, health checks, Authenticated Origin Pulls, metrics) wait for a decision with Cloudflare. HSTS and Authenticated Origin Pulls are now tracked in [`edge-posture.md`](../cloudflare/edge-posture.md) (zone owns HSTS; AOP is lot C).

**Guard 2 (trusted proxies):** compare only admin-api events — the Caddy `client_ip` set for `/api/v1/admin/auth/*` against the audit IP set for `ADMIN_API` — because Caddy logs only those routes (`log_skip` on every other path; auth-api, integration-api and demo-login have no access log). Exclude `INTEGRATION_API` `AUTH_ATTEMPT_CREATED` rows from an internal creator (expected private/Docker IP). Generate the two client IPs with **two Admin UI browser logins**, each from a **different egress network**. Auth-api / mobile traffic is informational only and does not satisfy the guard. Script: [`scripts/lightsail/window/g2b-trusted-proxies.sh`](../../scripts/lightsail/window/g2b-trusted-proxies.sh). Full window procedure: [`community/UPGRADE-PLAYBOOK.md`](community/UPGRADE-PLAYBOOK.md).

**API response headers (2026-11-26, #1553):** each API site's `header` block uses `defer`, so Caddy replaces the copies Spring Security already sends instead of adding a second `X-Frame-Options`. Caddy's own error responses (502/504) carry none of these headers, with or without `defer` (checked with the pinned image). Header ownership per hostname: [`edge-posture.md`](../cloudflare/edge-posture.md).

**Caddy image and CI (#832):** the caddy service is pinned by `tag@sha256` to the image the host runs (version and digest recorded in [`DEPLOYED.md`](community/DEPLOYED.md) § Transport TLS); Dependabot proposes digest bumps. CI job `lightsail` runs [`check-caddyfiles.sh`](../../scripts/ops/check-caddyfiles.sh) (`caddy fmt` + `caddy validate`, throwaway certs) on every repo Caddyfile with that exact image. Merging a digest bump changes the host on the next compose sync (`--sync-operator-files`, rolling upgrade): treat it as a Caddy upgrade, with the operator's go, then rerun `tls-pq-probe.sh` and update `DEPLOYED.md`.

---

## Operator sequence (Git Bash on Windows) — VM lifecycle

**Git Bash pitfalls (every window, not only VM create):**

- Set `MSYS_NO_PATHCONV=1` **only** for `docker exec` (or similar) commands that carry a Unix
  `/path`. Leaving it on globally breaks unrelated path handling.
- Quote short flags that a CRLF-corrupted `sed` or script could truncate — classic miss:
  `uname '-r'` and `needs-restarting '-r'`. A bare `uname -` after a bad edit is a silent wrong
  command. Prefer `bash -n` on window scripts and `cat -A` when hunting `\r`.
- Prefer Bash scripts from this repo; do not invent PowerShell wrappers for Lightsail windows.

### 1. Create the VM (dry-run first)

```bash
export AWS_PROFILE=ezkey-lightsail

./scripts/lightsail/create-instance.sh --target community
# Prefer import of an existing workstation public key:
./scripts/lightsail/create-instance.sh --target community \
  --import-public-key ~/.ssh/id_ed25519.pub \
  --key-pair-name ezkey-online-kp \
  --apply
```

If `ezkey-online` already exists as an instance: `--name community-ezkey` (and use a distinct key-pair name such as `community-ezkey-kp`; align SSH Host).

### 2. Open ports

```bash
# Dry-run first: SSH from your IP, HTTPS from the Cloudflare IPv4 ranges only
CF_V4="$(curl -fsS https://www.cloudflare.com/ips-v4 | paste -sd, -)"
./scripts/lightsail/open-ports.sh --ssh-cidr 203.0.113.10/32 --https-cidr "${CF_V4}"
# Then the same command with --apply
./scripts/lightsail/open-ports.sh --apply --ssh-cidr 203.0.113.10/32 --https-cidr "${CF_V4}"
```

`open-ports.sh` requires both `--ssh-cidr` and `--https-cidr` (comma-separated lists), validates
each entry as an IPv4 or IPv6 CIDR, and refuses `0.0.0.0/0` and `::/0` under `--apply`
([#1586](https://github.com/mgagp/ezkey/pull/1586) F5). The default `--mode open` only adds rules.

**443 posture (since 2026-09-23):** HTTPS is restricted to the **15 Cloudflare IPv4 ranges** published at [ips-v4](https://www.cloudflare.com/ips-v4). There is no IPv6 Lightsail firewall rule. Confirm with `aws lightsail get-instance-port-states` before a community upgrade go/no-go. **On `ezkey-online`, run `open-ports.sh` only to restore that posture, and never with `--mode put`:** it replaces ALL rules, including the Lightsail Connect aliases (browser SSH), and the script prints that warning. Read the current port states first and pass the full Cloudflare list.

### 3. SSH Host aliases

Add community aliases in `~/.ssh/config` (same key / IP as create-or-status). Prefer **`Host ezkey-online`**
(not a bare `ezkey` alias). `ezkey-online-db` already exists on some workstations (e.g. Rootbeer);
document it here so every operator laptop matches. `ezkey-online-metrics` is the **planned**
JavaMelody collector tunnel (#846); it is not yet configured on Rootbeer.

```sshconfig
Host ezkey-online
  HostName <static-ip ezkey-online-community>
  User ec2-user
  IdentityFile ~/.ssh/<your-private-key>
  IdentitiesOnly yes

# Postgres on the VM listens on 127.0.0.1:5432 only (compose bind). Match Rootbeer's real alias.
Host ezkey-online-db
  HostName <static-ip ezkey-online-community>
  User ec2-user
  IdentityFile ~/.ssh/<your-private-key>
  IdentitiesOnly yes
  LocalForward 127.0.0.1:6432 127.0.0.1:5432
  ExitOnForwardFailure yes

# JavaMelody collector (compose publishes 127.0.0.1:8088:8080 only — never 0.0.0.0).
# Planned alias — not yet on Rootbeer.
Host ezkey-online-metrics
  HostName <static-ip ezkey-online-community>
  User ec2-user
  IdentityFile ~/.ssh/<your-private-key>
  IdentitiesOnly yes
  LocalForward 127.0.0.1:8088 127.0.0.1:8088
  ExitOnForwardFailure yes
```

Replace `HostName` with the IPv4 from `aws lightsail get-static-ip --static-ip-name ezkey-online-community --profile ezkey-lightsail --region ca-central-1` (never commit the literal address).

Open tunnels: `ssh ezkey-online-db` / `ssh ezkey-online-metrics` (leave the session open). Collector UI
after metrics tunnel: http://127.0.0.1:8088 — see **Observability (JavaMelody)** below.

Scripts accept `LIGHTSAIL_SSH_HOST` when the Host alias differs from the `--target community` default.

### 4. Bootstrap Docker

```bash
./scripts/lightsail/bootstrap-host.sh --target community
# optional: ./scripts/lightsail/bootstrap-host.sh --target community --print-next-steps
```

Then open a **new** SSH session so the `docker` group applies.

The same run installs the operator SSH drop-in (#1177). See **Operator SSH channel**.
On a host that already has Docker it does not `dnf update`, and it does reload `sshd`
after the order guard. Keep a control session open.

### 5. Image export path

App compose stays under `experimental-hybrid/lightsail/`. Push images with the **existing** export script and a **declared** target (`--target community` → Host `ezkey-online`; no silent default — #812), then follow **Ordered path** steps 2–8 (Origin CA, DNS, `.env`, optional `--include-demo-login`, clean-start, Pages).

```bash
./experimental-hybrid/scripts/export-backend-images-to-lightsail.sh --target community --dry-run
# then real run; optional --include-demo-login / --sync-operator-files / --clean-start
# --sync-operator-files with --target community installs Caddyfile.ezkey-online
# under that same remote basename (compose bind mount)
```

Full Phase 0–3 detail: [`experimental-hybrid/DEPLOYMENT_PLAYBOOK.md`](../../experimental-hybrid/DEPLOYMENT_PLAYBOOK.md).

### 6. Origin CA / DNS / Pages (human OK)

Covered in **Ordered path** steps 3–4 and 8. Do not automate production DNS or cert changes in `scripts/lightsail/`.

---

## Operator SSH channel (#1177)

Hybrid PQ key exchange on the operator SSH channel; authentication still classical.
Host and user keys stay on the algorithms already configured. The change is one drop-in.
It does not require PQ: the classical `KexAlgorithms` list stays, in the same order, after
the two hybrid names.

Operators use Git Bash OpenSSH.

Applied on ezkey.online on 2026-11-15. [`bootstrap-host.sh`](../../scripts/lightsail/bootstrap-host.sh)
installs the same file on a new or rebuilt host so the channel does not regress.
Re-running it is idempotent: the two hybrid names are prepended only when `sshd -T` does
not already list them.

`sshd` keeps the first `KexAlgorithms` value it reads. `sshd_config` includes
`/etc/ssh/sshd_config.d/*.conf`, and `50-redhat.conf` pulls the crypto policy (`DEFAULT`).
The file is named `40-pq-kex.conf` so it sorts first. The list is explicit (no `^`).

### Prerequisites

- A fresh Lightsail snapshot of the instance.
- A validated recovery path: the Lightsail browser SSH console. Open it and confirm a
  shell before changing `sshd`.
- An open control SSH session. Leave it open until a new session is verified. The change
  reloads `sshd` and never restarts it. Existing sessions survive a reload.

### Sequence

`./scripts/lightsail/bootstrap-host.sh --target community` does this after the Docker steps.
What it runs on the host:

1. Read `CUR` from `sshd -T` (`kexalgorithms`).
2. Prepend `mlkem768x25519-sha256` and `sntrup761x25519-sha512@openssh.com` only if `CUR`
   does not already contain them. Keep every classical name, in order.
3. Write `/etc/ssh/sshd_config.d/40-pq-kex.conf` as `root:root` mode `0600`. On AL2023,
   `restorecon` runs when that binary is present so the label matches the directory.
4. `sshd -t`. If that fails, the script removes the drop-in, runs `sshd -t` again, and
   stops. It does not reload.
5. Order guard: `sshd -T` `kexalgorithms` must start with `mlkem` (the effective list must
   start with `mlkem768x25519-sha256,sntrup761x25519-sha512@openssh.com` and still include
   `curve25519-sha256`). Otherwise the script removes the drop-in, runs `sshd -t` again,
   and stops. It does not reload.
6. `systemctl reload sshd`. Never `restart`.

### Client verification

From a **new** session, with the control session still open. Operators use Git Bash OpenSSH.

- Git Bash OpenSSH >= 10 negotiates `mlkem768x25519-sha256` (`ssh -v`; look for
  `kex: algorithm:`).
- Older clients, such as Windows OpenSSH 9.5, fall back to `curve25519-sha256`.

### Rollback

On the host, as root:

```bash
rm -f /etc/ssh/sshd_config.d/40-pq-kex.conf && sshd -t && systemctl reload sshd
```

`ec2-user` prefixes each command with `sudo`. From the control session and from a new
session, `sshd -T` should show the classical list again.

---

## Key pairs

| Approach | When |
|----------|------|
| **Import** (preferred) | `--import-public-key ~/.ssh/….pub` on `create-instance.sh` — reuses workstation keys; no private key leaves the box |
| **Create** | `--create-key-pair` — writes private key **only** to `~/.ssh/lightsail-<name>.pem` (chmod 600); **never** printed; **never** committed |

Default Lightsail key-pair name is **`ezkey-online-kp`** (not `ezkey-online`). Instance name and key-pair name must always differ.

Do not commit private keys, PEMs, Origin CA files, or `.env`.

---

## Destroy / recreate tests

```bash
./scripts/lightsail/delete-instance.sh --name ezkey-online
EZKEY_CONFIRM_DELETE=ezkey-online \
  ./scripts/lightsail/delete-instance.sh --name ezkey-online --apply --i-mean-it
```

`--apply` requires an explicit `--name` (no silent default). `EZKEY_CONFIRM_DELETE=ezkey-online` is required when the normalized instance name is `ezkey-online` (trim + case-insensitive) **or** when static IP `ezkey-online-community` is attached to the target (read via `get-static-ip` before delete). The script prints a static-IP billing warning on dry-run and apply; it never calls `release-static-ip`.

After delete, static IP `ezkey-online-community` detaches and stays allocated (~USD 3.60/month while unattached). **Re-attach it immediately after recreate** (keeps **`<static-ip ezkey-online-community>`**); **never release `ezkey-online-community`**. Then re-run `open-ports.sh` with the Cloudflare 443 posture (see § Open ports — do not reopen 443 to `0.0.0.0/0`).

---

## Out of scope (this automation)

- Creating the AWS instance from CI / cloud agents without credentials
- Cloudflare DNS, Origin CA issuance, Pages project creation
- Terraform / CloudFormation / ECR
- ezkey-pam / host sshd MFA (the #1177 drop-in is key exchange only; authentication stays classical)

---

## Host OS hygiene (#909)

Community host OS patching and AL2023 minor/major moves are a separate hygiene lane (not
app deploy / not [`community/UPGRADE-PLAYBOOK.md`](community/UPGRADE-PLAYBOOK.md)). Canon and
**H1 cold-start checklist** (copy-paste commands, STOP conditions, post-reboot wait before
`sm-public.sh`, go semantics, ledger sync):
[`product-docs/global/hygiene/host-os/README.md`](../../product-docs/global/hygiene/host-os/README.md).
Read-only signal: `./scripts/lightsail/os-patch-check.sh --target community` (rootbeer-local
only — cloud agents have no SSH route). Public smoke after the wait gate:
[`scripts/lightsail/window/sm-public.sh`](../../scripts/lightsail/window/sm-public.sh). Live
Host OS fields: [`community/DEPLOYED.md`](community/DEPLOYED.md).

## Related

- [`experimental-hybrid/DEPLOYMENT_PLAYBOOK.md`](../../experimental-hybrid/DEPLOYMENT_PLAYBOOK.md) -- Phase 0 fresh AL2023; community section cross-link
- [`experimental-hybrid/lightsail/Caddyfile.ezkey-online`](../../experimental-hybrid/lightsail/Caddyfile.ezkey-online) -- community hostnames
- [`experimental-hybrid/lightsail/.env.ezkey-online.example`](../../experimental-hybrid/lightsail/.env.ezkey-online.example) -- community URL/CORS overlay (no secrets)
- [`experimental-hybrid/scripts/export-backend-images-to-lightsail.sh`](../../experimental-hybrid/scripts/export-backend-images-to-lightsail.sh)
- [`docs/cloudflare/README.md`](../cloudflare/README.md) -- Cloudflare script style sibling
- [`docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md`](../VERSIONING_AND_DEPLOY_TRACEABILITY.md) -- Public alpha claim + git-SHA identity
- [`community/DEPLOYED.md`](community/DEPLOYED.md) -- live state ledger for ezkey.online (update after successful publish)
- [`product-docs/global/hygiene/host-os/README.md`](../../product-docs/global/hygiene/host-os/README.md) -- Host OS hygiene lane H1/H2/H3 (#909)
- [ADR-0016](../../product-docs/global/architecture-decisions.md#adr-0016-keyset-blob-single-source-of-truth) + [`community-upgrade-impact.md`](../../product-docs/global/decisions/2026-10-21-keyset-storage-strategy/community-upgrade-impact.md) -- blob-only keyset authority; community in-place upgrade impact (#961)
- **[Non-destructive upgrade (checklist)](#non-destructive-upgrade-checklist)** -- kept-DB community upgrade runbook (#1020)
- **[Terminal sessions (tmux)](#terminal-sessions-tmux)** -- detachable shell for long or non-idempotent steps on the community VM (tmux 3.6a, installed 2026-11-22)

## Observability (JavaMelody) — #846 / memory bounds #749

Lab posture only: SSH tunnel to the collector, no public Cloudflare route. Auth for the collector
is the SSH tunnel alone (do **not** put `authorized-users` / passwords in `-D` flags — they appear
in the JVM report). Decision line also lives in
[`docs/SECURITY_POSTURE.md`](../SECURITY_POSTURE.md) § Observability.

### Host memory and swap (do not auto-create)

Edgar’s read-only inventory (2026-10-16): ~3839 MB RAM, ~1498 MB free, **no swap**, unbounded JVM
heaps (~960 MiB ergonomic ceiling each). Compose now sets cgroup + `MaxRAMPercentage` limits
(#749) in [`docker-compose.yml`](../../experimental-hybrid/lightsail/docker-compose.yml).

**`memswap_limit` = `mem_limit`:** containers cannot grow into host swap beyond the cgroup. A host
swapfile still helps the OS / non-cgroup pressure, but it does **not** raise a container’s effective
memory ceiling.

| Service | mem_limit (= memswap_limit) | MaxRAMPercentage |
|---------|------------------------------|------------------|
| admin-api | 1152m | 65% |
| auth-api | 768m | 60% |
| integration-api | 576m | 60% |
| demo-login | 128m | n/a (Node) |
| postgres | 384m | n/a |
| caddy | 128m | n/a |
| migration | 512m | 60% |
| javamelody-collector (overlay) | 256m | `-Xmx160m` |

Sum with collector ≈ **3648m / 3839m** — tight. **Prefer a 1 GiB swapfile** on the VM with
`vm.swappiness=10` before enabling the collector. **Do not** create swap from this repo’s deploy
scripts; Marc / Edgar apply it once on the host if approved, for example:

```bash
# On the VM — operator-approved host change only (not run by agents / export scripts)
sudo fallocate -l 1G /swapfile   # or: sudo dd if=/dev/zero of=/swapfile bs=1M count=1024
sudo chmod 600 /swapfile
sudo mkswap /swapfile
sudo swapon /swapfile
echo '/swapfile swap swap defaults 0 0' | sudo tee -a /etc/fstab
echo 'vm.swappiness=10' | sudo tee /etc/sysctl.d/99-ezkey-swappiness.conf
sudo sysctl -p /etc/sysctl.d/99-ezkey-swappiness.conf
```

APIs use `restart: unless-stopped` (not `on-failure:3`) so a single crash does not leave a service
permanently down after three failures. Combined with `-XX:+ExitOnOutOfMemoryError`, a repeated OOM
can restart-loop until the pressure is relieved (Patrick note) — watch `RestartCount` / `docker stats`
after go-live.

### Deploy JavaMelody (Edgar — after Marc go)

Prerequisites: memory limits from `docker-compose.yml` already rolling; preferred swap in place;
operator files synced (includes `docker-compose.javamelody.yml` + `docker/javamelody/` bind context).

**Collector image is never built on the VM.** The Lightsail overlay is **image-only**
(`ezkey-javamelody-collector:2.9.0`, `pull_policy: never`, no `build:`). Remote Docker Compose
often ships buildx **0.12.x**, which is below the **0.17** Compose requirement — a remote
`build` fails. With `EZKEY_ENABLE_JAVA_MELODY=true`, export builds the collector locally from
`docker/javamelody`, includes it in save/scp/`docker load`, then runs remote
`docker compose … up -d --no-build`.

```bash
# Dry-run first — confirm collector appears in the image list and remote up uses --no-build
EZKEY_ENABLE_JAVA_MELODY=true \
  ./experimental-hybrid/scripts/export-backend-images-to-lightsail.sh \
    --target community --dry-run --sync-operator-files --remote-up

# From workstation — build+ship collector, sync compose/Caddy/ops, remote up WITH overlay
EZKEY_ENABLE_JAVA_MELODY=true \
  ./experimental-hybrid/scripts/export-backend-images-to-lightsail.sh \
    --target community --sync-operator-files --remote-up

# Or on the VM after the image is already loaded (non-destructive recreate):
cd ~/ezkey/experimental-hybrid/lightsail
docker compose -f docker-compose.yml -f docker-compose.javamelody.yml up -d --no-build
# (recreates APIs with JAVAMELODY_* and starts the collector; short per-service cutover)
# If the image is missing, compose fails fast (pull_policy: never) — re-run export with JM enabled.
```

**Keep JM on later rolling upgrades:** always pass `EZKEY_ENABLE_JAVA_MELODY=true` on export
`--remote-up` (re-ships the collector image and applies the overlay). A rolling up **without**
that flag refuses if the collector container is present (APIs would otherwise lose `JAVAMELODY_*`
while the collector stays). Intentional teardown: `EZKEY_DISABLE_JAVA_MELODY=true … --remote-up`.

**`--remove-orphans` is not passed by default** on export `--remote-up` (intentional — Edgar).
Only the `EZKEY_DISABLE_JAVA_MELODY=true` path adds `--remove-orphans` so the collector is
removed as an orphan. A plain `docker compose -f docker-compose.yml up -d` (no flag) leaves
orphan containers running; use the disable env (or the rollback command below) when you mean
to drop the collector. Export remote-up always passes **`--no-build`** so the VM never compiles
images.

Collector image/version is aligned with the API starter (**2.9.0**, WAR sha256 pinned in
`docker/javamelody/Dockerfile`). Christophe locks baked into the overlay / entrypoint:

- Collector bind: `127.0.0.1:8088:8080` only
- Management ports: base compose binds `MANAGEMENT_SERVER_ADDRESS=127.0.0.1` (healthchecks use
  `127.0.0.1`, not `localhost`). The JM overlay **must** set `MANAGEMENT_SERVER_ADDRESS=0.0.0.0`
  or the collector stays empty — export/`verify-javamelody-non-exposure.sh --check-jm-overlay-bind`
  fail closed if the overlay omits that reopen.
- Monitoring reports on management ports (`9081` / `8085` / `7081`). Caddy denies `/monitoring`
  and `/actuator` (and nested / case / `//` / `;` variants) on all public API and Demo Login
  hostnames — defense in depth; do not remove the deny when ports move. Demo Login is Node (no
  Actuator, no JavaMelody); its health route is `/healthz` and unknown paths answer 404.
- Caddy does not depend on Demo Login: a demo outage or a bad demo image never blocks the public
  APIs (the former Acme `depends_on: service_healthy` did, #886).
- Business-port `/actuator/health` must be native **404**; `/monitoring` must stay non-exposed:
  only **401**, **403**, or **404** without a JavaMelody body count as OK (do not harmonize).
  **HTTP 200** or any response whose body looks like JavaMelody is an exposure failure. Any other
  code (`000`, 3xx, 5xx, 204, …) is **probe inconclusive** and fails
  (`verify-javamelody-non-exposure.sh --business-ports`).
- Init parameters are injected via `SPRING_APPLICATION_JSON` with hyphenated JavaMelody Parameter
  codes (`system-actions-enabled`, `http-transform-pattern`, …). Plain
  `JAVAMELODY_INIT_PARAMETERS_SYSTEM_ACTIONS_ENABLED` env vars bind underscore map keys that
  JavaMelody silently ignores — do not use that form. **Warning:** the overlay sets
  `SPRING_APPLICATION_JSON` on each API and **replaces** any value defined elsewhere (Compose
  env merge is last-wins for that key) — do not also set it in the base compose or host `.env`.
  Shared lock keys live in `docker/javamelody/init-parameters.base.json`;
  `./scripts/ops/check-javamelody-spring-json.sh` fails if the nine embedded copies diverge.
- `system-actions-enabled=false`, `csrf-protection-enabled=true`, `update-check-disabled=true`
- `log=false`; `http-transform-pattern=[0-9a-fA-F]{8}-[0-9a-fA-F-]{27}|\d+`; SQL stays as prepared
  `?` (no bind values in reports)
- No secrets in `-D` / `JAVA_TOOL_OPTIONS` (heap and flags only)
- RRD retention: `obsolete-graphs-days=30` and `obsolete-stats-days=30` on named volume
  `javamelody-data`

### Verify by tunnel + non-exposure

```bash
# Tunnel
ssh ezkey-online-metrics
# Browser / curl on the laptop:
curl -sS -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8088/
# Expect 200 (collector UI). Management reports are Docker-internal only.

# Public non-exposure (expect 404 everywhere) — from laptop after deploy:
./scripts/ops/verify-javamelody-non-exposure.sh \
  --base-url https://admin-api.ezkey.online \
  --base-url https://auth-api.ezkey.online \
  --base-url https://integration-api.ezkey.online

# On the VM: confirm management/collector ports are loopback-only (IPv4 + IPv6 [::])
./scripts/ops/verify-javamelody-non-exposure.sh --check-ss

# Business-port /monitoring (C2) — replayable script probes *through* the caddy
# container (official image has ash/curl, not bash; --via-caddy uses docker exec):
./scripts/ops/verify-javamelody-non-exposure.sh --business-ports --via-caddy ezkey-exp-caddy
# Authenticated refusal (Christophe) — secrets via 0600 files (never on argv/`ps`):
umask 077
printf '%s' "$TOKEN" > /tmp/jm-bearer
printf 'EZKEY_ADMIN_SESSION=%s' "$TOKEN" > /tmp/jm-cookie
chmod 0600 /tmp/jm-bearer /tmp/jm-cookie
./scripts/ops/verify-javamelody-non-exposure.sh --business-ports \
  --via-caddy ezkey-exp-caddy --auth-probe \
  --auth-bearer-file /tmp/jm-bearer \
  --auth-cookie-file /tmp/jm-cookie
shred -u /tmp/jm-bearer /tmp/jm-cookie 2>/dev/null || rm -f /tmp/jm-bearer /tmp/jm-cookie

# Runtime proof that init-parameters applied (fail-closed — Patrick craft).
# Local DEV: http://127.0.0.1:9081/actuator/monitoring
# Community: docker exec ezkey-exp-admin-api wget -q -O - http://127.0.0.1:9081/actuator/monitoring
set -e
curl -fsS 'http://127.0.0.1:9081/actuator/monitoring' -o /tmp/jm.html
grep -q 'parameter defined: system-actions-enabled=false' /tmp/jm.html
grep -q 'parameter defined: csrf-protection-enabled=true' /tmp/jm.html
grep -q 'parameter defined: http-transform-pattern=' /tmp/jm.html
! grep -qE 'action=gc|action=heap_dump' /tmp/jm.html
echo 'OK: init-parameters applied (system-actions off, CSRF on, transform set; no GC/heap links)'
# Cheap HTTP-tab capture (normalized ids use $): generate a UUID path, then:
#   curl -fsS 'http://127.0.0.1:9081/actuator/monitoring' | grep -oE '/api/[^ <\"]+' | sort -u
# Expect segments like /api/v$/…/$ rather than raw UUIDs / numeric ids when traffic exists.
```

Local regex / Caddyfile parse + smoke + **per-site import** check (no live host):
`./scripts/ops/validate-caddy-observability-regexp.sh`. Format and validate only (also in CI): `./scripts/ops/check-caddyfiles.sh`.

JSON lock divergence check (nine embedded `SPRING_APPLICATION_JSON` copies vs base):
`./scripts/ops/check-javamelody-spring-json.sh`

### Rollback (one command)

Drops the JavaMelody overlay (APIs lose `JAVAMELODY_*`, collector removed as an orphan). **#749
memory limits in the base `docker-compose.yml` stay** — this is not a memory rollback.

```bash
cd ~/ezkey/experimental-hybrid/lightsail
docker compose -f docker-compose.yml up -d --no-build --remove-orphans
# Optional — wipe collector history (Marc go):
# docker volume rm ezkey-experimental-lightsail_javamelody-data
```

Or via export (explicit): `EZKEY_DISABLE_JAVA_MELODY=true … --remote-up`.

Re-verify public non-exposure with `verify-javamelody-non-exposure.sh`. To **keep** JM after a later
rolling upgrade, pass `EZKEY_ENABLE_JAVA_MELODY=true` again — leaving it unset while the collector
exists is refused by the export guard.

---

## Email delivery connector (Amazon SES) — #1206 step 7

**Community host (ezkey.online):** enabled 2026-11-15 ~19:15 ET. On that VM every compose command
uses `docker-compose.yml` + `docker-compose.javamelody.yml` + `docker-compose.connector-smtp.yml`.
Ledger: [`community/DEPLOYED.md`](community/DEPLOYED.md) § Email delivery.

Optional. Without it the instance stays on **integrated delivery** (the QR on screen), which is
complete on its own ([ADR-0018](../../product-docs/global/architecture-decisions.md#adr-0018--connector-spi-for-external-services)).
With it, a Tenant Admin can send an enrollment QR to the person's `contactEmail`. Decisions and the
trial record: [`TB-2026-11-06`](../../product-docs/global/backlog/TB-2026-11-06-connector-delivery-contract-v0.md)
§ *What step 7 added*. Configuration notes for adopters: [#1246](https://github.com/mgagp/ezkey/issues/1246).

| Piece | Value |
|---|---|
| Provider | Amazon SES, region `ca-central-1`, **sandbox** (verified recipients only; 200 per 24 h; 1 per second) |
| SMTP endpoint | `email-smtp.ca-central-1.amazonaws.com:587`, STARTTLS |
| Sender | `no-reply@mail.ezkey.org`, display name `Ezkey Community` (one sender per connector) |
| Caps | 50 per UTC day for the instance (Admin API), 50 in the connector as a second stop; tenant cap unchanged (50) |
| Files on the VM | `docker-compose.connector-smtp.yml` (synced), `connector-smtp.env` (secrets, mode 600, never synced), `EZKEY_CONNECTOR_DELIVERY_TOKEN` in `.env` |
| Memory | 256m ceiling (~111 MiB measured idle). With #749 limits and JavaMelody the ceilings reach ~3904m |

### Sending domain (done 2026-11-12, recorded for a rebuild)

1. SES identity `mail.ezkey.org` with Easy DKIM, RSA 2048. Status `SUCCESS`.
2. Cloudflare DNS for `ezkey.org`: three CNAMEs, **DNS only** (grey cloud — a proxied CNAME breaks DKIM):

   ```text
   7flexrmpbzcifadujxiwo54c3qv6aw6y._domainkey.mail  →  7flexrmpbzcifadujxiwo54c3qv6aw6y.dkim.amazonses.com
   z3c7zlsiogskbk653rca6k5kobp2rph7._domainkey.mail  →  z3c7zlsiogskbk653rca6k5kobp2rph7.dkim.amazonses.com
   oghw3uxl3bpadux4l2ehdumx54ojsclk._domainkey.mail  →  oghw3uxl3bpadux4l2ehdumx54ojsclk.dkim.amazonses.com
   ```

3. DMARC: none for the subdomain. It inherits `p=reject` from `ezkey.org` (no `sp=`), and passes through DKIM alignment.
   MAIL FROM stays the SES default (`amazonses.com`), so SPF passes but does not align; that is expected.
4. Nothing else in DNS for `mail.ezkey.org`: no MX, no SPF record. `security@ezkey.org` (Cloudflare Email Routing) is untouched.
5. Workstation profile `ezkey-ses-admin` (inline policy `EzkeySesIdentityAdmin`): manages identities only and cannot send.

### SMTP credentials (IAM)

1. SES console, region **Canada (Central)** → **SMTP settings** → block **IAM SMTP credentials** → create.
   Do **not** use the *Mail Manager SMTP* block (Ingress endpoint, Secret or Password): it bills processing
   and is not needed. The SMTP password is derived per region; a password from another region fails.
2. IAM user `ezkey-community-smtp`. Replace the console's `AmazonSesSendingAccess` with the inline policy
   `EzkeySesSmtpSendOnly`:

   ```json
   {
     "Version": "2012-10-17",
     "Statement": [{
       "Sid": "SendOnlyAsEzkeyCommunity",
       "Effect": "Allow",
       "Action": "ses:SendRawEmail",
       "Resource": "arn:aws:ses:ca-central-1:*:identity/*",
       "Condition": { "StringEquals": { "ses:FromAddress": "no-reply@mail.ezkey.org" } }
     }]
   }
   ```

   The sender condition is the lock: a leaked password cannot send as any other identity of the
   account. `identity/*` stays because, in the sandbox, SES also checks the verified recipient identity.
3. Keep the CSV in the password manager only. **Rotation is manual:** create a second credential,
   swap `connector-smtp.env`, recreate the connector, then delete the old access key.

Proven locally on 2026-11-12 (stack from `main`, connector pointed at SES): `200 accepted`, Gmail inbox,
DKIM `PASS` (`mail.ezkey.org`), DMARC `PASS`.

### Enable on the VM (part of an announced upgrade; human go)

1. **Token** (once): add to `.env` a random value of at least 32 characters, generated on the VM without
   echoing it, for example `printf 'EZKEY_CONNECTOR_DELIVERY_TOKEN=%s\n' "$(openssl rand -hex 32)" >> .env`.
   The same value reaches admin-api and the connector through the overlay.
2. **Secrets:** `cp connector-smtp.env.example connector-smtp.env && chmod 600 connector-smtp.env`,
   then fill the two lines from the CSV with an editor on the VM. Never merge them into `.env`:
   admin-api loads every key of `.env`.
3. **Image:** ship with the export script (never build on the VM):

   ```bash
   EZKEY_ENABLE_JAVA_MELODY=true EZKEY_ENABLE_CONNECTOR_SMTP=true \
     ./experimental-hybrid/scripts/export-backend-images-to-lightsail.sh --target community --apis-only --dry-run
   ```

   Without `--remote-up` it only loads the image. On `--remote-up` it first checks on the VM that
   `connector-smtp.env` exists with mode 600 and both keys, and that the token is set (counts only).
   A running connector without `EZKEY_ENABLE_CONNECTOR_SMTP` or `EZKEY_DISABLE_CONNECTOR_SMTP` stops the
   rolling up, like the JavaMelody guard.
4. **Manual path** (checklist below): add the overlay to `$C`, then `$C config -q`,
   `$C up -d --no-build connector-smtp`, wait for healthy, then recreate admin-api alone.

### Verify

1. `$C ps connector-smtp`: healthy, no published port (`docker port ezkey-exp-connector-smtp` prints nothing).
2. `docker stats --no-stream` and `free -m`: memory headroom on the host after the connector starts.
3. As a Tenant Admin: the enrollment screen offers *Send by email*;
   send to a **verified** recipient; expect `accepted` and the email in the inbox.
4. `docker logs ezkey-exp-connector-smtp`: one `Delivery <id>: accepted` line, no address, no secret.
5. SES console → Account dashboard: the send counter moved.

### Rollback

Connector only, data untouched. On the live VM: recreate admin-api with only `docker-compose.yml`
and `docker-compose.javamelody.yml`, then remove the connector container. The same outcome is
`$C` without the connector overlay, plus `--remove-orphans`, or `EZKEY_DISABLE_CONNECTOR_SMTP=true`
with the export script. Admin API goes back to integrated delivery (capability `available: false`).
Revoke the IAM access key if the credential may have leaked.

### Leaving the sandbox (not now)

Needs an AWS production-access request with a use case and bounce/complaint handling. Revisit the caps
against the new quota at that time. Until then, every recipient must be a verified SES identity.

---

## Terminal sessions (tmux)

**tmux** is a terminal multiplexer. A session keeps running on the community VM
after the SSH connection drops (laptop sleep, network blip, closed window).
Reconnect, then reattach: the same terminal is still there, scrollback included.

**Why on this host.** Long or supervised production steps must survive an SSH
drop: DB role password rotation, Flyway migrations, and compose recreates.
tmux **3.6a** was installed with `dnf` on **2026-11-22**. It is the reference
tool for that work on the community VM.

**When.** Any multi-minute or non-idempotent step on the VM. Name the session
after the work, never after a secret.

```bash
tmux new -s <name>
```

| Action | Keys or command |
|--------|-----------------|
| Detach; the session keeps running | `Ctrl-b` then `d` |
| List sessions | `tmux ls` |
| Reattach | `tmux attach -t <name>` |
| Scrollback (`q` leaves copy mode) | `Ctrl-b` then `[` |
| End the session | `tmux kill-session -t <name>` |

**Logging.** For a transcript, run `script <logfile>` inside the session (`exit`
stops it), or `tmux pipe-pane -o 'cat >> <logfile>'` (the same command again
stops the capture). Mode **600** on the file. Delete it after the report is
written. Never log secret values (role passwords, `.env` contents, key
material).

**Alternatives.** `screen` also keeps a session across an SSH drop. `nohup` and
`systemd-run` detach one command without a reattachable terminal or scrollback.
tmux is the reference: one command set, a live view after reconnect, and
scrollback for the supervised steps above.

Docs: [tmux wiki](https://github.com/tmux/tmux/wiki) and
[Getting Started](https://github.com/tmux/tmux/wiki/Getting-Started).
On the VM, `man 1 tmux` is the command reference for the installed 3.6a
([published manual](https://man.openbsd.org/tmux)).

---

## Non-destructive upgrade (checklist)

Controlled in-place upgrade for the **already commissioned** community instance (images and scripts change; the data volume does not). Derived from the 2026-10-25 cutover to `92717a40` ([#961](https://github.com/mgagp/ezkey/issues/961), [ADR-0016](../../product-docs/global/architecture-decisions.md#adr-0016-keyset-blob-single-source-of-truth)). Design companion: [`community-upgrade-impact.md`](../../product-docs/global/decisions/2026-10-21-keyset-storage-strategy/community-upgrade-impact.md).

Supervised steps in this checklist (role password rotation, Flyway migrations, compose recreates) run in a [tmux](#terminal-sessions-tmux) session.

**Placeholders only in this section** — do not paste origin IPs, public hostnames, absolute VM paths, secret values, or `.env` contents into tickets, chat, or git. Use markers such as `<ssh-host>`, `<compose-dir>`, `<admin-api-public-base>`, `<encryption-secrets-volume>`, `<postgres-container>`.

**Compose on the live VM:** JavaMelody and the SMTP connector are both enabled (connector since
2026-11-15 ~19:15 ET; [`community/DEPLOYED.md`](community/DEPLOYED.md) § Email delivery). From
`<compose-dir>`, every compose command uses all three files:

```bash
C="docker compose -f docker-compose.yml -f docker-compose.javamelody.yml -f docker-compose.connector-smtp.yml"
```

Use `$C` for F, H, and any recreate (including the separate postgres window). Omitting
`docker-compose.javamelody.yml` drops `JAVAMELODY_*` on recreate. Omitting
`docker-compose.connector-smtp.yml` makes a recreated admin-api silently lose email delivery.
Email rollback: recreate admin-api with only the first two files, then remove the connector
container ([§ Email delivery connector](#email-delivery-connector-amazon-ses--1206-step-7) Rollback).

### Hardening items to carry into the next upgrade (#1586)

Check each item before the go/no-go; record the result in the window note, never a value.

- [ ] **Rate-limit guard:** `.env` sets `EZKEY_RUNTIME_REQUIRE_RATE_LIMITS=true` (compose default
      `true`). List rate-limit key **names** only, never values:
      `grep -oE '^[A-Z0-9_]*RATE_?LIMIT[A-Z0-9_]*' <compose-dir>/.env`. A key that disables a
      throttle makes the matching API refuse to start; remove it rather than turning the guard off.
- [ ] **Caddy capabilities:** the synced `docker-compose.yml` keeps `cap_drop: ALL` with
      `cap_add: NET_BIND_SERVICE, DAC_READ_SEARCH` for Caddy, so it can read the operator-owned
      `./caddy-certs` (700/600). After the recreate, `docker logs ezkey-exp-caddy` shows no
      `permission denied` and the four product hosts answer. The SMTP connector and JavaMelody
      overlays now carry `cap_drop: ALL` and `no-new-privileges` too.
- [ ] **Single Caddy recreate:** the Caddy recreate also ships the Caddyfile with `defer` (#1554)
      and the pinned image digest (#1546), in one recreate.
- [ ] **Admin UI `_headers`:** build with `VITE_API_BASE_URL=https://admin-api.ezkey.online`
      (`npm run build:cloudflare` fails without it) and check `dist/_headers` before publishing.
- [ ] **Campaign 08 handoffs:** H1 (OS patch), H2 (Caddy sync), H3 (Pages `_headers`) and H4 (base
      images) in
      [`campaign-08`](../../product-docs/global/hygiene/security-pentest/campaign-08/2026-11-29-campaign-08-infrastructure-assessment.md)
      run in this window or are explicitly deferred.

### Window model (one go, three guards)

Executable step-by-step for a cold collaborator agent:
[`community/UPGRADE-PLAYBOOK.md`](community/UPGRADE-PLAYBOOK.md). Reusable scripts:
[`scripts/lightsail/window/`](../../scripts/lightsail/window/).

- **One go:** Marc writes one go in the **Deploy** thread for the announced window (target SHA
  named). The exact scope is whatever that written go names. Another bot's relayed go does
  **not** count. Rollback, dump or snapshot restore, snapshot deletion, and ezkey.org publish
  stay outside the single go unless Marc's go names them. After a successful window, propose
  older snapshots to Marc; delete them only on his go. **Old API Shield schema deletion** is a
  separate step after the new schemas are uploaded and the new format is deployed, and only
  after Marc confirms a successful **Global Admin** access to the community instance — not
  automatic at window close.
- **Three guards only** (no extra gates): (1) fresh DB backup before any change (`pg_dump -Fc`
  verified, off-VM copy + SHA-256, separate key archive, Lightsail snapshot `available`,
  `:rollback-pre-<short>` tags); (2) trusted proxies once after deploy — **two Admin UI
  browser logins** from two egress networks so two distinct client IPs appear on
  **admin-api** (see G; auth-api / mobile dual-network traffic does not count); (3) final
  smoke — Admin UI `admin.community` + MFA by a human, plus the Demo Login / app path in
  the plan.
- Stop only when a guard fails or a hard check fails (migration non-zero, new keyset, API never
  healthy). Do not invent step-by-step approval gates on a no-SLA community instance.

### Window rules

These hold on every kept-DB window on this VM. The 2026-11-22 cutover is what made them
explicit. Ledger: [`community/DEPLOYED.md`](community/DEPLOYED.md).

1. **One service, three files.** Recreate with `$C up -d --no-deps --no-build <service>`
   (add `--force-recreate` when the container must be replaced). Leave `--remove-orphans` off
   during a window. admin-api and postgres definitions drift across compose files;
   `--remove-orphans` can remove a container the current invocation does not list.
   `--remove-orphans` stays on the intentional JavaMelody or connector **disable** paths only,
   and those paths are outside the window.
2. **`verify-grants.sh` reads stdin and needs the container name.** `docker exec -i` inside the
   script consumes stdin. Over SSH, or when the call sits in a pipe, run
   `EZKEY_POSTGRES_CONTAINER=ezkey-exp-postgres ./scripts/db/verify-grants.sh --docker </dev/null`.
   Without that variable the script targets the lab container name and reports false grant
   failures (G.1).
3. **`--apis-only` (A1) skips the migration image.** `export-backend-images-to-lightsail.sh` and
   `full-exp-environment-upgrade.sh --apis-only` do not ship `ezkey-migration`. When the release
   has a Flyway change, run the migration step (F.2) explicitly before the APIs. `--apis-only`
   fits a window whose schema did not change.
4. **Pages credentials and Rootbeer `.env`.** Prefer `~/.config/ezkey/cloudflare-pages.env`
   for `CLOUDFLARE_API_TOKEN` / `CLOUDFLARE_ACCOUNT_ID` (see [`docs/cloudflare/README.md`](../cloudflare/README.md)).
   Do not source the Rootbeer repo-root `.env` wholesale for community work: its
   `VITE_API_BASE_URL` targets the retired exp1 surface. Admin UI deploy scripts load Pages
   tokens via `load-pages-env.sh` and skip the deprecated repo-root `.env` when
   `EZKEY_SKIP_DOTENV=1`. Set `EZKEY_SKIP_DOTENV=1` and export the community values for that
   command (`VITE_API_BASE_URL=https://admin-api.ezkey.online`,
   `CLOUDFLARE_PAGES_PROJECT=admin-ui-ezkey-online`). Schema upload does not read
   `EZKEY_SKIP_DOTENV`; it skips its env file only with `EZKEY_CLOUDFLARE_SKIP_ENV_FILE=1`, and
   ordered path step 9 still applies (`CLOUDFLARE_ZONE_NAME=ezkey.online`, unset
   `CLOUDFLARE_ZONE_ID` when the file holds the ezkey.org zone). `deploy-ezkey-org-production.sh`
   also uses the Pages env loader; confirm `CLOUDFLARE_PAGES_PROJECT` (default `ezkey-org`)
   before a community site publish. The VM `.env` is also not sourced (D.4).
5. **Tenant integration, tenant admin.** An integration created by a global admin lands in the
   system tenant. Create a tenant's integration while logged in as that tenant's admin. Demo
   Login is this case: its integration is in the demo tenant.
6. **Admin UI right after the API.** When the window changes both, publish the Admin UI (and
   ezkey.org when that tree changed) as soon as the API is healthy, before user tests.
7. **Revoke in the Admin UI.** Key revocation and integration retirement go through the Admin
   UI with MFA so the audit log records them. Never update or delete those rows in SQL. Put
   that click on the window plan; a human completes MFA. The 2026-11-22 Acme retirement used
   this path.
8. **DNS is manual.** The operator Cloudflare token does not edit DNS. Change records in the
   Cloudflare dashboard, using the hostname table and
   [`docs/cloudflare/admin-ui-pages.md`](../cloudflare/admin-ui-pages.md) § *Custom domain DNS*
   as the steps (proxied **A** for API and demo names → `<static-ip ezkey-online-community>`;
   Admin UI is a Pages custom domain). `scripts/lightsail/` never change DNS. The 2026-11-22
   window created the `demo-login` record and removed `demo-acme` this way.

### Principle

- Change **images** and **operator scripts**; never wipe the data volume.
- **Forbidden:** `docker compose down -v`, Lightsail `clean-start.sh` / export `--clean-start`, deleting named volumes, replacing the live Caddyfile or `.env` without an operator `diff` and explicit human go.
- **Human go gate:** one **explicit human go**, written by Marc in the **Deploy** thread, on the **announced full plan** covers the API window (A–G as announced, plus whatever that go names). Beyond that plan, require a **distinct go per item** (postgres recreation, `audit-hmac.key` chmod, any rollback, dump/snapshot restore, snapshot deletion, ezkey.org publish), which **may be given in a single message as long as each item is named**. Another bot’s go (including a relayed “Marc said go”) does **not** count. A human performs the final Admin UI login and MFA on their own device. If the executor cannot warn the human in real time, announce a **precise start time** before beginning. See § *Window model (one go, three guards)*.
- Success is declared by the **report (I)** after checks (G), not by a second “go to declare success.”
- After a successful upgrade, update [`community/DEPLOYED.md`](community/DEPLOYED.md).

### When the rolling-update script is inappropriate

`./experimental-hybrid/scripts/full-exp-environment-upgrade.sh … rolling` (and export `--sync-operator-files --remote-up`) can **overwrite** the live **Caddyfile** from the repo and, if misused, **`.env`** / operator files **without** a mandatory operator `diff`. **Observed on another environment** (`--sync-operator-files` overwrote the Caddyfile); **to be confirmed for the community instance**. Inappropriate when the community host must keep curated live config (the path used for #961). Use **this checklist** instead.

A **follow-up issue (to be created)** should track a non-destructive script mode: mandatory pre-check and backups (B, C), refuse to replace `.env` or Caddyfile without a `diff`, one API at a time with wait-for-healthy, and a keyset log check with automatic stop. Confirm against the script’s current code before implementing that mode.

**Postgres container recreate is out of band:** leaving `postgres` on the prior container configuration (as for #961) avoids a database outage during the API window. Recreating `postgres` with the new compose config is a **separate deliberate window** (database outage ⇒ all APIs) — **explicit human go**, backups (C) redone before, checks (G) after. Do **not** fold it into the API window. There is **no technical reason** to group an `audit-hmac.key` mode fix with that postgres window (separate go either way).

**Postgres recreate (when deliberate):** announce the **precise outage time** before starting.

> **Same major only.** The steps below recreate `postgres` on its existing data volume. That is safe only when the compose image tag and the data volume are on the **same** PostgreSQL major. A different major refuses to start (`database files are incompatible with server`) and every API goes down. A major change is never a recreate: see [§ PostgreSQL major upgrades](#postgresql-major-upgrades-1421). **Never** run `down -v` to "fix" a refused start: that wipes the database and the encryption-secrets volume.

1. Backups first (C): `pg_dump -Fc` verified with `pg_restore --list`.
2. `$C up -d --no-deps --no-build --force-recreate postgres` — data volume kept. Measured ~**6–9 s** for the recreate itself; APIs usually reconnect on their own. Restart one API alone if it does not become healthy. Leave `--remove-orphans` off (Window rules).
3. A probe that only hits `/` does **not** prove absence of errors on database-reading requests — finish with **human Admin UI login + MFA**.
4. Checks **G** afterwards, including **verify-grants** with the environment variables described in G.1.

### PostgreSQL major upgrades (#1421)

**Target posture.** The repository's Lightsail compose pins `postgres:19-alpine` for both
`postgres` and `db-grants` and keeps the named data volume `postgres-data`. On the community
host, the stock three-file `$C` is the normal path (in place since the 2026-11-24 volume name
alignment), and a same-major `postgres` recreate on that volume (steps above) is the documented
path. The repository does not carry a permanent
override, an `external: true` volume, or a major-suffixed volume name. Decision: Marc, 2026-11-24,
[#1421](https://github.com/mgagp/ezkey/issues/1421): no migration-specific override survives the
upgrade. Reason: a fresh install from main and a regular upgrade then use the same compose files
as the live host, with no migration-specific step.

**History (2026-11-24).** The ezkey.online database moved from PostgreSQL 18 to 19 in a
supervised window (#1421 lot 2, after #1474): dump/restore onto a new volume declared by a
temporary host-only override, because Docker cannot rename a volume. The same day, a separate
volume name alignment window (10:23:48–10:25:42 America/Toronto, **1 min 54 s**) copied the
PostgreSQL 19 data back into the stock `postgres-data` volume and removed the override. The host
now runs main's stock three-file `$C` with `postgres:19-alpine` on `postgres-data`. A first
alignment attempt at 10:19 was rolled back (1 min 53 s) on a false `verify-grants.sh` failure:
the script defaulted to the lab container name (see G.1). The pre-alignment backup volumes, the
previous compose file backup, and the pre-alignment snapshot are kept until a separate cleanup
go. Ledger: [`community/DEPLOYED.md`](community/DEPLOYED.md).

**Next major (for example 19 → 20).** Reuse the 2026-11-24 window shape, adapted to the three
compose files:

1. Dedicated issue and announced window; explicit human go; Lightsail snapshot **first**.
2. `pg_dump -Fc` of `ezkey_db` and `pg_dumpall --globals-only`, taken with the **new** major's
   client (for example a throwaway container on the new image), verified with `pg_restore --list`.
   Dumps stay on the host or in an operator-only folder (mode 600), never in git.
3. Restore onto a **new**, empty volume with the new image. **Never** point the new image at the
   previous major's volume. `PGDATA` stays `/var/lib/postgresql/data`.
4. `db-grants` moves to the same tag as `postgres`.
5. Start the stack; Flyway should be a no-op on the restored schema. A Flyway "newer than
   verified" warning for a new PostgreSQL line is expected and is not a failure (see the
   registry notes).
6. Checks G, verify-grants, human Admin UI login + MFA, then update the ledger.
7. Bring the data back under the stock name `postgres-data` so no override remains on the host.
   Docker cannot rename volumes: preserve the previous major's data in a backup volume, then copy
   the new data into `postgres-data`. The previous data stays the fallback.
8. **Never** `down -v`; do not delete the previous volume or the snapshot in the same window.

Generic floor for every component: [`major-upgrades/README.md`](../../product-docs/global/hygiene/major-upgrades/README.md) § Database.

### A. Preconditions

Covered by the plan go (unless a pre-check needs its own touch of the live host — then ask).

1. No test or evaluation campaign in flight on the instance.
2. Announce the maintenance window and a **precise start time** if needed. Reference timings (2026-10-25 / #961): about **18 to 27 s** measured per API (four windows for #961; ~**90 s** total), about **25 s** for a single API restart, **6–9 s** for postgres recreate; **plan for up to ~2 min** of operator attention per API step.
3. All stack containers healthy (`$C ps` from `<compose-dir>`).
4. Note current image IDs / tags for admin-api, auth-api, integration-api, demo-login, migration.
5. Read release notes: if a **Flyway** migration is required, rollback becomes schema-aware (see H) and migration must run before APIs (see F).

### B. Read-only pre-check

Presence, mode, and metadata only — **never** print key material, blob bytes, or `.env` values.

1. On named volume `<encryption-secrets-volume>`: if using a throwaway container, **mount the volume read-only**. Confirm `master.key` and `audit-hmac.key` exist; record **mode and owner only** (e.g. `stat` / `ls -l` — never `cat`, never `docker cp` of secret files into tickets or `/tmp` reports). Align with [`docs/OPERATIONAL.md`](../OPERATIONAL.md) post-upgrade hygiene.
2. **`audit-hmac.key` (read-only first):** expect POSIX mode **600** and owner = **API runtime user** (`spring` / **UID 100**, **GID 101** — same as `master.key` from [`docker/generate-encryption-keys.sh`](../../docker/generate-encryption-keys.sh)). Report `compliant` or `needs-fix` (mode/owner observed → expected) — **never** content or absolute paths. On the 2026-10-25 community instance the mode was **644**; fixed to **600** with that owner (distinct go; restart one API and require the HMAC init log line in G). Wrong owner with mode 600 **can fail silently** (signing disabled); confirm in [`AuditHmacService`](../../ezkey-core/src/main/java/org/ezkey/audit/integrity/AuditHmacService.java) — mode/owner fix alone is not enough without the log check.
3. Database metadata only — **exact** read-only query (column names from Flyway `V3__…` / `ezkey_keyset_blob`):

   ```sql
   SELECT version, length(keyset_data), last_updated_at FROM ezkey_keyset_blob;
   ```

   Expect `version >= 1`. **Forbidden:** `SELECT *`, `\d+`, `COPY`, or dumping the keyset table to a terminal; **never** select or paste `keyset_data`. ADR-0016: the blob row is the sole keyset authority; `master.key` wraps the Tink envelope.
4. From current API logs, note **kid** (primary key id) and blob **version** for post-upgrade comparison. Logs may carry kids/versions only — never key material ([`docs/SECURITY_POSTURE.md`](../SECURITY_POSTURE.md)).

### C. Backups before any change

1. Timestamped `pg_dump -Fc` of the Ezkey database; verify with `pg_restore --list` (non-destructive list). Use `umask 077`; file mode **600**.
2. Restricted archive of key files from `<encryption-secrets-volume>` (`umask 077`, mode **600**; never unpack into the git worktree). Store the **key archive separately** from the database dump (dump + keys together would give plaintext access). Keep both **encrypted at rest** on the operator machine; define retention and **delete after the window**.
3. Copy dump and archive **off the VM** to the operator machine, **outside the repo**, restricted ACL; **delete on the VM** after a verified copy. Do not leave both artefacts co-located on the VM.
4. Backup live `.env` and compose files on the VM (`cp -p`, timestamp suffix, mode **600** — do not commit).
5. Tag current images as `:rollback-pre-<n>` (or `:rollback-pre-<short-sha>`) for: admin-api, auth-api, integration-api, demo-login, migration.

### D. Secrets and configuration

1. If the release adds a **new mandatory** `.env` variable (example for #961 / ADR-0016: `EZKEY_DB_CRYPTO_PASSWORD` — **no default**, compose fails closed if unset), generate it **on the VM** without displaying it or putting it on a command line (shell history / `ps`). Keep the live file mode **600**. Also add the new variable to the **operator copy** of `.env` (gitignored) when introduced — never paste the value into chat/tickets/git.
2. No blind replacement of Caddyfile or `.env`.
3. No blind `--sync-operator-files` (see script gap above). Diff first; apply only after human go. The **announced plan must list the files to change** (from that diff) **and the backup destination**; any file **outside** the announced diff needs a **separate go**.
4. Do **not** load the live `.env` with `. ./.env` or `source`. Bash runs unquoted words, so a value with spaces (`Ezkey Community`) or a cron expression (`*/20 ...`) is executed as a command. Docker Compose reads the file itself (`--env-file .env`, or the compose-directory default). `verify-grants.sh` parses only the Postgres keys it needs (see G.1). **Never** under `set -x`, and **do not** leave secret values in the session shell. The Docker warning that a **volume already exists but was not created by Docker Compose** is pre-existing and harmless.

**Role password rotation (#1017).** From the compose directory, [`scripts/db/rotate-role-passwords.sh`](../../scripts/db/rotate-role-passwords.sh) `--docker` replaces the four application role passwords (`ezkey_migrate`, `ezkey_admin`, `ezkey_auth`, `ezkey_integration`, keys `EZKEY_DB_MIGRATE_PASSWORD`, `EZKEY_DB_ADMIN_PASSWORD`, `EZKEY_DB_AUTH_PASSWORD`, `EZKEY_DB_INTEGRATION_PASSWORD`) and writes them into `.env` only after one committed `ALTER ROLE` transaction. Run it under [tmux](#terminal-sessions-tmux). Server `log_statement` must already be `none` (exit 4); the session also sets `log_statement=none`, `log_min_duration_statement=-1`, `log_min_error_statement=PANIC`, `log_transaction_sample_rate=0`, and `log_min_duration_sample=-1` before `BEGIN`. The script refuses (exit 8) if a `shared_preload_libraries` entry names `pg_stat_statements`, `pgaudit`, or `auto_explain` (a directory prefix and a trailing `.so` still match). Values stay in mode-600 files and on stdin. Run it in a deliberate window: the script names the APIs to recreate and does not recreate them. Follow § *Window rules* for that recreate. It does not rotate `POSTGRES_PASSWORD` or `ezkey_crypto`. The live ezkey.online rotation ran in the 2026-11-22 window with this script (#1017; script merged in #1447). Ledger: [`community/DEPLOYED.md`](community/DEPLOYED.md).

### E. Code and images

1. Build on the operator machine or in CI — **no git clone / build on the VM**.
2. `docker load` images on the VM; verify label `org.opencontainers.image.revision` matches the intended SHA.
3. Install only files required by the delta (compose snippets, scripts) after `diff` against the live copies.
4. **Manual compose sync** (when the announced plan lists a compose file; same sequence as
   [`community/UPGRADE-PLAYBOOK.md`](community/UPGRADE-PLAYBOOK.md) § 4.3b), **before**
   `d3-deploy.sh`:
   1. Copy the target file to the VM under a **candidate** name (for example
      `docker-compose.yml.candidate-<short>`) — never overwrite the live file first.
   2. `diff -u` the live file against the candidate on the VM; the hunks must match the
      announced plan (any unexpected hunk stops and returns to Marc).
   3. Backup: `cp -p` the live file to `*.bak.pre-<short>-<TS>` (mode **600** — § C.4).
   4. Replace the live file with the candidate content, then `$C config -q` from
      `<compose-dir>`.
   5. Do **not** use blind `--sync-operator-files`.

### F. Deployment, one step at a time

Wait for healthy before the next recreate. Use `$C` (the three-file compose above).

1. If release notes announce a Flyway migration that **drops or reshapes mapped columns**: **stop**
   the schema consumers first so old images do not race `ACCESS EXCLUSIVE` locks and so a failed
   migration is not paired with live writers:

   ```bash
   $C stop demo-login integration-api auth-api admin-api
   ```

2. If release notes announce a Flyway migration: run **`migration`** to completion **before**
   `db-grants` and **before** APIs. Lightsail compose defines `db-grants` with
   `depends_on: migration: condition: service_completed_successfully` — do not invert that order.
   `--apis-only` does not ship the migration image — run this step explicitly (Window rules).

   ```bash
   $C up --no-deps --no-build --force-recreate migration
   ```

   Expect exit **0** and Flyway success lines for the new versions. On failure: do **not** start
   old images on a partial schema — dump restore (§ H-bis) after Marc's go.

3. Run **`db-grants`** after migration (or alone when there is no migration). Lightsail compose
   defines it as a one-shot (`restart: "no"`, entrypoint `apply-grants.sh`):

   ```bash
   $C up --no-deps --no-build --force-recreate db-grants
   ```

   Expect exit **0** and a **“Grants applied”** log line. If a future compose no longer treats the service as a completing one-shot, use `$C run --rm --no-deps db-grants` (or equivalent). On volumes from before ADR-0016, `apply-grants.sh` creates `ezkey_crypto` idempotently when missing (`EZKEY_DB_CRYPTO_PASSWORD` required — #961 B1).

4. Recreate **one API at a time** with:

   ```bash
   $C up -d --no-deps --no-build --force-recreate <service>
   ```

   Order: **admin-api** first (sole keyset writer under ADR-0016), then **auth-api**, **integration-api**, **demo-login**. Wait until healthy after each (about **18 to 27 s** measured; four windows for #961; later windows often ~**30 s**). Leave `--remove-orphans` off (Window rules).
5. **Do not** recreate **postgres**, **caddy**, or the JavaMelody **collector** in this API window (postgres: separate window above) unless the announced plan names them.
6. When the plan retires an integration or revokes keys, that click is a human Admin UI action with MFA, after this SHA's API and Admin UI are up. The audit log is the record. Not SQL (Window rules). Plan the slot in the window before it starts.

### G. Checks

Final login/MFA: **human on their device** (not a bot). Success is recorded in **I**, not by an extra go.

1. From `<compose-dir>` (the directory that holds the live `.env`):

   ```bash
   EZKEY_POSTGRES_CONTAINER=ezkey-exp-postgres ./scripts/db/verify-grants.sh --docker </dev/null
   ```

   The script's `docker exec -i` reads stdin. Over SSH or in a pipe, the `</dev/null` redirect keeps the session from stalling on that read (Window rules). Lightsail compose container name is `ezkey-exp-postgres`; the script default is the lab name `ezkey-postgres`. **Always** set `EZKEY_POSTGRES_CONTAINER=ezkey-exp-postgres` on this host: without it the script prints `No such container` and then grant `FAIL` lines that are false failures (this rolled back the first 2026-11-24 volume alignment attempt). The script reads **only** the Postgres keys it needs from `./.env` (`PGHOST`, `PGPORT`, `PGDATABASE`, `PGUSER`, `PGPASSWORD`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `EZKEY_DB_*_PASSWORD`, `EZKEY_POSTGRES_CONTAINER`). Pass `--env-file PATH` when the file is not `./.env`. It does **not** `source` or `.` the file and does **not** `eval`: unquoted spaces (`Ezkey Community`) and cron expressions (`*/20 ...`) stay literal. Variables already exported win over the file. **Never** display the values, pass them on argv, or run the script under `set -x`. Role passwords (`EZKEY_DB_*`) are often absent from the community `.env`; when they are unset, the script **falls back** to catalog checks (`has_table_privilege` / `role_table_grants`, including `ezkey_keyset_blob`) as that admin/owner and prints a clear mode message. When all five role passwords are set, it runs the stronger per-role login smoke instead. Success using the **default** superuser password means **rotate it**. Confirm `ezkey_crypto` is **SELECT-only** on `ezkey_keyset_blob` (ADR-0016 / #961).
2. Logs show **“Keyset loaded from database”** (or equivalent) with the **same kid and version** recorded in B. Any **“Materializing new keyset”**, **“Generating new keyset”**, or a **refused API start** (fail-closed) → **stop immediately**. There is no switch to get past such a start: at-rest encryption is always on (#942). **If a new keyset was created:** stop, do not start any more API, and decide with the project owner between image rollback and database restore (H.5); do not assume encrypted fields stay readable under a new authority.
3. After any `audit-hmac.key` mode/owner fix (or when verifying compliance): the restarted API’s log **must** show **“Audit HMAC integrity signing initialized”** (mandatory — wrong owner with 600 can fail silently; confirm in `AuditHmacService`). Report mode/owner only, never content or exact path.
4. Containers healthy; `org.opencontainers.image.revision` matches the target SHA. **Wait until
   all recreated APIs are healthy** before the public smoke below.
5. Public HTTPS probes (spot-check; `/` alone is not enough — finish with human login). Expected
   codes on the community hostnames:

   | URL | Expected |
   |-----|----------|
   | `https://admin-api.ezkey.online/` | **401** |
   | `https://auth-api.ezkey.online/` | **403** |
   | `https://integration-api.ezkey.online/` | **401** |
   | `https://demo-login.ezkey.online/healthz` | **200** |
   | `https://admin-ui.ezkey.online/` | **200** |
   | `https://admin-ui.ezkey.online/login` | **200** |

   Helper: [`scripts/lightsail/window/sm-public.sh`](../../scripts/lightsail/window/sm-public.sh).
6. **Trusted proxies (Guard 2):** perform **two Admin UI browser logins** (paths under
   `/api/v1/admin/auth/*`), each from a **different egress network**, so two distinct client IPs
   appear in the Caddy access log for `admin-api.ezkey.online` **and** in the audit log for
   `api_name='ADMIN_API'`, same set, none private, Docker, or Cloudflare edge. Scope is
   admin-api only because Caddy `log_skip` drops every other path; auth-api, integration-api,
   and demo-login have no access log — a mobile path that already saw two networks while the
   Admin UI browser stayed on one does **not** count. Exclude `INTEGRATION_API`
   `AUTH_ATTEMPT_CREATED` rows from an internal creator (expected private/Docker IP). Counts and
   classes only — never print the IPs. Helper:
   [`scripts/lightsail/window/g2b-trusted-proxies.sh`](../../scripts/lightsail/window/g2b-trusted-proxies.sh).
   The 2026-12-01 window's first Guard 2 attempt was a NO-GO until this scope was applied;
   the 2026-12-08 window reconfirmed that Admin UI browser dual-network logins are required.
7. Admin UI login + MFA completed by a human (proves database-reading paths). Demo Login / app
   path as named in the window plan (Guard 3).

### H. Rollback (no schema change, database intact)

**Explicit human go** (Marc, Deploy thread) before every rollback action. If a Flyway migration
**did** run and dropped or reshaped mapped columns, do **not** use image-only rollback — use
§ *H-bis* instead.

1. Restore compose and `.env` backups from C.
2. Retag `:rollback-pre-<n>` images to the tags compose expects (e.g. `:latest`).
3. `$C up -d --no-deps --no-build --force-recreate` each service that was upgraded (same order discipline as F if Admin must lead).
4. The `ezkey_crypto` role and grants **may stay** after a temporary rollback (idempotent). If the rollback becomes **permanent**, **drop** the `ezkey_crypto` role or **rotate** its password.
5. Helper: [`scripts/lightsail/window/rollback-images.sh`](../../scripts/lightsail/window/rollback-images.sh) (banner requires separate go).

### H-bis. Rollback with schema change (dropped columns)

When Flyway applied `DROP COLUMN` (or any irreversible mapped-schema change), **image retag alone
is not enough**: an old image on the new schema fails on every query that maps a dropped column.
Community has **no SLA**; post-dump writes are lost.

**Explicit human go** (Marc, Deploy thread) before every step. Prefer the scripted path in
[`scripts/lightsail/window/rollback-dump-restore.sh`](../../scripts/lightsail/window/rollback-dump-restore.sh).

1. `$C stop demo-login integration-api auth-api admin-api connector-smtp`.
2. Record DB owner at pre-check (F / 4.1). Restore into a **clean** database (not onto the
   post-migration schema):

   ```bash
   docker exec ezkey-exp-postgres psql -U postgres -c "DROP DATABASE ezkey_db WITH (FORCE)"
   docker exec ezkey-exp-postgres psql -U postgres -c "CREATE DATABASE ezkey_db OWNER <owner-from-pre-check>"
   docker exec -i ezkey-exp-postgres pg_restore -U postgres -d ezkey_db --exit-on-error < <dump>
   ```

3. Retag `:rollback-pre-<short>` → `:latest` for migration and the upgraded services.
4. `$C up --no-deps --no-build --force-recreate migration` (no-op on restored Flyway history),
   then `db-grants`, then APIs one at a time (admin-api first); `verify-grants.sh`.
5. Republish Admin UI from the previous SHA (or reactivate the previous Pages deployment).
6. Re-upload community API Shield schemas from the previous SHA if old schemas were deleted.
7. Public smoke + human Admin UI login. Ultimate net: new instance from the pre-window Lightsail
   snapshot — Marc only; static IP, DNS, SSH `HostName` (Deploy pitfalls).

### I. Report

Record in operator notes / [`community/DEPLOYED.md`](community/DEPLOYED.md) (public ledger: no secrets, no origin IPs):

- Exact commands and target SHA (**placeholders only**)
- Times (**ET**); measured outage per window and total (use A.2 reference timings as a baseline)
- Public ledger: **kid unchanged (yes/no)** and **version N** — exact kid values stay in operator notes only
- `verify-grants` result, HTTP codes, `audit-hmac.key` compliant/fixed (mode/owner only)
- Deviations from this checklist
- Admin UI (and ezkey.org, when that tree changed) published after the API and before user tests, when both changed (Window rules)
- **Cleanup:** remove window leftovers (probe artefacts, transferred image archive and transfer folder on the VM, image tarball on the operator machine); resync the operator copy of `.env` (gitignored) and add any new variable introduced in D

---

## Deploy pitfalls (community host)

Short operator checklist verified against repo scripts/compose (not live VM observation):

1. **Caddyfile sync name must match the compose bind mount (#863)** — Compose mounts
   `./Caddyfile.ezkey-online`; `--sync-operator-files` must scp to that same remote
   basename and verify sha256 on **that** file. Renaming to remote `Caddyfile` while
   compose still mounts `./Caddyfile.ezkey-online` makes Docker create an empty
   root-owned directory, leaves caddy `Created`, and surfaces as Cloudflare **521** on
   all API hosts. `--dry-run` and bind-mount preflight (before remote `up`) must catch
   this. Deploy scripts still require `--target community` or `LIGHTSAIL_SSH_HOST`
   (no silent Host default — #812). After `--sync-operator-files --remote-up`, the
   script runs bind-mount preflight, verifies the mounted Caddyfile sha256, and
   `force-recreate`s caddy (plain `up -d` does not reload Caddy).
2. **Grants container** — Compose service `db-grants` (`container_name: ezkey-exp-db-grants` in
   [`docker-compose.yml`](../../experimental-hybrid/lightsail/docker-compose.yml)) applies
   [`scripts/db/apply-grants.sql`](../../scripts/db/apply-grants.sql) after migration. APIs depend on
   it (`condition: service_completed_successfully`). Do not skip or remove it on a fresh bring-up.
3. **Never `--clean-start` on a kept community DB** — `--clean-start` / `full` are destructive
   (`docker compose down -v`). Community requires `EZKEY_CONFIRM_WIPE=ezkey-online` and is for
   **first commissioning only**. For upgrades on a kept DB: follow
   **[Non-destructive upgrade (checklist)](#non-destructive-upgrade-checklist)** (not blind
   `rolling` / `--sync-operator-files --remote-up` — that path can overwrite live Caddyfile /
   `.env`).
4. **Static IP attach / detach changes the instance public IPv4** — attaching or detaching
   `ezkey-online-community` (or any Lightsail static IP) immediately changes the address the
   instance presents. Update the four proxied Cloudflare **A** records
   (`admin-api`, `auth-api`, `integration-api`, `demo-login`) and SSH `HostName` on the
   aliases that exist (`ezkey-online`, `ezkey-online-db`; planned alias
   `ezkey-online-metrics` is not yet on Rootbeer — see decision 2026-10-19) right after the
   change. The Lightsail firewall and Origin CA certificate do **not** change on
   attach/detach — only DNS **A** records and SSH `HostName` do. After an instance
   **recreate**, re-run `open-ports.sh` (Cloudflare 443 posture — do not reopen 443 to
   `0.0.0.0/0`). Until DNS and SSH catch up, API calls time out and deploy scripts fail to
   connect. Stop/start with the static IP **still attached** does **not** change
   `<static-ip ezkey-online-community>`.
5. **Docker `json-file` log rotation** — Compose sets `x-logging` on every service
   (`max-size: 20m`, `max-file: 3` — sized for a ~4 GB RAM / ~80 GB-disk VM; ceiling ≈ 480 MiB).
   Rotation applies only when a container is **created**; it does not resize logging on an
   already-running host.

   **Rolling upgrade that adds or changes `logging:`:** `docker compose up -d` recreates **all**
   services that inherit the new logging config (typically all 8, **Postgres included**). Named
   volumes are kept, but there is a short outage while containers restart. Old json-file logs
   disappear with the old container IDs — **scan before `up`**. `scripts/ops/` lands with
   `--sync-operator-files` (same pass as `--remote-up` would recreate containers), so:

   1. Export with `--target community --sync-operator-files` **without** `--remote-up` (or `scp` the script)
   2. On the VM: `bash scripts/ops/docker-log-hygiene.sh --project ezkey-experimental-lightsail --scan`
   3. Then `--target community --remote-up` (or a later sync+up pass)

   After `up`, confirm rotation with `docker inspect` or
   `bash scripts/ops/docker-log-hygiene.sh --project ezkey-experimental-lightsail`.
   Rotated-file purge needs sudo under `/var/lib/docker/containers`.
6. **Window rules** — before a kept-DB window, read § *Window rules* (`--no-deps --no-build`,
   no `--remove-orphans`, `verify-grants.sh </dev/null`, `--apis-only` skips migration,
   `EZKEY_SKIP_DOTENV=1` for the Rootbeer repo-root `.env`, tenant-admin integration create,
   Admin UI publish before user tests, revocation in the Admin UI, manual DNS).

### Log rotation and hygiene (next install)

For a **new** Lightsail bring-up (not a remote action from a laptop against the live instance):

1. Deploy with the compose file above so every service inherits `x-logging`.
2. On the VM after `compose up`, run check mode:

   ```bash
   bash scripts/ops/docker-log-hygiene.sh --project ezkey-experimental-lightsail
   ```

3. Periodically (e.g. monthly) re-run check; optional `--scan` prints **counts only** of
   credential-like patterns (never values). Plan cleanup with `--purge` (dry-run; project
   containers only); apply with `--purge --apply --yes` when non-interactive.

### Post-upgrade checks (m6)

Follow the canon checklist in [`docs/OPERATIONAL.md`](../OPERATIONAL.md) § Post-upgrade checks
(m6) — including the read-only in-volume credentials check (never `cat` / never `docker cp` to
`/tmp`). Deletion of `bootstrap-credentials.json` happens **only with Marc's go**.

Canon and “what it never does”: [`docs/OPERATIONAL.md`](../OPERATIONAL.md) § Log rotation and hygiene.

**Note (stale refs checked on `main`):** this runbook no longer contains a `TODO:223` marker.
Lab scripts under `scripts/lab/` and `scripts/db/verify-grants.sh` default
`EZKEY_POSTGRES_CONTAINER` to `ezkey-postgres`; the Lightsail compose Postgres container is
`ezkey-exp-postgres` — set the variable explicitly on this host (G.1).

## Naming lock (Audrey/Marc)

Community instance branding and bootstrap admin (exact spelling **Ezkey**, never EasyKey):

- `EZKEY_ORGANIZATION_NAME=Ezkey Community`
- `EZKEY_ORGANIZATION_DESCRIPTION=Public community MFA instance for evaluation — alpha, best-effort, no SLA.`
- `EZKEY_ORGANIZATION_ABOUT_URL=https://ezkey.org/community-instance.html`
- Bootstrap admin username: `admin.community` (not `admin.docker`)

Set these in the VM `experimental-hybrid/lightsail/.env` (see `.env.ezkey-online.example`). Public `GET /api/v1/public/instance-info` reads organization env at process start; clean-start reseeds the system tenant/admin from the same values. Do not claim production/SLA in these strings.

