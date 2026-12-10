# Quality-gate recheck — partition deadlock — 2026-12-10

## Metadata

- **Date:** 2026-12-10 (Thursday cloud run; same calendar day as the weekly note, after #1764 and #1771)
- **Cadence:** on-demand recheck for the #1656 deadlock that made the [2026-12-10 weekly](2026-12-10-weekly.md) NO-GO. Not a second weekly slot.
- **Function:** Hygiene pass
- **Keyword:** `quality-gate`
- **Tip under test:** `7eb661d0c900291c902c78d71fbad46900daf985` (`7eb661d0c`). Ancestor of `main` when this note was written (`main` had since moved).
- **Machine:** cloud agent VM, hostname `cursor`, Linux 6.18.67+ x86_64. Docker MemTotal **16003 MiB** (gate budget 11464 MiB, RAM budget OK on every preflight).
- **Commands:**
  - `./scripts/quality-gate-ha.test.sh` (189 pass, 0 fail) once, before the gates
  - `node scripts/lib/quality-gate-secrets.test.mjs` (111 pass, 0 fail) on Node 24.24.0, once, before the gates
  - `./scripts/quality-gate.sh` (default `--churn-minutes 5`) **three** times
  - `EZKEY_PARTITION_DEADLOCK_RUNS=40 mvn -pl ezkey-core -Dtest=PartitionAttachOppositeLockPostgresTest test` (timing probe)
  - `EZKEY_PARTITION_DEADLOCK_RUNS=1500 mvn -pl ezkey-core -Dtest=PartitionAttachOppositeLockPostgresTest test` (stress proof)
- **Why stress N=1500 and not 3000:** the proof method `threeWriters_manyRuns_zeroDeadlocks` has `@Timeout(30 minutes)`. The 40-trial probe took **38.325 s** on that method (0.958 s/trial). 3000 trials at that rate are about **48 min**, so the timeout would abort the method before the assertion. The 1500-trial method then took **1465.486 s** (24m25s, about 0.977 s/trial), which confirms 3000 trials would be about **49 min**. N=1500 is the largest single invocation that finishes inside the timeout with margin. The timeout was left unchanged.
- **N per scenario:** full gate × **3**. Stress `EZKEY_PARTITION_DEADLOCK_RUNS` = **1500** (one invocation) plus a **40**-trial timing probe. `EZKEY_PARTITION_LOCKWAIT_RUNS` was unset, so `twoDdlNodes_seededTrials_zeroLockWaitLines` stayed skipped (Surefire 10 tests, 1 skipped).
- **Concurrency check:** CI, CodeQL, Scorecard, and Maven dependency submission on `7eb661d0` had already completed success. No other quality-gate agent was running. The VM boot script was still starting the local stack; the first gate waited until that script exited 0, then preflight stopped the stacks.
- **Exclusions:** `ezkey-pam` out of scope (the gate does not exercise it). No contact with ezkey.online. No deployment.
- **Env note:** Apache Maven **3.9.11** at `/opt/apache-maven-3.9.11`; Temurin **25.0.5.1**; Node **24.24.0** via nvm (`.nvmrc`). Ambient Vite on `:5173` left running; Playwright reused it (#1644) — 10 passed on every gate.
- **Artifacts (local/gitignored):**
  - `logs/quality-gate/20261210T183846Z-7eb661d0c/`
  - `logs/quality-gate/20261210T190458Z-7eb661d0c/`
  - `logs/quality-gate/20261210T192737Z-7eb661d0c/`

## Verdict

**Series: NO-GO.** Runs 1 and 2 are GO with reservations (exit **3**). Run 3 is NO-GO (exit **1**) on one RED check. HA invalid=false and ShedLock restore=true on every run. No skipped gate phase.

**#1656 reading:** the deadlock is **absent**. `containers.postgresDeadlock` and `containers.postgresLockWait` are GREEN at 0 on both health snapshots of all three gates. PostgreSQL logs for the gates, the 40-trial probe, and the 1500-trial stress have zero `40P01`, zero `deadlock detected`, zero `lock timeout` / `55P03`, zero `57014`, and zero `ERROR` lines. The stress method printed `deadlocks=0 loggedDeadlocks=0` and the class finished BUILD SUCCESS (exit 0).

Suites were green on every gate: unit 2267 / 0 / 0 / 2, c1 1 / 0 / 0 / 0, functional 175 / 0 / 0 / 2, elective 15 / 0 / 0 / 1, Playwright 10 passed. PAM not exercised.

| Run | Exit | Verdict | Duration | Only non-GREEN cause |
| --- | --- | --- | --- | --- |
| Gate 1 | 3 | GO with reservations | 21m10s | AMBER startup SQL/HTTP and final integration SQL. Deadlock checks GREEN. |
| Gate 2 | 3 | GO with reservations | 20m22s | AMBER startup HTTP and final SQL max/mean. Deadlock checks GREEN. |
| Gate 3 | 1 | **NO-GO** | 20m33s | Post-clean `jm.admin-api.sqlMean` **200.5** (red 100). Deadlock checks GREEN. Final health AMBER only. |
| Probe | 0 | pass | method 38.325s | N=40. `deadlocks=0 loggedDeadlocks=0`. |
| Stress | 0 | pass | method 1465.486s | N=1500. `deadlocks=0 loggedDeadlocks=0`. |

## Counts

PostgreSQL log lines are the full `docker logs` of `ezkey-postgres-ha` after each gate, and of the Testcontainers PostgreSQL after each stress invocation. Gate verdicts are post-clean and final.

| Run | N | 40P01 | deadlock detected | postgresDeadlock | postgresLockWait | lock timeout or 55P03 | 57014 | ERROR |
| --- | --- | ---: | ---: | --- | --- | ---: | ---: | ---: |
| Gate 1 | full | 0 | 0 | GREEN 0 / GREEN 0 | GREEN 0 / GREEN 0 | 0 | 0 | 0 |
| Gate 2 | full | 0 | 0 | GREEN 0 / GREEN 0 | GREEN 0 / GREEN 0 | 0 | 0 | 0 |
| Gate 3 | full | 0 | 0 | GREEN 0 / GREEN 0 | GREEN 0 / GREEN 0 | 0 | 0 | 0 |
| Probe | 40 | 0 | 0 | n/a (not a gate) | n/a | 0 | 0 | 0 |
| Stress | 1500 | 0 | 0 | n/a (not a gate) | n/a | 0 | 0 | 0 |
| **Total** |  | **0** | **0** |  |  | **0** | **0** | **0** |

The stress container also logged one init `WARNING` (`no usable system locales`). That line is not an `ERROR` and is not in the table.

## Run 3 `sqlMean` — characterization

RED check: `jm.admin-api.sqlMean` = **200.5** (amber 20 / red 100, `minHits` 2). `jm.admin-api.sqlMax` on the same snapshot is **388** (amber 100 / red 1000), so AMBER, not a second RED.

Full statement (JavaMelody id `sql922c9d6bd5ae9ddb720a966e97d6d97fde515ee5`):

```text
update ezkey_admin set active=?,admin_type=?,created_at=?,created_by_admin_id=?,email=?,enrollment_id=?,first_name=?,integration_id=?,last_login_at=?,last_name=?,lifecycle_status=?,phone_number=?,recovery_codes=?,tenant_id=?,username=?,version=? where admin_id=? and version=?
```

**When:** the post-clean snapshot, which is the health pass immediately after HA clean-start and before c1, functional, elective, Playwright, and churn. On run 3 the clean-start window is `2026-12-10T19:33:14Z`–`19:34:39Z` and post-clean-health is `19:34:39Z`–`19:34:41Z`. The admin-api JavaMelody counter started at `19:33:46Z`. These two executions are startup, not the steady-state workload.

**Why `minHits` does not exclude it.** `topSqlMeanMs.minHits` is 2 (`config/quality-gate/thresholds.json`). A statement seen fewer than 2 times is off `sqlMean` / `sqlMax` and is scored on `sqlSingleHit` (amber 500 / red 2000). That is the #1645 follow-up for the one-hit cold enrollment insert. This update has **2 hits**, so it is on `sqlMean`. #1662 is the separate `postgresLockWait` counter; that counter stayed GREEN.

The two hits are one slow sample and one fast sample (sum and max from the collector; the other hit is sum minus max):

| Snapshot | Hits | Sum (ms) | Max (ms) | Other hit (ms) | Mean (ms) | sqlMean |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| Run 1 post-clean | 2 | 77 | 73 | 4 | 38.5 | AMBER |
| Run 2 post-clean | 2 | 3 | 2 | 1 | 1.5 | GREEN |
| Run 3 post-clean | 2 | 401 | 388 | 13 | 200.5 | **RED** |

A lone 388 ms sample would sit on `sqlSingleHit`. 388 is under that band's amber of 500, so it would be GREEN there. The RED exists because the 13 ms companion moves the pair onto `sqlMean`, whose red threshold is 100.

**Steady state, same statement, final snapshot** (after functional, elective, Playwright, and 5 minutes of churn):

| Snapshot | Hits | Sum (ms) | Max (ms) | Hits added after post-clean | Time added (ms) | Mean of added hits (ms) | Mean of all hits (ms) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Run 1 final | 245 | 148 | 73 | 243 | 71 | 0.29 | 0.60 |
| Run 2 final | 247 | 96 | 3 | 245 | 93 | 0.38 | 0.39 |
| Run 3 final | 245 | 499 | 388 | 243 | 98 | 0.40 | 2.04 |

The max on runs 1 and 3 is still the startup sample. The executions added by the workload are about 0.4 ms. Final `jm.admin-api.sqlMean` is GREEN on every run. Run 3 final stays AMBER on other SQL (`sqlMax` 487 on `insert into ezkey_enrollment`, 220 hits; integration API-key select mean 49.93). No PostgreSQL `ERROR`, `40P01`, or lock-wait line accompanies the 388 ms sample. A wait under `deadlock_timeout` (1 s) is not logged when `log_lock_waits` is on.

## Failures (RED) — dispositions

| Check / phase | Evidence | Proposed disposition |
| --- | --- | --- |
| **`jm.admin-api.sqlMean`** (run 3 post-clean only, value 200.5) | Two startup executions of the versioned `ezkey_admin` update: 388 ms and 13 ms. Same statement is 73 ms + 4 ms on run 1 (AMBER) and 2 ms + 1 ms on run 2 (GREEN). After the workload the added hits average about 0.4 ms. `postgresDeadlock` and `postgresLockWait` stay 0. | **Hygiene** — harness band tuning. Two bootstrap executions are the cold pair the 2-hit floor was meant to keep off `sqlMean`; one cold sample plus one fast sample currently fails closed. **Not** Engineering review of a product slow path: the path is fast once the gate is under load. **Not** Security review. **Not** Android build. No product or harness change in this note. |

## Reservations (AMBER)

Standing bands. Same disposition on every run that shows them: **Accept**.

| Check | Where | Value | Thresholds | Evidence |
| --- | --- | ---: | ---: | --- |
| `jm.admin-api.sqlMean` | run 1 post-clean | 38.5 | amber 20 / red 100 | Same `update ezkey_admin`, 73 ms + 4 ms. Under the red line. |
| `jm.auth-api.httpMean` | post-clean runs 1 / 2 / 3 | 687 / 752 / 700 | amber 200 / red 1000 | One `POST /api/v$/enrollments/verify` during clean-start. |
| `containers.warnSignatures` | post-clean runs 1 / 2 / 3 | 221 / 219 / 222 | amber 200 / red 800 | Under the locked baseline (~248) and under red. |
| `jm.admin-api.sqlMax` | run 3 post-clean | 388 | amber 100 / red 1000 | Max of the startup pair above. |
| `jm.admin-api.sqlMax` | final runs 2 / 3 | 208 / 487 | amber 100 / red 1000 | Run 2: enrollment select, 538 hits, max 208. Run 3: `insert into ezkey_enrollment`, 220 hits, max 487, mean 2.69. |
| `jm.auth-api.sqlMax` | final runs 2 / 3 | 109 / 128 | amber 100 / red 1000 | Enrollment select, thousands of hits, mean under 1 ms. |
| `jm.integration-api.sqlMean` / `sqlMax` | final runs 1 / 2 / 3 | mean 64.53 / 65.32 / 49.93; max 279 / 261 / 282 | mean amber 20 / red 100; max amber 100 / red 1000 | API-key lookup, 99 hits. Cancel route raw err% **93.75** still under the #1448 cap (`httpErrorPct` GREEN). |

## Notes (not RED)

| Item | Detail | Disposition |
| --- | --- | --- |
| #1656 deadlock | Zero across 3 gates, 40 probe trials, and 1500 stress trials | Signal from the 2026-12-10 weekly note is absent on this tip |
| ShedLock restore | Expected kill restored on every gate (run 2: `ezkey-admin-api-1`; runs 1 and 3: `ezkey-admin-api-2`) | Keep |
| Secrets scanner | `containers.secretsInRawLogs` not RED; helper suite 111 pass | Keep |
| Playwright / Vite | Ambient `:5173` reused; 10 passed each gate | Keep (#1644) |
| Source changes | None in the proof. This file is the record | — |

## Repro

```bash
# Maven >= 3.9, JDK 25, Node 24 on PATH
./scripts/quality-gate-ha.test.sh
node scripts/lib/quality-gate-secrets.test.mjs
./scripts/quality-gate.sh
# repeat the gate for a second and third full run
EZKEY_PARTITION_DEADLOCK_RUNS=40 mvn -pl ezkey-core -Dtest=PartitionAttachOppositeLockPostgresTest test
EZKEY_PARTITION_DEADLOCK_RUNS=1500 mvn -pl ezkey-core -Dtest=PartitionAttachOppositeLockPostgresTest test
# inspect: logs/quality-gate/<UTC>-<shortsha>/REPORT.md
#          logs/quality-gate/<UTC>-<shortsha>/health/HEALTH.md
#          logs/quality-gate/<UTC>-<shortsha>/health-post-clean/HEALTH.md
```
