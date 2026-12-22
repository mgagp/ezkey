# Host OS hygiene — community Lightsail (`ezkey-online`)

Punctual hygiene lane for the **community** Amazon Lightsail VM (`ezkey-online`,
Amazon Linux 2023). App deploys and Compose rolling upgrades stay in
[`docs/lightsail/community-host.md`](../../../../docs/lightsail/community-host.md) and
[`experimental-hybrid/`](../../../../experimental-hybrid/); this lane owns **host OS**
signal, patching, minor release upgrades, and eventual major / blue-green host moves.

**Not** a CI gate. **Not** a product vision / ADR / backlog program. Campaign notes under
[`campaigns/`](campaigns/) record what ran (releasever, kernel, reboot, snapshot, checks).

**Executable by a rootbeer-local agent, not cloud agents.** Local agents on Marc's Windows
workstation (rootbeer) have direct SSH via the private key in rootbeer's SSH config. Cloud
agents have no SSH route to the instance and must not invent one. Snapshot and `pg_dump`
steps also assume the `ezkey-lightsail` AWS CLI profile and local storage on rootbeer.

GitHub visibility: [#909](https://github.com/mgagp/ezkey/issues/909).

---

## Decisions (Marc 2026-10-19) — repo-is-memory

One line each (reason + issue):

- **IAM snapshot APIs on EzkeyLightsailOperator** — Marc added `lightsail:CreateInstanceSnapshot`,
  `GetInstanceSnapshot` / `GetInstanceSnapshots`, `DeleteInstanceSnapshot` (Resource `*`) so
  H1/H2 can take a pre-intervention snapshot from rootbeer; read verified 0 snapshots and
  Lightsail automatic snapshots not enabled (#909).
- **Snapshot before every H1/H2** — rootbeer agent creates the snapshot via AWS CLI profile
  `ezkey-lightsail` before applying OS changes so rollback has a known disk image (#909).
- **Snapshot retention (by lineage)** — keep the latest pre-intervention snapshot of **each**
  lineage (OS `pre-al-*` and app `pre-<sha>-*`) **plus** the previous known-good app
  snapshot; list the kept set in [`DEPLOYED.md`](../../../../docs/lightsail/community/DEPLOYED.md);
  delete only on Marc's own go. Same rule as
  [`UPGRADE-PLAYBOOK.md`](../../../../docs/lightsail/community/UPGRADE-PLAYBOOK.md) § 4.8
  (#1847 item 6; bounds Lightsail snapshot cost without dropping a same-day OS snapshot when
  an app window lands the same day) (#909).
- **CreateInstanceSnapshot exercised** — first H1 runs validated create; IAM Resource ARN
  scoping remains a Christophe follow-up (#909).
- **pg_dump before H2 and H3 only** — logical DB backup on rootbeer complements the disk
  snapshot when reboot or host move can leave Postgres mid-flight; H1 security patches do not
  require it (#909).
- **AL2023 deterministic upgrades** — `dnf check-release-update`, then
  `dnf upgrade --releasever=2023.x.YYYYMMDD` (never `latest`) so the host does not float.
  Pinning the **latest dated** release is a **cumulative direct jump**: one step can skip
  multiple intermediate releases (e.g. `BEHIND=4` on 2026-12-22). Sequential hops are not
  required. Plain `dnf update` stays on the locked repo and is a no-op for fixes that
  shipped in a newer release (the 2026-11-02 H1 practice; #909).
- **dnf-automatic not adopted** — conflicts with deterministic `releasever` upgrades and would
  apply patches without the snapshot / Marc-go gates; no swap for auto-apply. The 2026-11-22
  detection change does not enable it (#909).
- **Locked-releasever blind spot (found 2026-11-22)** — `dnf updateinfo` on the installed
  releasever reported no advisories while newer AL2023 releases carried Important fixes,
  because each release repo is immutable; Marc chose option 2: weekly read-only detection
  against the latest dated release, and apply stays a separate H1/H2 window (Edgar,
  snapshot, reboot or docker restart, Marc go; no dnf-automatic) (#909).
- **Execution boundary** — the weekly read-only check and H1/H2 apply run from rootbeer
  (SSH + AWS profile). Fred owns the weekly check; Edgar owns the apply window. Cloud
  agents document and open PRs only (#909).
- **H1 go scope (2026-12-14)** — Marc's go in the executing agent's own thread covers
  snapshot + `dnf upgrade` + reboot + post verification; snapshot rotation, rollback, and
  the docs PR merge each need their own go (reason: one window must not silently delete
  rollback assets or land ledger edits) (#909).
- **H1 post-reboot wait (2026-12-14, refined 2026-12-22)** — do not run `sm-public.sh` until
  every long-running `ezkey-exp-*` with a healthcheck is `healthy` (`caddy` only needs
  `Up`). `instance-info` HTTP 200 can land while Spring APIs are still `health: starting`
  (2026-12-22: API 200 at +102 s, all healthy at +120 s). Expected reboot outage
  **~1m30s–3m15s** (measured: 3m11s, 1m53s, 1m55s, 1m36s, 1m45s, and 1m42s API 200 /
  2m00s all healthy on 2026-12-22) (#909).
- **H1 sensitive packages are a flag, not a hard stop (2026-12-14, Marc-approved)** — glibc,
  systemd, openssl / openssl-libs, openssh, containerd, runc, and docker / docker-ce must be
  named explicitly in the plan presented before the go; the go is then given knowing that
  package set (reason: routine H1s often include them; blocking would invent a second gate)
  (#909).
- **H1 disk STOP thresholds (2026-12-14, Marc-approved)** — stop when `/` shows Use% ≥ 85 or
  Avail < 2G (reason: upgrade + new kernel can fill the volume) (#909).
- **H1 registry merge = docs PR merge (2026-12-14, Marc-approved)** — after success, the
  separate merge go is for the docs PR that lands `DEPLOYED.md` Host OS + the campaign note;
  `major-upgrades/registry.yaml` is not an H1 step (#909).
- **H1 helper go attestation (2026-12-14, Marc-approved)** — when Deploy briefs a rootbeer
  helper, paste Marc's go **verbatim with its timestamp**; paraphrase is invalid; relayed
  gos from other agents still do not count (#909).

---

## Tiers

Detection is not a tier. Fred runs `os-patch-check.sh --target community` weekly (read-only,
rootbeer) and reports only when a newer dated release has Important or Critical advisories,
or when the probe is `RELEASE_UPDATE=unknown`. `yes` with both counts at 0 stays quiet.
`-` is unknown, not zero. Applying is a separate H1 or H2 window.

| Tier | What | Cadence | Human gate | Snapshot | pg_dump | Who executes |
|------|------|---------|------------|----------|---------|--------------|
| **H1** | Dated release that has Important or Critical advisories (`dnf upgrade --releasever=<dated release>`, the 2026-11-02 practice). Plain `dnf update` is a no-op on the locked repo. | When the weekly check reports | **Marc go** | Yes (before apply) | No | Edgar (rootbeer-local) |
| **H2** | Quarterly dated release (`dnf upgrade --releasever=<dated>`) + reboot, including weeks the check stayed quiet | Quarterly Jan / Apr / Jul / Oct with major-upgrades walk | **Marc go** | Yes | Yes (on rootbeer) | Edgar (rootbeer-local) |
| **H3** | Major OS / new instance (blue/green) | Ad hoc; **plan by 2028** (AL2023 EOL 2029-06-30) | **Marc go**; Edgar executes; Christophe posture | Via new instance path | Yes (restore into new host) | Edgar (+ Christophe posture) |

AL2023 support notes: quarterly minors until **2027-06-30**; EOL **2029-06-30** (endoflife.date
product `amazon-linux`, cycle `2023`). Register entry:
[`major-upgrades/registry.yaml`](../major-upgrades/registry.yaml) id `amazon-linux-community`.

---

## Signals

Read-only probe (rootbeer only):

```bash
./scripts/lightsail/os-patch-check.sh --target community
```

Reports (no mutations):

- `/etc/system-release` and locked `releasever`
- `dnf check-release-update`, parsed into installed vs latest dated release and how many
  releases behind (no newer release is a clean `RELEASE_UPDATE=no`, not an error)
- cumulative advisories **toward that latest release** (`dnf --releasever=<latest> updateinfo summary`
  and `updateinfo list` for Critical and Important, one `--sec-severity` per call). The locked
  repo is immutable, so updateinfo without `--releasever` stays empty while newer releases exist.
- `needs-restarting -r` (exit **1** = reboot required; exit **0** = no reboot)
- `uname -r`
- `docker ps` (stack still up)
- one decision line, exit status still 0 when the probe finishes:

```text
RELEASE_UPDATE=yes|no|unknown INSTALLED=<ver|-> LATEST=<ver|-> BEHIND=<n|-> CRITICAL=<n|-> IMPORTANT=<n|->
```

**Weekly report (Fred):** report when `RELEASE_UPDATE=yes` and `CRITICAL` or `IMPORTANT` is
greater than 0, and when the line is `unknown` or `yes` with `-` counts (failed probe — not
all-clear). Stay quiet on `no`, and on `yes` with both counts at 0. If the Important/Critical
list names **kernel**, **openssh**, **openssl**, or **glibc**, say so in the report so the H1
window can be pulled forward. The check does not apply anything.

**Before every H1/H2 apply window (Deploy / Edgar, rootbeer):** run a read-only package list
against the **target** dated release, in addition to `os-patch-check.sh`. A weekly brief that
only quotes advisory counts once omitted kernel and openssl from the narrative:

```bash
ssh ezkey-online 'sudo dnf --releasever=2023.x.YYYYMMDD check-update'
# exit 100 = updates available (expected); exit 0 = none; other = probe failure
```

Record whether **kernel**, **openssl** / `openssl-libs`, **glibc**, and **openssh** appear.
Never `dnf upgrade` from this pre-check. Never use `releasever=latest`.

Live ledger fields: [`docs/lightsail/community/DEPLOYED.md`](../../../../docs/lightsail/community/DEPLOYED.md)
§ *Host OS*. Campaign notes: [`campaigns/`](campaigns/).

---

## H1 — dated release with Important or Critical advisories

Apply is not the weekly check. Fred's check only reports. Deploy / Edgar runs this window
from **rootbeer** after Marc go. Cold agents: follow § *H1 cold-start checklist* exactly;
cloud agents document and open the ledger PR only (no SSH).

### Rootbeer execution

- Windows workstation; run every script from the **repo root via Git Bash** (not PowerShell
  `bash`, not WSL).
- AWS CLI profile `ezkey-lightsail`, region `ca-central-1`, SSH Host alias `ezkey-online`
  (from the operator SSH config). Instance name for Lightsail APIs: `ezkey-online`.
- Never print `.env`, PEMs, Origin CA material, AWS keys, or the origin / static IP into chat,
  commits, or campaign notes.

**Rootbeer / Git Bash pitfalls (observed 2026-12-22):**

- **Timezone for snapshot names.** `TZ=America/Toronto date` falls back to **GMT** on
  Rootbeer Git Bash when `/usr/share/zoneinfo/America/Toronto` is missing (would have
  named a snapshot `…-1301` instead of `…-0801`). Prefer plain `date` when Rootbeer's
  system clock is already Toronto time; verify with `date '+%Y-%m-%d %H:%M:%S %Z'`.
- **LF `.sh` via Git Bash.** Write helper scripts with LF line endings and run them under
  Git Bash. Avoid PowerShell one-liners that re-quote arguments (e.g. `uname '-r'`) or
  introduce CRLF.

### Go semantics (H1)

- **Window go:** Marc's **explicit** go, written by Marc in the **executing** agent's own
  thread (the Deploy function that will run SSH / `dnf` / reboot), covers **this H1 window
  only**: pre-checks after go, snapshot create, `dnf upgrade --releasever=<target>`, reboot
  when required, and post-reboot verification. The plan presented **before** that go must
  name the target `releasever` and any sensitive packages in the upgrade set (see flag
  below). Record a **verbatim quote + timestamp** (America/Toronto) of that go in the
  campaign note.
- **Helper brief (Marc-approved 2026-12-14):** if Deploy holds Marc's go and briefs a
  rootbeer helper to execute, paste Marc's go **verbatim with its timestamp** into the
  helper brief; the helper copies that quote into the campaign note. Paraphrase is
  invalid. Relayed gos from other agents still **do not** count.
- **Own go required (not covered by the window go):** snapshot deletion / rotation; rollback
  (new instance from snapshot + static IP `ezkey-online-community` move); **registry merge**
  = merge of the docs PR that lands `DEPLOYED.md` Host OS + the campaign note
  (`major-upgrades/registry.yaml` is not an H1 step).

### Sensitive-package flag (not a hard stop)

If `dnf --releasever=<target> check-update` lists **glibc**, **systemd**, **openssl** /
`openssl-libs`, **openssh**, **containerd**, **runc**, or **docker** / `docker-ce`, **name
them explicitly in the plan** presented before the go. They do **not** block apply once the
go is given knowing that set (Marc-approved 2026-12-14). A count-only brief that omits them
is incomplete — fix the plan, then seek the go.

### STOP conditions (do not create snapshot / do not upgrade yet)

Hard stops — return with evidence; do not apply:

| Stop when | Why |
|-----------|-----|
| Root disk tight: `df -h /` shows **Use% ≥ 85** or **Avail < 2G** (Marc-approved 2026-12-14) | Upgrade + new kernel can fill the volume |
| Any **long-running** `ezkey-exp-*` container not `Up` / not `(healthy)` (except `caddy`, which has no healthcheck) | Do not reboot an already-broken stack |
| Restart policy on app containers is not `unless-stopped` | Post-reboot recovery assumption fails |
| `LATEST` / target `releasever` does not match the go (unexpected or older than installed) | Wrong pin |
| `RELEASE_UPDATE=unknown` or probe failure | Fix the probe first |

**One-shot containers are not a STOP.** `ezkey-exp-db-grants` and `ezkey-exp-migration`
(`restart=no`) stay `Exited (0)` after a successful run and after reboot. Pre-check with
`docker ps` (no `-a`), or ignore those two names when using `docker ps -a`. A cold agent
that treats every `Exited (0)` as a hard stop false-stops a healthy host.

### H1 cold-start checklist

Replace `TARGET` with the dated release from the signal (example shape `2023.12.YYYYMMDD`).
Times are America/Toronto (ET). There is **no** `u1-upgrade.sh`.

**0. Pre-go signal (Fred or Deploy, read-only)**

```bash
./scripts/lightsail/os-patch-check.sh --target community
# Need RELEASE_UPDATE=yes and CRITICAL>0 or IMPORTANT>0; copy the line into the campaign note
ssh ezkey-online "sudo dnf --releasever=TARGET check-update"
# exit 100 = updates available (expected); exit 0 = none; other = probe failure — never upgrade from this
# In the plan for Marc's go: name TARGET and any sensitive-package flags (glibc, systemd, openssl, openssh, containerd, runc, docker)
```

**1. Marc go** — obtain and quote per § *Go semantics*. Confirm `TARGET` (and any sensitive
packages) were named in the plan the go answered.

**2. Pre-apply host posture (after go, before snapshot)**

```bash
ssh ezkey-online 'df -h /; echo ---; docker ps --format "table {{.Names}}\t{{.Status}}\t{{.Image}}"; echo ---; docker ps -aq | xargs -r docker inspect --format "{{.Name}} restart={{.HostConfig.RestartPolicy.Name}}"'
# Optional: docker ps -a to confirm one-shots Exited (0) — do not STOP on them
```

Apply STOP table (hard stops only; long-running containers, not one-shots). Record
`uname -r`, `df -h /`, and `gitShortSha` before change:

```bash
ssh ezkey-online 'uname -r'
curl -sS https://admin-api.ezkey.online/api/v1/public/instance-info
# note gitShortSha — must be unchanged after H1
```

**3. Snapshot (create + wait until `available`)**

Same AWS pattern as [`g1-snapshot.sh`](../../../../scripts/lightsail/window/g1-snapshot.sh), but
name `pre-al-<target>-YYYYMMDD-HHMM` (ET), not a git SHA.

```bash
PROFILE=ezkey-lightsail
REGION=ca-central-1
INSTANCE=ezkey-online
# Prefer plain `date` on Rootbeer when the system clock is already Toronto (see pitfalls)
date '+%Y-%m-%d %H:%M:%S %Z'   # verify local zone before naming
TS=$(date +%Y%m%d-%H%M)
N="pre-al-TARGET-${TS}"
aws --profile "$PROFILE" --region "$REGION" lightsail create-instance-snapshot \
  --instance-name "$INSTANCE" --instance-snapshot-name "$N" \
  --query 'operations[0].[resourceName,status]' --output text
for _ in $(seq 1 40); do
  st=$(aws --profile "$PROFILE" --region "$REGION" lightsail get-instance-snapshot \
    --instance-snapshot-name "$N" --query 'instanceSnapshot.state' --output text)
  echo "snapshot $N state=$st"
  [ "$st" = available ] && break
  [ "$st" = error ] && exit 1
  sleep 15
done
# require state=available before continuing
```

**4. Apply (never `latest`, never plain `dnf update`)**

`--releasever=TARGET` is a **cumulative direct jump** to that dated release (may skip several
intermediate releases in one step when `BEHIND>1`). Still never use floating `latest`.

```bash
ssh ezkey-online 'sudo dnf upgrade -y --releasever=TARGET'
```

**5. Reboot** when `needs-restarting -r` exits 1, or the upgrade installed a new kernel /
glibc — under the **same** window go. Do not leave a new kernel on the old userspace.

`ssh ezkey-online 'sudo reboot'` may exit **0** (not 255) while the SSH session stays alive
for ~8 s. Poll for SSH **drop** first, then for SSH **return**:

```bash
T_REBOOT=$(date +%s)
ssh ezkey-online 'sudo reboot' || true
# wait until SSH is down (drop), then until it answers again
until ! ssh -o ConnectTimeout=3 -o BatchMode=yes ezkey-online 'true' 2>/dev/null; do sleep 2; done
until ssh -o ConnectTimeout=5 ezkey-online 'echo up'; do sleep 5; done
```

If the host stayed up and no reboot was required, restart the Docker stack so processes pick
up upgraded libraries (`unless-stopped` containers).

**6. Post-reboot wait gate (before smoke)**

Record **two** outage clocks from `T_REBOOT`:

| Clock | Meaning | Typical |
|-------|---------|---------|
| **API 200** | `instance-info` (or admin-api) returns HTTP 200 | often earlier |
| **All containers healthy** | every long-running `ezkey-exp-*` with a healthcheck is `healthy`; `caddy` is `Up` | can lag API 200 by ~15–20 s |

Expected reboot outage **~1m30s–3m15s** (history: 3m11s, 1m53s, 1m55s, 1m36s, 1m45s;
2026-12-22: **1m42s** API 200 / **2m00s** all healthy). demo-login `/healthz` or
`instance-info` 200 alone is **not** enough to run public smoke.

```bash
# Poll until every long-running ezkey-exp-* with a healthcheck is healthy
# (caddy has none — Up is enough). Ignore Exited (0) one-shots.
ssh ezkey-online 'docker ps --format "{{.Names}} {{.Status}}" | sort'
until code=$(curl -sS -o /dev/null -w "%{http_code}" \
  https://admin-api.ezkey.online/api/v1/public/instance-info); \
  [ "$code" = "200" ]; do echo "instance-info=$code"; sleep 5; done
# keep polling docker until healthy — do not sm-public yet on API 200 alone
```

**Only then** (all long-running containers healthy):

```bash
./scripts/lightsail/window/sm-public.sh
# expect: 401 403 401 200 200 200
./scripts/lightsail/os-patch-check.sh --target community
# expect: RELEASE_UPDATE=no … BEHIND=0 CRITICAL=0 IMPORTANT=0
ssh ezkey-online 'uname -r; df -h /'
curl -sS https://admin-api.ezkey.online/api/v1/public/instance-info
# gitShortSha must match the pre-H1 value
```

Optional hygiene (app-upgrade m6, never `cat` secrets):
[`docs/OPERATIONAL.md`](../../../../docs/OPERATIONAL.md) § *Post-upgrade checks (m6)*.

**7. Registry (docs PR) — after success**

"Registry merge" means merge of the **docs PR** that lands the Host OS ledger + campaign note
(Marc-approved 2026-12-14). Not `major-upgrades/registry.yaml`.

1. Update [`DEPLOYED.md`](../../../../docs/lightsail/community/DEPLOYED.md) Host OS row:
   `releasever`, kernel, Last H1 date (keep prior dates), last pre-intervention snapshot,
   dated note line, and **snapshots kept** list.
2. Sync the kept list with live AWS (do not invent names from memory):

```bash
aws --profile ezkey-lightsail --region ca-central-1 lightsail get-instance-snapshots \
  --query 'instanceSnapshots[?fromInstanceName==`ezkey-online`].[name,createdAt,state]' \
  --output table
```

3. Fill a campaign note from [`campaigns/TEMPLATE.md`](campaigns/TEMPLATE.md).
4. Open the docs PR; **merge** is a separate go (not covered by the window go).
5. Snapshot **rotation / deletion** is a separate go (propose; do not delete in the apply
   window).

---

## H2 — quarterly dated release (+ reboot)

Same apply command as H1 (`dnf upgrade --releasever=<dated release>`). This window is the
quarterly walk, including when the weekly check stayed quiet (no Important/Critical).
Edgar executes after Marc go. pg_dump stays on H2/H3 only.

### Pre

1. Signal script + confirm the dated `releasever` from `dnf check-release-update` (never `latest`).
2. Read-only `dnf --releasever=<target> check-update` (see § Signals).
3. **Marc go** (quarterly walk or out-of-band).
4. Lightsail instance snapshot (`pre-al-<target>-YYYYMMDD-HHMM`).
5. **pg_dump** of community Postgres to rootbeer (tunnel via `ezkey-online-db` / LocalForward
   `127.0.0.1:6432` — see community-host SSH aliases). Store under an operator-local path
   outside the repo; never commit dumps.

### Apply

```bash
# Example — pin the exact releasever string from check-release-update:
ssh ezkey-online 'sudo dnf upgrade -y --releasever=2023.x.YYYYMMDD'
# Marc go already obtained → reboot
ssh ezkey-online 'sudo reboot'
```

### Post

Same as H1 post-checks after the host returns (SSH, Docker `unless-stopped` services, m6,
public smoke). Update `DEPLOYED.md` + campaign note. Snapshot **deletion / rotation** follows
the lineage retention rule (keep latest pre-intervention of each lineage plus previous
known-good app snapshot); propose a delete list, but **do not delete** without a separate
owner go.

---

## H3 — major / new instance (blue/green)

Ad hoc. **Plan by 2028** before AL2023 EOL (2029-06-30).

Outline (Edgar executes after Marc go; Christophe posture):

1. `pg_dump` on rootbeer (source of truth for DB move).
2. `./scripts/lightsail/create-instance.sh` (new name) → ports (Cloudflare 443 posture) →
   `./scripts/lightsail/bootstrap-host.sh --target …` (or explicit host).
3. Origin CA / `.env` / image export / restore dump — **not** `--clean-start` against the
   live community DB name without wipe confirm; commission the **new** instance only.
4. Move static IP `ezkey-online-community` to the new instance; update Cloudflare **A** records
   and SSH `HostName` immediately (see community-host § Deploy pitfalls).
5. Decommission old instance only after smoke + Marc confirmation. Never release the static IP.

---

## Rollback

| Asset | Use when | How |
|-------|----------|-----|
| **Lightsail instance snapshot** | H1/H2 OS change leaves the VM unusable | Create a **new** instance from the snapshot (Lightsail console / API), re-attach static IP `ezkey-online-community`, fix DNS/SSH HostName, verify firewall (Cloudflare 443). Snapshot restore is not an in-place undo on the same instance name. |
| **pg_dump (H2/H3)** | DB corruption or failed H3 cutover | Restore dump into Postgres on the replacement host; never commit dump files. |

Fail-closed on unknown host health: do not delete the latest pre-intervention snapshot until
the replacement path is verified.

---

## Explicit non-goals

- **dnf-automatic** / unattended-upgrades on the community host
- Cloud-agent SSH or AWS mutation of the live host
- Changing app Compose / Caddy / image export in this lane (separate deploy path)
- Enabling Lightsail **automatic** snapshots (manual pre-intervention snapshots only, for now)
- IAM Resource ARN scoping (Christophe follow-up tracked on #909)

---

## Related

- Runbook pointer: [`docs/lightsail/community-host.md`](../../../../docs/lightsail/community-host.md) § Host OS hygiene
- Live ledger: [`docs/lightsail/community/DEPLOYED.md`](../../../../docs/lightsail/community/DEPLOYED.md)
- App-upgrade m6 (optional after H1): [`docs/OPERATIONAL.md`](../../../../docs/OPERATIONAL.md) § Post-upgrade checks (m6)
- App kept-DB windows (not H1): [`docs/lightsail/community/UPGRADE-PLAYBOOK.md`](../../../../docs/lightsail/community/UPGRADE-PLAYBOOK.md)
- Signal: [`scripts/lightsail/os-patch-check.sh`](../../../../scripts/lightsail/os-patch-check.sh)
- Public smoke: [`scripts/lightsail/window/sm-public.sh`](../../../../scripts/lightsail/window/sm-public.sh)
- App-window snapshot helper (SHA names): [`scripts/lightsail/window/g1-snapshot.sh`](../../../../scripts/lightsail/window/g1-snapshot.sh)
- Cadence index: [`../README.md`](../README.md)
- Platform register (H3 / EOL; not an H1 step): [`../major-upgrades/registry.yaml`](../major-upgrades/registry.yaml)
- Issue: [#909](https://github.com/mgagp/ezkey/issues/909)
