# Quality gate — on-demand full-suite gate

Keyword: **`quality-gate`**

Cloud-agent gate between merge batches. Exit **0** GO · **1** NO-GO · **2** usage ·
**3** GO with reservations · **4** INCONCLUSIVE (HA invalid or skipped phases).
Artifacts under `logs/quality-gate/<UTC>-<shortsha>/` (gitignored; `QUALITY_GATE_OUTPUT_DIR`
overrides the parent, which the HA helper tests use so they leave nothing in the repo, #757).

**Not** a CI gate. A phase that can show GREEN wrongly is worse than no gate.
Requires **Bash >= 4** (associative arrays / `declare -A`). On macOS install Homebrew
bash (`brew install bash`) and launch via `#!/usr/bin/env bash` or `bash` from PATH —
not `/bin/bash` (system Bash is 3.2). Cloud agent tooling (Linux, Git Bash, Homebrew
bash on macOS).

## Command

```bash
./scripts/quality-gate.sh
./scripts/quality-gate.sh --churn-minutes 5
./scripts/quality-gate-ha.test.sh   # fake-docker HA helpers
node scripts/lib/quality-gate-secrets.test.mjs
```

### Exit-code table

| Code | Meaning |
| --- | --- |
| **0** | GO — all phases ran; no RED; no AMBER; HA valid |
| **1** | NO-GO — any RED check/phase |
| **2** | Bad args / usage (also Bash older than 4) |
| **3** | GO with reservations — AMBER only (HA valid; no skipped phases) |
| **4** | INCONCLUSIVE — HA invalid and/or any `--skip` phase (never GO) |

A skipped phase (`--skip` / `--no-clean-start`) makes the overall verdict at least
`INCONCLUSIVE: skipped phase(s)` and exit **4**, even when remaining phases are GREEN.
Inherited `QUALITY_GATE_LOG_SINCE` / `UNTIL` and `DOCKER_LOGS_SINCE` / `UNTIL` are **unset**
at gate start so a full run cannot silently inherit a narrowed docker-log window.

ShedLock kill proof uses `State.Status=exited` first, else a docker `die` event. Both paths
require exit code **137** inside the elective window (`FinishedAt` / event time at or after
`ELECTIVE_STARTED_AT`, second precision) and the elective `Crashing container:` name (optional
for `State.Status=exited` when the log names none; required for `die`) (#757). Searching from
`GATE_STARTED_AT` is wrong: preflight `stop_stacks` emits `die` for admin-api replicas.

## Sequence

1. **Preflight** — stop stacks; `docker info` MemTotal vs gate memory budget.
2. **Unit tests** — `./scripts/build.sh` with stack down (`MAVEN_OPTS=-Xmx1024m`).
3. **Clean-start** — HA + JavaMelody + gate memory overlay
   ([`docker/docker-compose.ha.quality-gate.yml`](../../../../docker/docker-compose.ha.quality-gate.yml)).
   Do not pass `--prod-safe` here: Mac gate on `10788444` (2026-10-29) showed rate limits ON for the whole functional suite (71× HTTP 429 / AdminRateLimitFilter). `Refs #915`.
4. **Post-clean health** → **c1-rate-limit** (#912: test-only `ezkey-tests/gate-c1` overlay enables Auth API respond limits with low thresholds while AdminRateLimitFilter stays OFF; restores limits-off before functional) → **functional** → **elective** → **docker-start restore** →
   **Playwright** (Orval `generate:api` first — gitignored client must not go stale; #915) →
   **churn** → **health** → **OOM check** (whole-run window). `Refs #912`.

Fail-fast on RED for preflight, unit-tests, or clean-start.

After elective, `ShedLockDistributedTest` may `docker kill` an admin-api replica. The gate
tolerates that kill only during restore (`tolerating=`), then `docker start` + wait healthy —
**not** `compose up -d`. A later restart of the restored replica is **HA invalid** (C1-bis).
Docker `oom` events / `ExitOnOutOfMemoryError` log lines → RED; failed `docker events` →
UNKNOWN/AMBER (never silent "no OOM").

## #747 / #748 / #750 / #757

| Issue | Gate behaviour |
| --- | --- |
| [#747](https://github.com/mgagp/ezkey/issues/747) | **Compose retry removed** (2026-11-29): a failed HA clean start is plain RED, no AMBER path, no allowlist entry. Reason: the keyset race is fixed in the product (`initializeKeysetSync` own transaction, then `ON CONFLICT (key_id) DO NOTHING` per ADR-0020 so no 23505 is even logged; `KeyRotationServiceConcurrentSyncPostgresTest`), and consecutive cloud `clean-start.sh --ha --with-java-melody` runs showed no restart and no `ezkey_encryption_key_pkey` line (evidence in the closing PR). Docker-log matching keeps `grep -F … >/dev/null` **without** `-q` (pipefail / SIGPIPE, Patrick B1). Phase timing: portable `now_ms`. CI: dedicated `quality-gate` job runs `quality-gate-ha.test.sh`. |
| [#915](https://github.com/mgagp/ezkey/issues/915) | Lot 1 (scripts): `rewrite_last_phase` uses POSIX `sed '$d'` (not `head -n -1`); `parse_surefire_counts` skips `Time elapsed` class lines so module totals are not double-counted (display-only); (the `#747` compose resume and its `timeout` / `gtimeout` resolver went with the retry, #747). Defect 3: `--no-clean-start` reuses the running stack (preflight does **not** `docker compose down -v`) and also skips `unit-tests` (stack-up RAM headroom); exit stays **4**. Defect 6: Playwright runs `npm run generate:api` first (fail-closed RED if Orval regen fails — never stale client). Before `generate:api`, if `ezkey-admin-ui/node_modules` (or `.bin/orval`) is missing — typical fresh worktree — run `npm ci` first (RED + no UI tests if `npm ci` fails). Playwright smoke screenshots use `EZKEY_PLAYWRIGHT_ARTIFACTS_DIR` (gate sets it to the run's `playwright-results/`) or `EZKEY_BROWSER_TEST_RESULTS_DIR`, else `testInfo.outputPath` — never hardcode `/opt/cursor/artifacts` (ENOENT on macOS hosts without that dir). |
| [#757](https://github.com/mgagp/ezkey/issues/757) | Follow-ups of #746: secrets scanner catches a credential keyword followed by `=` behind a key name longer than the 80-char stem bound (no leading `\b`, still linear), has a named `aws-access-key-id` rule (`AKIA` / `ASIA` + 16), and its timing test covers `aaaa…=`, a run of `=` and a giant JSON line. ShedLock `State.Status=exited` proof aligned with the `die` path (137 + window). `ShedLockTestHelperMappingTest` runs in the CI `backend` job (stack-free). The fake `docker` honours `--filter event=`. Node for the gate's JS tests is pinned by `.nvmrc` in the `quality-gate` job. Real drift comparison against `baselineLocked` **deferred** (item 6). |
| [#748](https://github.com/mgagp/ezkey/issues/748) | Auth security false pass (sticky RestAssured → crypto). Fixed in product tests. |
| [#750](https://github.com/mgagp/ezkey/issues/750) | Bootstrap proof/challenge/QR **emitted during clean-start only** (`kind=secret-channel`). Still valid when scanned later; emission outside clean-start stays RED. |
| [#751](https://github.com/mgagp/ezkey/issues/751) | Recovery codes / login challenges no longer logged. |
| [#752](https://github.com/mgagp/ezkey/issues/752) / [#753](https://github.com/mgagp/ezkey/issues/753) | Fixed on main (`93445ba2` / #754). Run 7 (`65db9d72`) shows **zero** #752/#753 signatures. Residual secrets RED is scanner/product FP (tenant names as opaque-token; demo `applyApiKey=` key name). Run notes on PR #746 comments. |

## Config

| Path | Role |
| --- | --- |
| [`config/quality-gate/thresholds.json`](../../../../config/quality-gate/thresholds.json) | Baseline locked (`baselineLocked: true`) from run 8 tip `79679907`. **Declarative only** — nothing reads the flag yet (no drift comparison; deferred as a feature, #757 item 6). |
| [`config/quality-gate/log-allowlist.txt`](../../../../config/quality-gate/log-allowlist.txt) | Emission-time allowlist; unknown phases and `^.*` rejected; `requires=` rejected since #747 removed its only use. |

Shared redaction: [`scripts/lib/quality-gate-secrets.mjs`](../../../../scripts/lib/quality-gate-secrets.mjs). Monthly partition names (`ezkey_auth_attempt_YYYY_MM`, `ezkey_audit_log_YYYY_MM`) are not opaque tokens, and the Playwright colleague username (`e2e-1313-<millis>-b`, 24 chars) plus reissue glue `pending admin ` stay AMBER. The 2026-11-19 weekly NO-GO on `4923823e` was those shapes scored RED (PR #1413).

Scope of the container scan: `docker ps -a` names containing `ezkey`, minus host Jenkins (`ezkey-jenkins`) and throwaway Playwright containers (`*-e2e`). Their months-old logs tripped the opaque-token pattern on init-script file names, and an exited `-e2e` leftover counted as an unhealthy service (the 2026-12-18 evening NO-GO on `63b5997a7`; the run directory reads 20261219 in UTC). The skipped names are printed on stderr.
Weekly NO-GO 2026-11-25 on `2ecb3776` (PR #1534) added two guardrails: `Pending administrator activated:` usernames stay AMBER, and JavaMelody `integration-api` cancel 409 races from #1448 are capped at 15/16 hits (over-cap stays RED).
Weekly NO-GO 2026-12-16 on `2db47fd1` (PR #1890): a test-username-shaped value in the parenthesized ` (username)` suffix of `Enrollment <id> ('<name> (<username>)') …revoked…` from `EnrollmentRevocationService` scores AMBER `opaque-username`; any other shape, place, or logger stays RED. Reason: security review called the weekly hit a false positive (display-name uniqueness suffix, not a credential). #1894.
Per-route latency bands (`javamelody.httpRouteBands`, #1603): the long polls (`/auth-attempts/*/wait`, admin `passwordless-wait`) are scored on max only (RED at 140 s, a wait outliving the 120 s TTL), and admin `login` / `passwordless-cancel` on a dedicated mean (AMBER 400 ms, RED 1000 ms) above their 250 ms floor. Those rows leave `topHttpMeanMs` / `topHttpMaxMs`, which keep their values for every other route; `httpErrorPct` still scores them.
JavaMelody names a row `path METHOD` with digits and UUIDs as `$` (`/api/v$/admin/auth/passwordless-wait POST`); route bands and the #1448 cap are written `METHOD path` and match the row once it is normalized (method first, `v$` also read as `v1`). Before that, no band and not the cap ever matched a real row (#1603, Security review); `quality-gate-ha.test.sh` sections 14–15 use the real names. The #1448 cap names `integration-api`: admin-api serves `POST /api/v1/auth-attempts/{id}/cancel` too, and its errors are scored (#1603).
Post-clean `sqlMean`/`sqlMax` skip statements below `minHits` (2) and partition/DDL text (`create_monthly_partition`, leading DDL), so one cold enrollment insert or startup partition create does not fail the band while a repeated slow query still does, and Playwright reuses an ambient Vite already listening on `:5173` instead of starting a second dev server that Vite 8.4's project lock rejects (0 tests on the 2026-12-03 gate). Hygiene pass. #1644.
`containers.postgresDeadlock` (`thresholds.json`, amber 1 / red 1) counts `deadlock detected` and `40P01` in PostgreSQL container logs. It does not use the JavaMelody SQL bands, so the one-shot SQL relief in #1645 cannot hide a partition deadlock, and an allowlisted ERROR signature does not clear it (#1656).
Single-hit SQL (hits below `minHits`), except partition and leading DDL, is scored on `sqlSingleHit` (AMBER 500 ms, RED 2000 ms) so the 937 ms cold enrollment insert stays AMBER instead of silent green, and `containers.postgresLockWait` (amber 1 / red 1) counts `lock timeout`, `55P03`, and `still waiting for ... Lock` separately from `40P01`. The gate Postgres overlay sets `log_lock_waits=on` (waits that outlive `deadlock_timeout`, default 1 s); product compose does not. Hygiene pass. #1645 follow-up.
HA helpers: [`scripts/lib/quality-gate-ha.sh`](../../../../scripts/lib/quality-gate-ha.sh).
Run notes for #746 live on the PR comment (not in-tree).

## Related

- Scripts: [`quality-gate.sh`](../../../../scripts/quality-gate.sh),
  [`stack-health-check.sh`](../../../../scripts/stack-health-check.sh)
