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
- **Snapshot retention** — keep the latest pre-intervention snapshot; delete older ones to
  bound Lightsail snapshot cost and operator clutter (#909).
- **CreateInstanceSnapshot exercised** — first H1 runs validated create; IAM Resource ARN
  scoping remains a Christophe follow-up (#909).
- **pg_dump before H2 and H3 only** — logical DB backup on rootbeer complements the disk
  snapshot when reboot or host move can leave Postgres mid-flight; H1 security patches do not
  require it (#909).
- **AL2023 deterministic upgrades** — `dnf check-release-update`, then
  `dnf upgrade --releasever=2023.x.YYYYMMDD` (never `latest`) so the host does not float.
  Plain `dnf update` stays on the locked repo and is a no-op for fixes that shipped in a
  newer release (the 2026-11-02 H1 practice; #909).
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
- **H1 post-reboot wait (2026-12-14)** — do not run `sm-public.sh` until `ezkey-exp-*`
  healthchecks are healthy (or admin-api leaves 502); early smoke is a false failure while
  Spring is still starting (~1m30–2m API outage is expected) (#909).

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

### Go semantics (H1)

- **Window go:** Marc's **explicit** go, written by Marc in the **executing** agent's own
  thread (the Deploy function that will run SSH / `dnf` / reboot), covers **this H1 window
  only**: pre-checks after go, snapshot create, `dnf upgrade --releasever=<target>`, reboot
  when required, and post-reboot verification. Record a **verbatim quote + timestamp**
  (America/Toronto) of that go in the campaign note.
- **Helper brief:** if Deploy holds Marc's go and briefs a rootbeer helper to execute, the
  brief must paste Marc's go **verbatim with timestamp** from Deploy's thread; the helper
  copies that quote into the campaign note. A paraphrase ("Marc approved") is not a go.
  Relayed gos from other agents still **do not** count — only Marc's words in the go-holder
  thread, attested by verbatim quote.
- **Own go required (not covered by the window go):** snapshot deletion / rotation; rollback
  (new instance from snapshot + static IP `ezkey-online-community` move); merge of the docs
  PR that updates `DEPLOYED.md` + the campaign note.

### STOP conditions (deliberate decision — do not apply yet)

Stop and return to Marc with the evidence. Do **not** create the snapshot or run `dnf upgrade`
on a count-only or incomplete brief:

| Stop when | Why |
|-----------|-----|
| `dnf --releasever=<target> check-update` lists **glibc**, **systemd**, **openssl** / `openssl-libs`, **openssh**, **containerd**, **runc**, or **docker** / `docker-ce`, **and** Marc's go did not see that package list (or only saw advisory counts) | Base-system / runtime churn needs a package-set-aware go |
| Root disk tight: `df -h /` shows **Use% ≥ 85** or **Avail < 2G** | Upgrade + new kernel can fill the volume |
| Any `ezkey-exp-*` container not `Up` / not `(healthy)` (except `caddy`, which has no healthcheck) | Do not reboot an already-broken stack |
| Restart policy on app containers is not `unless-stopped` | Post-reboot recovery assumption fails |
| `LATEST` / target `releasever` does not match the go (unexpected or older than installed) | Wrong pin |
| `RELEASE_UPDATE=unknown` or probe failure | Fix the probe first |

If Marc's go already replied to the full `check-update` (or an equivalent package list) that
includes those names, the window go covers them — proceed. Kernel + `system-release` / repo
metapackages alone are normal H1. When in doubt, stop.

### H1 cold-start checklist

Replace `TARGET` with the dated release from the signal (example shape `2023.12.YYYYMMDD`).
Times are America/Toronto (ET). There is **no** `u1-upgrade.sh`.

**0. Pre-go signal (Fred or Deploy, read-only)**

```bash
./scripts/lightsail/os-patch-check.sh --target community
# Need RELEASE_UPDATE=yes and CRITICAL>0 or IMPORTANT>0; copy the line into the campaign note
ssh ezkey-online "sudo dnf --releasever=TARGET check-update"
# exit 100 = updates available (expected); exit 0 = none; other = probe failure — never upgrade from this
```

**1. Marc go** — obtain and quote per § *Go semantics*. Confirm `TARGET` is named.

**2. Pre-apply host posture (after go, before snapshot)**

```bash
ssh ezkey-online 'df -h /; echo ---; docker ps -a --format "table {{.Names}}\t{{.Status}}\t{{.Image}}"; echo ---; docker ps -aq | xargs -r docker inspect --format "{{.Name}} restart={{.HostConfig.RestartPolicy.Name}}"'
```

Apply STOP table. Record `uname -r` and `gitShortSha` before change:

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
TS=$(TZ=America/Toronto date +%Y%m%d-%H%M)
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

```bash
ssh ezkey-online 'sudo dnf upgrade -y --releasever=TARGET'
```

**5. Reboot** when `needs-restarting -r` exits 1, or the upgrade installed a new kernel /
glibc — under the **same** window go. Do not leave a new kernel on the old userspace.

```bash
ssh ezkey-online 'sudo reboot' || true
# wait for SSH (often ~20–40 s)
until ssh -o ConnectTimeout=5 ezkey-online 'echo up'; do sleep 5; done
```

If the host stayed up and no reboot was required, restart the Docker stack so processes pick
up upgraded libraries (`unless-stopped` containers).

**6. Post-reboot wait gate (before smoke)**

Expect **~1 min 30 s – 2 min** of Spring API 502 while containers are `health: starting`
(observed 2026-12-14: ~1 min 45 s). demo-login `/healthz` may return 200 earlier; that is
**not** enough to run public smoke.

```bash
# Poll until every ezkey-exp-* with a healthcheck is healthy (caddy has none — running is enough)
ssh ezkey-online 'docker ps --format "{{.Names}} {{.Status}}" | sort'
# and/or: leave 502
until code=$(curl -sS -o /dev/null -w "%{http_code}" https://admin-api.ezkey.online/); \
  [ "$code" != "502" ]; do echo "admin-api=$code"; sleep 5; done
```

**Only then:**

```bash
./scripts/lightsail/window/sm-public.sh
# expect: 401 403 401 200 200 200
./scripts/lightsail/os-patch-check.sh --target community
# expect: RELEASE_UPDATE=no … BEHIND=0 CRITICAL=0 IMPORTANT=0
ssh ezkey-online 'uname -r'
curl -sS https://admin-api.ezkey.online/api/v1/public/instance-info
# gitShortSha must match the pre-H1 value
```

Optional hygiene (app-upgrade m6, never `cat` secrets):
[`docs/OPERATIONAL.md`](../../../../docs/OPERATIONAL.md) § *Post-upgrade checks (m6)*.

**7. Registry (docs) — after success**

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
4. Open a docs PR; **merge** waits for Marc's separate go.
5. Snapshot **rotation / deletion** waits for Marc's separate go (propose; do not delete in
   the apply window).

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
public smoke). Update `DEPLOYED.md` + campaign note. Rotate snapshots (keep latest pre-H2).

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
