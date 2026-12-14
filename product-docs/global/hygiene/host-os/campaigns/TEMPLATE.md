# Host OS campaign — YYYY-MM-DD H{1|2|3}

## Metadata

- **Date:** YYYY-MM-DD
- **Tier:** H1 / H2 / H3
- **Instance:** `ezkey-online` (community)
- **Operator / agent:** _(rootbeer-local; name)_
- **Marc go:** obtained YYYY-MM-DD HH:MM America/Toronto — verbatim quote in Notes (or N/A)
- **Issue:** #909
- **Branch / PR:** _(docs PR that lands this note)_

## Signal (before)

| Field | Value |
|-------|-------|
| `/etc/system-release` | |
| Locked `releasever` (before) | |
| `dnf check-release-update` | none / `2023.x.YYYYMMDD` (releases behind: ) |
| `RELEASE_UPDATE` line | `RELEASE_UPDATE=yes / no / unknown` with `CRITICAL=` and `IMPORTANT=` |
| Critical / Important (count + packages of interest) | _(flag in the pre-go plan if present: glibc, systemd, openssl, openssh, containerd, runc, docker — not a hard stop)_ |
| Kernel (`uname -r`) before | |
| `needs-restarting -r` before | exit 1 = reboot required / exit 0 = no reboot |
| `docker ps` summary | |
| `gitShortSha` before (`instance-info`) | |

Command: `./scripts/lightsail/os-patch-check.sh --target community`

## Pre-intervention

| Field | Value |
|-------|-------|
| Snapshot name | `pre-al-<target>-YYYYMMDD-HHMM` (ET; not git SHA) |
| Snapshot state | available (created …, available … America/Toronto) |
| Snapshot taken via | AWS CLI profile `ezkey-lightsail` (rootbeer); same create/wait pattern as `g1-snapshot.sh` |
| Older snapshots deleted | none / list — deletion needs its own Marc go |
| Live snapshot inventory synced | `aws lightsail get-instance-snapshots` (filter `ezkey-online`) vs DEPLOYED kept list |
| pg_dump path (H2/H3 only; on rootbeer, never in git) | N/A / `…` |

## Apply

- Commands run (no secrets):
- Target `releasever` after (dated release from the check; H1 and H2):
- Reboot performed: yes / no
- Reboot Marc go timestamp (if yes): covered by window go / …

## Signal (after)

| Field | Value |
|-------|-------|
| Locked `releasever` (after) | |
| Kernel (`uname -r`) after | |
| `needs-restarting -r` after | |
| Critical / Important remaining | |
| `docker ps` summary | _(all `ezkey-exp-*` with healthchecks healthy; caddy running)_ |
| `gitShortSha` after | _(must match before)_ |

## Post-checks

- [ ] Wait gate: no `sm-public.sh` until containers healthy / admin-api left 502 (expect ~1m30–2m API outage)
- [ ] `sm-public.sh` → `401 403 401 200 200 200`
- [ ] `os-patch-check.sh --target community` → `BEHIND=0` (clean enough to close)
- [ ] `curl -sS https://admin-api.ezkey.online/api/v1/public/instance-info` — `gitShortSha` unchanged
- [ ] Optional m6: [`docs/OPERATIONAL.md`](../../../../../docs/OPERATIONAL.md) § Post-upgrade checks (m6)
- [ ] [`DEPLOYED.md`](../../../../../docs/lightsail/community/DEPLOYED.md) Host OS fields + kept-snapshot list match live AWS

## Outcome

- **Result:** success / rolled back / aborted
- **Rollback used:** none / snapshot→new instance + static IP (own Marc go) / pg_dump restore
- **Outage:** _(API 502 window, America/Toronto)_
- **Notes:** _(Marc go verbatim quote + timestamp; snapshot rotation deferred unless own go)_
