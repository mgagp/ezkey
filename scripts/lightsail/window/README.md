# Community window scripts (`ezkey.online`)

Reusable Bash helpers for a **kept-DB** community upgrade window. Parameterized by
`--sha` / `--prev` / `--ts`. No window-specific constants, no secrets, no origin IPs.

**Canon:** [`docs/lightsail/community/UPGRADE-PLAYBOOK.md`](../../../docs/lightsail/community/UPGRADE-PLAYBOOK.md)
and [`docs/lightsail/community-host.md`](../../../docs/lightsail/community-host.md)
§ *Non-destructive upgrade* / § *Window model*.

**Who runs them:** a rootbeer-local (or other operator-machine) agent with SSH to the
community host and the `ezkey-lightsail` AWS profile. Cloud agents document and open PRs;
they do not SSH to the host.

## Listing

| Script | Where | Role |
|--------|-------|------|
| `common.sh` | sourced | Shared `--sha` / `--prev` / `--ts` parsing (shipped by `rh.sh`) |
| `h0-state.sh` | host | Read-only pre/post state (labels, Flyway, DB owner, CHALLENGE names, keyset metadata) |
| `g1-backup-host.sh` | host | Guard 1: dump, conf/certs, key archive, rollback tags |
| `g1-copy.sh` | local | Copy dump + keys off VM; `sha256sum -c` |
| `g1-snapshot.sh` | local | Lightsail snapshot; wait until `available` (app windows: `pre-<sha>-<ts>`; Host OS H1/H2 uses the same AWS CLI pattern with `pre-al-<release>-…` — see host-os README) |
| `g1-rmkeys.sh` | host | Shred key archive on VM after verified copy |
| `d3-deploy.sh` | host | Stop (optional) → migration → db-grants → recreate |
| `g2b-trusted-proxies.sh` | host | Guard 2 scoped to admin-api events |
| `g3-smoke-evidence.sh` | host | Audit count evidence for Guard 3 (human MFA remains) |
| `h3-logs.sh` / `h4-logs.sh` | host | Log hygiene counts (#737, secret-like lines) |
| `sm-public.sh` | local | Public HTTP codes 401/403/401/200 + Admin UI 200/200 |
| `s0-shield-check.sh` | local | Package each community schema into a temporary file and compare it with the uploaded SHA-256, one verdict per API ([playbook § 4.1](../../../docs/lightsail/community/UPGRADE-PLAYBOOK.md)); no Cloudflare call. Test: `bash scripts/lightsail/window/s0-shield-check.test.sh` |
| `rollback-images.sh` | host | **Separate go** — image retag only (no schema change) |
| `rollback-dump-restore.sh` | host | **Separate go** — dump restore after DROP COLUMN |
| `rh.sh` / `rl.sh` | local | SSH / local runners that append `window.log` (`rh.sh` bundles `common.sh`; passes `bash -s --`) |

## Conventions

- Pass `--sha` as the **full** target git SHA when checking
  `org.opencontainers.image.revision`. Short form is derived as the first 8 chars for
  backup / snapshot / rollback tag names (`pre-<short>-<ts>`, `:rollback-pre-<short>`).
- `rh.sh` always ships `common.sh` beside the host script in a remote temp dir, then runs the
  script there. Do **not** insert a manual `--` after the script name for `--sha` / `--ts`
  (the runner already uses `bash -s --`). Do not require a pre-copied standalone host script.
- Never `source` the VM `.env` or the operator repo-root `.env`. Never `set -x` near secrets.
- Forbidden compose flags: `down -v`, `--clean-start`, `--remove-orphans` (during a window),
  blind `--sync-operator-files`, `--remote-up`.
- Git Bash: set `MSYS_NO_PATHCONV=1` only for `docker exec` commands that carry a `/path`.
  Quote flags a CRLF `sed` could truncate (example: `uname '-r'`).
- Rollback scripts print a banner and require Marc's go written in the Deploy thread.
- Guard 2 needs **two Admin UI browser logins** from two networks (admin-api only); auth-api
  mobile dual-network traffic does not satisfy the guard.

## Example (schema-changing window)

```bash
export EZKEY_WINDOW_DIR=/path/to/operator-window-dir   # outside git
export EZKEY_WINDOW_BACKUP_DIR=/path/to/operator-backups
SHA=<full-target-sha>
PREV=<full-previous-sha>
TS=$(date +%Y%m%d-%H%M)

# Guard 1
./scripts/lightsail/window/rh.sh --window-dir "$EZKEY_WINDOW_DIR" \
  g1-backup-host.sh --sha "$SHA" --ts "$TS"
./scripts/lightsail/window/rl.sh --window-dir "$EZKEY_WINDOW_DIR" \
  g1-copy.sh --sha "$SHA" --ts "$TS" --backup-local "$EZKEY_WINDOW_BACKUP_DIR"
./scripts/lightsail/window/rl.sh --window-dir "$EZKEY_WINDOW_DIR" \
  g1-snapshot.sh --sha "$SHA" --ts "$TS"

# Deploy (migration before db-grants; stop APIs when DROP COLUMN)
./scripts/lightsail/window/rh.sh --window-dir "$EZKEY_WINDOW_DIR" \
  d3-deploy.sh --sha "$SHA" --stop-apis-first --with-migration --with-db-grants \
  --services admin-api,auth-api,integration-api,demo-login
```
