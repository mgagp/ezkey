#!/usr/bin/env bash
# Fake-docker HA helper tests (~Patrick C1-bis / restore / C2).
# Requires Bash >= 4 (associative arrays / declare -A). On macOS: brew install bash,
# then launch via #!/usr/bin/env bash or `bash` from PATH — not /bin/bash (system 3.2).
# Run: ./scripts/quality-gate-ha.test.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
# quality-gate.sh runs below write their run dirs here, not under logs/quality-gate/.
export QUALITY_GATE_OUTPUT_DIR="$TMP/qg-runs"

# Early Bash >= 4 guard (must run before declare -A; parses under Bash 3.2).
# Same check lives in scripts/lib/quality-gate-ha.sh (auto-runs when sourced alone).
# QUALITY_GATE_BASH_MAJOR overrides the detected major for tests only.
_qg_bash_major="${QUALITY_GATE_BASH_MAJOR:-${BASH_VERSINFO[0]}}"
if [ -z "${_qg_bash_major}" ] || [ "${_qg_bash_major}" -lt 4 ]; then
  echo "quality-gate: Bash 4 or newer is required (found ${_qg_bash_major:-unknown})." >&2
  echo "On macOS: brew install bash, then launch via #!/usr/bin/env bash or" >&2
  echo "\`bash\` from PATH — not /bin/bash (system Bash is 3.2)." >&2
  exit 2
fi
unset _qg_bash_major

# --- fake docker ---
mkdir -p "$TMP/bin" "$TMP/state"
cat >"$TMP/bin/docker" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
STATE="${FAKE_DOCKER_STATE:?}"
cmd="${1:-}"; shift || true
case "$cmd" in
  ps)
    # docker ps -a --filter name=ezkey --format '{{.Names}}'
    if [[ "${1:-}" == "-a" ]]; then shift; fi
    while [[ $# -gt 0 ]]; do
      case "$1" in
        --filter) shift 2 ;;
        --format) shift 2 ;;
        *) shift ;;
      esac
    done
    for f in "$STATE"/*.status; do
      [[ -e "$f" ]] || continue
      basename "$f" .status
    done
    ;;
  inspect)
    # docker inspect -f '{{.State.Status}}' NAME, or docker inspect NAME (JSON)
    fmt=""; name=""
    while [[ $# -gt 0 ]]; do
      case "$1" in
        -f) fmt="$2"; shift 2 ;;
        *) name="$1"; shift ;;
      esac
    done
    status="$(cat "$STATE/$name.status" 2>/dev/null || echo missing)"
    health="$(cat "$STATE/$name.health" 2>/dev/null || echo none)"
    restarts="$(cat "$STATE/$name.restarts" 2>/dev/null || echo 0)"
    # Exited replicas default to a SIGKILL inside the elective window (ShedLock kill).
    exitcode="$(cat "$STATE/$name.exitcode" 2>/dev/null || echo 137)"
    finished="$(cat "$STATE/$name.finished" 2>/dev/null || echo 2026-10-11T01:05:00.123456789Z)"
    if [[ -z "$fmt" ]]; then
      printf '[{"State":{"Status":"%s","Health":{"Status":"%s"},"OOMKilled":false,"ExitCode":%s},"RestartCount":%s}]\n' \
        "$status" "$health" "$exitcode" "$restarts"
    else
      case "$fmt" in
        *State.Status*ExitCode*FinishedAt*) echo "${status}|${exitcode}|${finished}" ;;
        *RestartCount*) echo "$restarts" ;;
        *Health*) echo "$health" ;;
        *State.Status*|*.Status*) echo "$status" ;;
        *) echo "?" ;;
      esac
    fi
    ;;
  start)
    name="$1"
    echo "${FAKE_DOCKER_START_STATUS:-running}" >"$STATE/$name.status"
    echo "${FAKE_DOCKER_START_HEALTH:-healthy}" >"$STATE/$name.health"
    r="$(cat "$STATE/$name.restarts" 2>/dev/null || echo 0)"
    echo $((r + 1)) >"$STATE/$name.restarts"
    ;;
  events)
    # M2: simulate docker events failure (never silent "no OOM")
    if [[ "${FAKE_DOCKER_EVENTS_FAIL:-0}" == "1" ]]; then
      echo "fake-docker: events failed" >&2
      exit 1
    fi
    since=""; until=""; format=""; want_event=""
    while [[ $# -gt 0 ]]; do
      case "$1" in
        --since) since="$2"; shift 2 ;;
        --until) until="$2"; shift 2 ;;
        --format) format="$2"; shift 2 ;;
        --filter)
          # Honour event=<type> like the real CLI; other filters (type=container) pass.
          [[ "$2" == event=* ]] && want_event="${2#event=}"
          shift 2
          ;;
        *) shift ;;
      esac
    done
    if [[ -n "${FAKE_DOCKER_EVENTS_LINES:-}" ]]; then
      # Lines: "[ISOZ ]<event> <name>[|exitCode]", event = die | oom.
      while IFS= read -r eline; do
        [[ -z "$eline" ]] && continue
        ets=""; rest="$eline"
        if [[ "$eline" =~ ^([0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:]+Z)[[:space:]]+(.+)$ ]]; then
          ets="${BASH_REMATCH[1]}"
          rest="${BASH_REMATCH[2]}"
          if [[ -n "$since" && "$ets" < "$since" ]]; then continue; fi
          if [[ -n "$until" && "$ets" > "$until" ]]; then continue; fi
        fi
        ev="${rest%% *}"
        rest="${rest#* }"
        if [[ -n "$want_event" && "$ev" != "$want_event" ]]; then continue; fi
        if [[ "$format" == *exitCode* ]]; then
          # Ensure name|exitCode for prove_shedlock_kill parser.
          if [[ "$rest" == *'|'* ]]; then
            echo "$rest"
          else
            echo "${rest}|"
          fi
        else
          echo "${rest%%|*}"
        fi
      done <<< "$FAKE_DOCKER_EVENTS_LINES"
    fi
    exit 0
    ;;
  logs)
    # docker logs [--since ISO] NAME — dump STATE/NAME.logs when present.
    name=""
    while [[ $# -gt 0 ]]; do
      case "$1" in
        --since) shift 2 ;;
        *) name="$1"; shift ;;
      esac
    done
    if [[ -n "$name" && -f "$STATE/$name.logs" ]]; then
      cat "$STATE/$name.logs"
    fi
    exit 0
    ;;
  *) echo "fake-docker: unsupported $cmd" >&2; exit 1 ;;
esac
EOF
chmod +x "$TMP/bin/docker"
export PATH="$TMP/bin:$PATH"
export FAKE_DOCKER_STATE="$TMP/state"

# --- harness globals ---
KEYWORD="quality-gate-test"
HA_REPLICAS="ezkey-admin-api-1 ezkey-admin-api-2"
declare -A PREV_RESTARTS=()
HA_INVALID=0
OVERALL_AMBER=0
OVERALL_RED=0
SHEDLOCK_KILL_EXPECTED=0
SHEDLOCK_KILL_MISSING=0
SHEDLOCK_RESTORE_OK=0
SHEDLOCK_KILLED=""
SHEDLOCK_PROOF_PATH=""
SHEDLOCK_PROOF_AT=""
GATE_STARTED_AT="2026-10-11T00:00:00Z"
ELECTIVE_STARTED_AT="2026-10-11T01:00:00Z"
RUN_DIR="$TMP/run"
mkdir -p "$RUN_DIR/phases"
: >"$RUN_DIR/findings-extra.txt"
REPLICAS_TSV="$RUN_DIR/replicas.tsv"
RESTARTS_TSV="$RUN_DIR/restarts.tsv"
: >"$REPLICAS_TSV"
: >"$RESTARTS_TSV"
export QUALITY_GATE_RESTORE_TIMEOUT_S=2
export QUALITY_GATE_RESTORE_POLL_S=1

# shellcheck source=lib/quality-gate-ha.sh
source "$ROOT/scripts/lib/quality-gate-ha.sh"

set_replica() {
  local n="$1" st="$2" h="$3" r="${4:-0}"
  echo "$st" >"$FAKE_DOCKER_STATE/$n.status"
  echo "$h" >"$FAKE_DOCKER_STATE/$n.health"
  echo "$r" >"$FAKE_DOCKER_STATE/$n.restarts"
  rm -f "$FAKE_DOCKER_STATE/$n.exitcode" "$FAKE_DOCKER_STATE/$n.finished"
}
all_healthy() {
  set_replica ezkey-admin-api-1 running healthy 0
  set_replica ezkey-admin-api-2 running healthy 0
  PREV_RESTARTS=([ezkey-admin-api-1]=0 [ezkey-admin-api-2]=0)
  HA_INVALID=0; OVERALL_AMBER=0; OVERALL_RED=0
  SHEDLOCK_KILL_MISSING=0; SHEDLOCK_KILL_EXPECTED=0; SHEDLOCK_RESTORE_OK=0; SHEDLOCK_KILLED=""
  SHEDLOCK_PROOF_PATH=""; SHEDLOCK_PROOF_AT=""
}
pass=0; fail=0
assert_eq() {
  local got="$1" want="$2" msg="$3"
  if [[ "$got" == "$want" ]]; then echo "ok - $msg"; pass=$((pass+1))
  else echo "not ok - $msg (got=$got want=$want)"; fail=$((fail+1)); fi
}

# 0) Bash >= 4 guard — simulate old major via QUALITY_GATE_BASH_MAJOR (no bash 3.2 install)
set +e
QUALITY_GATE_BASH_MAJOR=3 "$ROOT/scripts/quality-gate.sh" --help \
  >"$TMP/bash-guard-qg.log" 2>&1
guard_qg_ec=$?
QUALITY_GATE_BASH_MAJOR=3 bash -c 'source "$1"' _ "$ROOT/scripts/lib/quality-gate-ha.sh" \
  >"$TMP/bash-guard-lib.log" 2>&1
guard_lib_ec=$?
QUALITY_GATE_BASH_MAJOR=3 bash "$ROOT/scripts/quality-gate-ha.test.sh" \
  >"$TMP/bash-guard-ha.log" 2>&1
guard_ha_ec=$?
QUALITY_GATE_BASH_MAJOR=4 "$ROOT/scripts/quality-gate.sh" --help \
  >"$TMP/bash-guard-ok.log" 2>&1
guard_ok_ec=$?
set -e
assert_eq "$guard_qg_ec" "2" "bash major 3 → quality-gate.sh exit 2"
assert_eq "$guard_lib_ec" "2" "bash major 3 → lib sourced alone exit 2"
assert_eq "$guard_ha_ec" "2" "bash major 3 → quality-gate-ha.test.sh exit 2"
assert_eq "$guard_ok_ec" "0" "bash major 4 override → quality-gate.sh --help ok"
grep -q 'brew install bash' "$TMP/bash-guard-qg.log" \
  && echo "ok - quality-gate.sh guard mentions brew install bash" && pass=$((pass+1)) \
  || { echo "not ok - quality-gate.sh guard mentions brew install bash"; fail=$((fail+1)); }
grep -q 'not /bin/bash' "$TMP/bash-guard-qg.log" \
  && echo "ok - quality-gate.sh guard warns against /bin/bash" && pass=$((pass+1)) \
  || { echo "not ok - quality-gate.sh guard warns against /bin/bash"; fail=$((fail+1)); }
grep -q 'brew install bash' "$TMP/bash-guard-lib.log" \
  && echo "ok - lib guard mentions brew install bash" && pass=$((pass+1)) \
  || { echo "not ok - lib guard mentions brew install bash"; fail=$((fail+1)); }
grep -q 'brew install bash' "$TMP/bash-guard-ha.log" \
  && echo "ok - HA test guard mentions brew install bash" && pass=$((pass+1)) \
  || { echo "not ok - HA test guard mentions brew install bash"; fail=$((fail+1)); }

# 1) restore OK
all_healthy
set_replica ezkey-admin-api-2 exited none 1
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
restore_after_elective
assert_eq "$?" "0" "restore OK"
assert_eq "$SHEDLOCK_RESTORE_OK" "1" "restore OK flag"
assert_eq "$HA_INVALID" "0" "restore OK not HA invalid"
assert_eq "$SHEDLOCK_PROOF_PATH" "State.Status=exited" "restore OK → proof path Status"

# 2) timeout expired → HA invalid (+ elective AMBER)
all_healthy
set_replica ezkey-admin-api-2 exited none 1
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
FAKE_DOCKER_START_HEALTH=starting QUALITY_GATE_RESTORE_TIMEOUT_S=1 \
  restore_after_elective || true
assert_eq "$HA_INVALID" "1" "timeout → HA invalid"
assert_eq "$OVERALL_AMBER" "1" "timeout → elective AMBER signal"
unset FAKE_DOCKER_START_HEALTH

# 3) second replica down (beyond tolerated kill)
all_healthy
set_replica ezkey-admin-api-1 exited none 0
set_replica ezkey-admin-api-2 exited none 1
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
restore_after_elective || true
assert_eq "$HA_INVALID" "1" "second replica down → HA invalid"

# 4) C1-bis: restored replica restarts again in a later phase (not tolerated)
all_healthy
set_replica ezkey-admin-api-2 exited none 1
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
restore_after_elective
# After restore, RestartCount was baselined; bump it → later phase must HA-invalid.
r="$(cat "$FAKE_DOCKER_STATE/ezkey-admin-api-2.restarts")"
echo $((r + 1)) >"$FAKE_DOCKER_STATE/ezkey-admin-api-2.restarts"
HA_INVALID=0
check_replicas "playwright" || true
assert_eq "$HA_INVALID" "1" "C1-bis: post-restore restart delta → HA invalid"

# 5) C2: clean-start failed stays RED even if stack/replicas OK (no AMBER retry path, #747)
v="$(classify_clean_start_verdict 1 1 1)"
assert_eq "$v" "RED" "C2: clean-start exit≠0 → RED"
v="$(classify_clean_start_verdict 0 0 1)"
assert_eq "$v" "RED" "C2: stack down → RED"
v="$(classify_clean_start_verdict 0 1 0)"
assert_eq "$v" "RED" "C2: replicas unhealthy → RED"
v="$(classify_clean_start_verdict 0 1 1)"
assert_eq "$v" "GREEN" "C2 contrast: clean exit → GREEN"
# The removed workaround must not come back silently.
if grep -nE 'ha_compose_retry|detect_encryption_key_pkey_race|COMPOSE_RETRY_FIRED' \
  "$ROOT/scripts/quality-gate.sh" "$ROOT/scripts/lib/quality-gate-ha.sh" \
  "$ROOT/scripts/stack-health-check.mjs" "$ROOT/scripts/stack-health-check.sh" \
  "$ROOT/scripts/quality-gate-report.mjs" "$ROOT/config/quality-gate/log-allowlist.txt" >/dev/null; then
  echo "not ok - #747 Compose retry workaround fully removed"; fail=$((fail+1))
else
  echo "ok - #747 Compose retry workaround fully removed"; pass=$((pass+1))
fi

# 5d) now_ms always returns digits (portable; BSD date must not poison arithmetic)
ms="$(now_ms)"
if [[ "$ms" =~ ^[0-9]+$ ]]; then
  echo "ok - now_ms returns digits only"; pass=$((pass+1))
else
  echo "not ok - now_ms returns digits only (got=$ms)"; fail=$((fail+1))
fi
# Simulate BSD date: %3N → literal "3N", exit 0 (macOS). Fallback must still be numeric.
mkdir -p "$TMP/bin-bsd-date"
# #!/bin/bash (not env): seconds-fallback test uses PATH=bin-bsd-date only.
cat >"$TMP/bin-bsd-date/date" <<'BSDDATE'
#!/bin/bash
for arg in "$@"; do
  # Match %N and %3N (BSD leaves the N-family conversion as a literal suffix).
  if [[ "$arg" == *%*N* ]]; then
    printf '%s3N\n' "$(/bin/date +%s 2>/dev/null || echo 1700000000)"
    exit 0
  fi
done
exec /bin/date "$@"
BSDDATE
chmod +x "$TMP/bin-bsd-date/date"
ms_bsd="$(PATH="$TMP/bin-bsd-date:$PATH" "$BASH" -c '
  source "'"$ROOT"'/scripts/lib/quality-gate-ha.sh"
  now_ms
')"
if [[ "$ms_bsd" =~ ^[0-9]+$ ]]; then
  echo "ok - now_ms BSD-date fallback returns digits"; pass=$((pass+1))
else
  echo "not ok - now_ms BSD-date fallback returns digits (got=$ms_bsd)"; fail=$((fail+1))
fi
# Arithmetic must succeed (the old %3N path produced "…3N" and broke duration_ms).
if d=$((ms_bsd + 1)) && [[ "$d" =~ ^[0-9]+$ ]]; then
  echo "ok - now_ms BSD fallback is arithmetic-safe"; pass=$((pass+1))
else
  echo "not ok - now_ms BSD fallback is arithmetic-safe"; fail=$((fail+1))
fi
# Seconds fallback must warn on stderr when python3/node are unavailable.
# PATH is only the BSD-date stub (it execs /bin/date for +%s). Do not append
# /bin — usr-merged distros expose /bin/python3 and would skip this path.
# Invoke "$BASH" (absolute path of this interpreter): PATH=… bash would look bash up
# on the new PATH, and /bin/bash is Bash 3.2 on macOS (#1572).
ms_sec_err="$TMP/now_ms_seconds.err"
ms_sec="$(
  PATH="$TMP/bin-bsd-date" "$BASH" -c '
    source "'"$ROOT"'/scripts/lib/quality-gate-ha.sh"
    now_ms
  ' 2>"$ms_sec_err"
)"
if [[ "$ms_sec" =~ ^[0-9]+$ ]]; then
  echo "ok - now_ms seconds fallback returns digits"; pass=$((pass+1))
else
  echo "not ok - now_ms seconds fallback returns digits (got=$ms_sec)"; fail=$((fail+1))
fi
grep -Fq 'falling back to whole-second precision' "$ms_sec_err" \
  && echo "ok - now_ms seconds fallback warns on stderr" && pass=$((pass+1)) \
  || { echo "not ok - now_ms seconds fallback warns on stderr"; fail=$((fail+1)); cat "$ms_sec_err" || true; }

# 5f) rewrite_last_phase — portable sed '$d' (BSD head rejects head -n -1; #915 defect 2)
PHASE_TSV="$TMP/phases-rewrite.tsv"
printf '%s\n' \
  $'preflight\tGREEN\t0\t10\tpreflight.log\t-\tok' \
  $'unit-tests\tGREEN\t0\t20\tunit.log\t5 0 0 0\tok' \
  $'clean-start\tGREEN\t0\t30\tclean.log\t-\tclean' \
  >"$PHASE_TSV"
rewrite_last_phase "AMBER" "HA invalid: restore failed"
row1="$(sed -n '1p' "$PHASE_TSV")"
row2="$(sed -n '2p' "$PHASE_TSV")"
row3="$(sed -n '3p' "$PHASE_TSV")"
assert_eq "$row1" $'preflight\tGREEN\t0\t10\tpreflight.log\t-\tok' \
  "rewrite_last_phase leaves row 1 untouched"
assert_eq "$row2" $'unit-tests\tGREEN\t0\t20\tunit.log\t5 0 0 0\tok' \
  "rewrite_last_phase leaves row 2 untouched"
assert_eq "$row3" $'clean-start\tAMBER\t0\t30\tclean.log\t-\tHA invalid: restore failed' \
  "rewrite_last_phase AMBER-downgrades last row only"
# Stub head that rejects negative counts (BSD macOS). Must still succeed via sed.
mkdir -p "$TMP/bin-bsd-head"
cat >"$TMP/bin-bsd-head/head" <<'BSDHEAD'
#!/bin/bash
args=("$@")
for ((i = 0; i < ${#args[@]}; i++)); do
  if [[ "${args[$i]}" == "-n" && "${args[$((i + 1))]:-}" =~ ^- ]]; then
    echo "head: illegal line count -- ${args[$((i + 1))]}" >&2
    exit 1
  fi
  if [[ "${args[$i]}" =~ ^-n- ]]; then
    echo "head: illegal line count -- ${args[$i]#-n}" >&2
    exit 1
  fi
done
exec /usr/bin/head "$@"
BSDHEAD
chmod +x "$TMP/bin-bsd-head/head"
printf '%s\n' \
  $'a\tGREEN\t0\t1\ta.log\t-\tok' \
  $'b\tGREEN\t0\t2\tb.log\t-\tok' \
  $'c\tGREEN\t0\t3\tc.log\t-\tok' \
  >"$PHASE_TSV"
PATH="$TMP/bin-bsd-head:$PATH" "$BASH" -c '
  source "'"$ROOT"'/scripts/lib/quality-gate-ha.sh"
  PHASE_TSV="'"$PHASE_TSV"'"
  rewrite_last_phase "AMBER" "under-bsd-head-stub"
'
row_last="$(tail -1 "$PHASE_TSV")"
assert_eq "$(sed -n '1p' "$PHASE_TSV")" $'a\tGREEN\t0\t1\ta.log\t-\tok' \
  "rewrite under BSD-head stub leaves row 1"
assert_eq "$(sed -n '2p' "$PHASE_TSV")" $'b\tGREEN\t0\t2\tb.log\t-\tok' \
  "rewrite under BSD-head stub leaves row 2"
assert_eq "$row_last" $'c\tAMBER\t0\t3\tc.log\t-\tunder-bsd-head-stub' \
  "rewrite under BSD-head stub AMBER-downgrades last row"

# 5g) parse_surefire_counts — exclude Time elapsed class lines (#915 defect 5)
SF_LOG="$TMP/surefire-sample.log"
cat >"$SF_LOG" <<'SF'
[INFO] Running org.ezkey.FooTest
Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.512 s -- in org.ezkey.FooTest
[INFO] Running org.ezkey.BarTest
Tests run: 2, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.301 s -- in org.ezkey.BarTest
[INFO] Results:
[INFO] Tests run: 5, Failures: 1, Errors: 0, Skipped: 0
[INFO] Running org.ezkey.OtherModuleTest
Tests run: 4, Failures: 0, Errors: 0, Skipped: 1, Time elapsed: 0.200 s -- in org.ezkey.OtherModuleTest
[INFO] Results:
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 1
SF
sf_counts="$(parse_surefire_counts "$SF_LOG")"
assert_eq "$sf_counts" "9 1 0 1" \
  "surefire multi-module: class lines excluded, module totals summed"
# Single-module: only module total counts (not class + total).
SF_ONE="$TMP/surefire-one.log"
cat >"$SF_ONE" <<'SF'
Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.0 s -- in org.ezkey.OnlyTest
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0
SF
assert_eq "$(parse_surefire_counts "$SF_ONE")" "7 0 0 0" \
  "surefire single-module: exact module total (no double-count)"

# 6) Missing ShedLock kill (failover skipped / unresolved / no kill in 30s) → INCONCLUSIVE
all_healthy
: >"$RUN_DIR/phases/elective-tests.log"
echo 'Mode: HA (High Availability)' >>"$RUN_DIR/phases/elective-tests.log"
echo "Cannot determine container to kill from instance ID '74d78fe655b3'. Skipping failover test." \
  >>"$RUN_DIR/phases/elective-tests.log"
restore_after_elective || true
assert_eq "$SHEDLOCK_KILL_MISSING" "1" "missing kill → SHEDLOCK_KILL_MISSING"
assert_eq "$OVERALL_AMBER" "1" "missing kill → OVERALL_AMBER"
assert_eq "$SHEDLOCK_RESTORE_OK" "0" "missing kill → no restore OK"
assert_eq "$HA_INVALID" "1" "missing kill → HA_INVALID (never GO)"
# Report must classify haInvalid as INCONCLUSIVE, not GO / GO-with-reservations
mkdir -p "$RUN_DIR/health"
printf '%s\n' '{"verdict":"GREEN"}' >"$RUN_DIR/health/health.json"
: >"$RUN_DIR/phases.tsv"
node "$ROOT/scripts/quality-gate-report.mjs" \
  --run-dir "$RUN_DIR" --tip deadbeef --short deadbeef --total-ms 1 \
  --churn-min 0 --red 0 --amber 1 --ha-invalid 1 --shedlock-restored 0 \
  >/dev/null
ov="$(node -e 'console.log(JSON.parse(require("fs").readFileSync(process.argv[1],"utf8")).overallVerdict)' \
  "$RUN_DIR/summary.json")"
assert_eq "$ov" "INCONCLUSIVE: HA invalid" "missing kill → report INCONCLUSIVE (not GO)"

# 7) Elective RED stays RED on kill-missing (never rewrite RED→AMBER)
v="$(elective_kill_missing_phase_verdict RED)"
assert_eq "$v" "RED" "elective RED stays RED on kill-missing"
v="$(elective_kill_missing_phase_verdict GREEN)"
assert_eq "$v" "AMBER" "elective GREEN→AMBER on kill-missing"
v="$(elective_kill_missing_phase_verdict AMBER)"
assert_eq "$v" "AMBER" "elective AMBER stays AMBER on kill-missing"

# 7b) Log grep alone is never kill proof (both replicas still running, no die)
all_healthy
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
restore_after_elective || true
assert_eq "$SHEDLOCK_KILL_MISSING" "1" "log-only → SHEDLOCK_KILL_MISSING"
assert_eq "$HA_INVALID" "1" "log-only → HA_INVALID (Status/die required)"
assert_eq "$SHEDLOCK_RESTORE_OK" "0" "log-only → no restore OK"
grep -q 'Status/die proof missing' "$RUN_DIR/findings-extra.txt" \
  && echo "ok - log-only → findings mention Status/die" && pass=$((pass+1)) \
  || { echo "not ok - log-only → findings mention Status/die"; fail=$((fail+1)); }

# 7c) INVERTED (Patrick): elective-window die without matching Crashing container /
# exit 137 must NOT prove kill (preflight-style false proof).
all_healthy
: >"$RUN_DIR/phases/elective-tests.log"
: >"$RUN_DIR/findings-extra.txt"
ELECTIVE_STARTED_AT="2026-10-11T01:00:00Z"
export FAKE_DOCKER_EVENTS_LINES="2026-10-11T01:05:00Z die ezkey-admin-api-2|137"
restore_after_elective || true
unset FAKE_DOCKER_EVENTS_LINES
assert_eq "$SHEDLOCK_KILL_MISSING" "1" "7c inverted: die without Crashing log → missing"
assert_eq "$SHEDLOCK_RESTORE_OK" "0" "7c inverted: not restored"
assert_eq "$HA_INVALID" "1" "7c inverted: HA_INVALID / INCONCLUSIVE"
assert_eq "$SHEDLOCK_PROOF_PATH" "" "7c inverted: no proof path"

# 7c-bis) pre-elective die (e.g. preflight stop_stacks) must NOT prove kill
all_healthy
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
: >"$RUN_DIR/findings-extra.txt"
GATE_STARTED_AT="2026-10-11T00:00:00Z"
ELECTIVE_STARTED_AT="2026-10-11T01:00:00Z"
export FAKE_DOCKER_EVENTS_LINES="2026-10-11T00:00:30Z die ezkey-admin-api-2|137"
restore_after_elective || true
unset FAKE_DOCKER_EVENTS_LINES
assert_eq "$SHEDLOCK_KILL_MISSING" "1" "pre-elective die → SHEDLOCK_KILL_MISSING"
assert_eq "$SHEDLOCK_RESTORE_OK" "0" "pre-elective die → not restored"
assert_eq "$HA_INVALID" "1" "pre-elective die → HA_INVALID / INCONCLUSIVE"
assert_eq "$SHEDLOCK_PROOF_PATH" "" "pre-elective die → no proof path"

# 7c-ter) die fallback OK: elective window + matching Crashing container + exit 137
all_healthy
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
ELECTIVE_STARTED_AT="2026-10-11T01:00:00Z"
export FAKE_DOCKER_EVENTS_LINES="2026-10-11T01:05:00Z die ezkey-admin-api-2|137"
restore_after_elective
rc=$?
unset FAKE_DOCKER_EVENTS_LINES
assert_eq "$rc" "0" "die+log+137 → restore OK"
assert_eq "$SHEDLOCK_KILLED" "ezkey-admin-api-2" "die+log+137 → killed name"
assert_eq "$SHEDLOCK_RESTORE_OK" "1" "die+log+137 → restore OK flag"
assert_eq "$HA_INVALID" "0" "die+log+137 → not HA invalid"
assert_eq "$SHEDLOCK_PROOF_PATH" "docker-die" "die+log+137 → proof path docker-die"

# 7c-quater) die with wrong exit code (not 137) must not prove
all_healthy
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
: >"$RUN_DIR/findings-extra.txt"
ELECTIVE_STARTED_AT="2026-10-11T01:00:00Z"
export FAKE_DOCKER_EVENTS_LINES="2026-10-11T01:05:00Z die ezkey-admin-api-2|0"
restore_after_elective || true
unset FAKE_DOCKER_EVENTS_LINES
assert_eq "$SHEDLOCK_KILL_MISSING" "1" "die exit≠137 → missing"
assert_eq "$HA_INVALID" "1" "die exit≠137 → HA_INVALID"

# 7c-quinquies) #757 item 4: State.Status=exited path needs SIGKILL (137)…
all_healthy
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
: >"$RUN_DIR/findings-extra.txt"
ELECTIVE_STARTED_AT="2026-10-11T01:00:00Z"
set_replica ezkey-admin-api-2 exited none 1
echo 0 >"$FAKE_DOCKER_STATE/ezkey-admin-api-2.exitcode"
restore_after_elective || true
assert_eq "$SHEDLOCK_RESTORE_OK" "0" "exited with ExitCode≠137 → not restored"
assert_eq "$SHEDLOCK_PROOF_PATH" "" "exited with ExitCode≠137 → no proof path"
assert_eq "$HA_INVALID" "1" "exited with ExitCode≠137 → HA_INVALID"

# …and FinishedAt inside the elective window (a stale exit from before is no proof).
all_healthy
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
: >"$RUN_DIR/findings-extra.txt"
set_replica ezkey-admin-api-2 exited none 1
echo '2026-10-11T00:59:50.999999999Z' >"$FAKE_DOCKER_STATE/ezkey-admin-api-2.finished"
restore_after_elective || true
assert_eq "$HA_INVALID" "1" "exited 10 s before ELECTIVE_STARTED_AT → HA_INVALID"
assert_eq "$SHEDLOCK_PROOF_PATH" "" "exited 10 s before ELECTIVE_STARTED_AT → no proof path"

# A few seconds early on the container clock is VM skew (Docker Desktop macOS), not a stale exit.
all_healthy
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
set_replica ezkey-admin-api-2 exited none 1
echo '2026-10-11T00:59:57.000000000Z' >"$FAKE_DOCKER_STATE/ezkey-admin-api-2.finished"
restore_after_elective
assert_eq "$SHEDLOCK_PROOF_PATH" "State.Status=exited" "exited 3 s early (clock skew ≤ 5 s) → proven"

# Clock-skew helper: −5 s by default; unparsable input comes back unchanged (never empty).
assert_eq "$(quality_gate_iso_minus_skew 2026-10-11T01:00:00Z)" "2026-10-11T00:59:55Z" \
  "iso_minus_skew moves back 5 s"
assert_eq "$(QUALITY_GATE_CLOCK_SKEW_S=0 quality_gate_iso_minus_skew 2026-10-11T01:00:00Z)" \
  "2026-10-11T01:00:00Z" "iso_minus_skew 0 → unchanged"
assert_eq "$(quality_gate_iso_minus_skew not-a-date 2>/dev/null)" "not-a-date" \
  "iso_minus_skew unparsable → unchanged"

# Same second as the elective start still counts (second precision, nanoseconds dropped).
all_healthy
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
set_replica ezkey-admin-api-2 exited none 1
echo '2026-10-11T01:00:00.000000001Z' >"$FAKE_DOCKER_STATE/ezkey-admin-api-2.finished"
restore_after_elective
assert_eq "$SHEDLOCK_PROOF_PATH" "State.Status=exited" "exited 137 at elective start second → proven"

# Exited replica that is not the one the log named → no proof from Status.
all_healthy
echo 'Crashing container: ezkey-admin-api-1' >"$RUN_DIR/phases/elective-tests.log"
: >"$RUN_DIR/findings-extra.txt"
set_replica ezkey-admin-api-2 exited none 1
restore_after_elective || true
assert_eq "$SHEDLOCK_PROOF_PATH" "" "exited replica ≠ logged replica → no proof path"

# 7c-sexies) fake docker honours --filter event=: oom events never prove a kill,
# die events never count as OOM.
all_healthy
echo 'Crashing container: ezkey-admin-api-2' >"$RUN_DIR/phases/elective-tests.log"
: >"$RUN_DIR/findings-extra.txt"
export FAKE_DOCKER_EVENTS_LINES="2026-10-11T01:05:00Z oom ezkey-admin-api-2|137"
restore_after_elective || true
assert_eq "$SHEDLOCK_PROOF_PATH" "" "oom event is not a die proof"
all_healthy
: >"$RUN_DIR/findings-extra.txt"
export FAKE_DOCKER_EVENTS_LINES="2026-10-11T01:05:00Z die ezkey-admin-api-2|137"
check_oom_evidence || true
unset FAKE_DOCKER_EVENTS_LINES
assert_eq "$OVERALL_RED" "0" "die event is not OOM evidence"

# 7d) skipped phase → report INCONCLUSIVE (never GO)
mkdir -p "$RUN_DIR/health"
printf '%s\n' '{"verdict":"GREEN"}' >"$RUN_DIR/health/health.json"
printf '%s\n' $'health\tSKIP\t0\t0\t-\t-\tskipped by flag' >"$RUN_DIR/phases.tsv"
node "$ROOT/scripts/quality-gate-report.mjs" \
  --run-dir "$RUN_DIR" --tip deadbeef --short deadbeef --total-ms 1 \
  --churn-min 0 --red 0 --amber 0 --ha-invalid 0 --skipped 1 --shedlock-restored 0 \
  >/dev/null
ov="$(node -e 'console.log(JSON.parse(require("fs").readFileSync(process.argv[1],"utf8")).overallVerdict)' \
  "$RUN_DIR/summary.json")"
assert_eq "$ov" "INCONCLUSIVE: skipped phase(s)" "skip → report INCONCLUSIVE (not GO)"

# 8) M2: docker events failure → UNKNOWN/AMBER, never silent "no OOM"
all_healthy
: >"$RUN_DIR/findings-extra.txt"
OVERALL_RED=0
OVERALL_AMBER=0
export FAKE_DOCKER_EVENTS_FAIL=1
check_oom_evidence || true
unset FAKE_DOCKER_EVENTS_FAIL
assert_eq "$OVERALL_AMBER" "1" "docker events fail → OVERALL_AMBER"
assert_eq "$OVERALL_RED" "0" "docker events fail → not RED (no silent empty success)"
grep -q 'OOM check UNKNOWN' "$RUN_DIR/findings-extra.txt" \
  && echo "ok - docker events fail → findings UNKNOWN" && pass=$((pass+1)) \
  || { echo "not ok - docker events fail → findings UNKNOWN"; fail=$((fail+1)); }

# 9) OOM burst: more than 20 events → RED (head -20 still non-empty → OVERALL_RED)
all_healthy
: >"$RUN_DIR/findings-extra.txt"
OVERALL_RED=0
OVERALL_AMBER=0
burst_lines=""
for i in $(seq 1 25); do
  burst_lines+="oom fake-burst-$i"$'\n'
done
export FAKE_DOCKER_EVENTS_LINES="$burst_lines"
check_oom_evidence || true
unset FAKE_DOCKER_EVENTS_LINES
assert_eq "$OVERALL_RED" "1" "OOM burst (>20 events) → OVERALL_RED"
assert_eq "$OVERALL_AMBER" "0" "OOM burst → not AMBER-only"
grep -q 'docker events reported container OOM' "$RUN_DIR/findings-extra.txt" \
  && echo "ok - OOM burst → findings RED" && pass=$((pass+1)) \
  || { echo "not ok - OOM burst → findings RED"; fail=$((fail+1)); }

# 10) quality-gate.sh exit 4 when any phase skipped (fake: skip all phases)
SKIP_OUT="$TMP/skip-all-run"
# Run from repo root; all phases skipped → INCONCLUSIVE exit 4 (no stack needed).
set +e
(
  cd "$ROOT"
  ./scripts/quality-gate.sh \
    --skip preflight --skip unit-tests --skip clean-start --skip post-clean-health \
    --skip c1-rate-limit \
    --skip functional-tests --skip elective-tests --skip playwright \
    --skip churn-init --skip churn --skip health \
    >"$SKIP_OUT.log" 2>&1
)
skip_ec=$?
set -e
assert_eq "$skip_ec" "4" "all-phases --skip → exit 4"
grep -q 'INCONCLUSIVE: skipped phase(s)' "$SKIP_OUT.log" \
  && echo "ok - all-skip → OVERALL INCONCLUSIVE" && pass=$((pass+1)) \
  || { echo "not ok - all-skip → OVERALL INCONCLUSIVE"; fail=$((fail+1)); grep -E 'OVERALL|overall' "$SKIP_OUT.log" || true; }
# #757 (Patrick): run artifacts land in QUALITY_GATE_OUTPUT_DIR, not the repo logs/.
SKIP_RUN_DIR="$(sed -n 's/.*run dir: //p' "$SKIP_OUT.log" | head -1)"
[[ "$SKIP_RUN_DIR" == "$QUALITY_GATE_OUTPUT_DIR"/* && -d "$SKIP_RUN_DIR" ]] \
  && echo "ok - all-skip run dir under QUALITY_GATE_OUTPUT_DIR" && pass=$((pass+1)) \
  || { echo "not ok - all-skip run dir under QUALITY_GATE_OUTPUT_DIR (got=${SKIP_RUN_DIR:-none})"; fail=$((fail+1)); }

# 11) --no-clean-start must not call `docker compose … down` (#915 defect 3).
# Recording fake-docker on PATH; run preflight only (other phases skipped).
REC_BIN="$TMP/bin-record"
REC_LOG="$TMP/docker-calls.log"
mkdir -p "$REC_BIN"
: >"$REC_LOG"
cat >"$REC_BIN/docker" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
# Record every invocation (space-joined) for down/rm assertions.
printf '%s\n' "$*" >>"${FAKE_DOCKER_CALL_LOG:?}"
cmd="${1:-}"
case "$cmd" in
  compose|rm) exit 0 ;;
  info) echo 17179869184; exit 0 ;;
  events|logs|inspect) exit 0 ;;
  *) echo "record-docker: unsupported $cmd" >&2; exit 1 ;;
esac
EOF
chmod +x "$REC_BIN/docker"

NCS_OUT="$TMP/no-clean-start-run"
set +e
(
  cd "$ROOT"
  FAKE_DOCKER_CALL_LOG="$REC_LOG" PATH="$REC_BIN:$PATH" \
    ./scripts/quality-gate.sh --no-clean-start \
      --skip c1-rate-limit \
      --skip functional-tests --skip elective-tests --skip playwright \
      --skip churn-init --skip churn --skip health \
      >"$NCS_OUT.log" 2>&1
)
ncs_ec=$?
set -e
assert_eq "$ncs_ec" "4" "--no-clean-start → exit 4 (INCONCLUSIVE)"
NCS_RUN_DIR="$(sed -n 's/.*run dir: //p' "$NCS_OUT.log" | head -1)"
[[ -n "$NCS_RUN_DIR" && -f "$NCS_RUN_DIR/preflight.txt" ]] \
  && grep -q 'reusing running stack' "$NCS_RUN_DIR/preflight.txt" \
  && echo "ok - --no-clean-start logs reusing running stack" && pass=$((pass+1)) \
  || { echo "not ok - --no-clean-start logs reusing running stack"; fail=$((fail+1)); \
       echo "run_dir=${NCS_RUN_DIR:-missing}"; cat "$NCS_OUT.log" || true; }
# unit-tests / clean-start / post-clean-health are skipped by the flag.
grep -E $'^unit-tests\tSKIP\t' "$NCS_RUN_DIR/phases.tsv" >/dev/null 2>&1 \
  && echo "ok - --no-clean-start skips unit-tests" && pass=$((pass+1)) \
  || { echo "not ok - --no-clean-start skips unit-tests"; fail=$((fail+1)); }
grep -E '(^|[[:space:]])down([[:space:]]|$)' "$REC_LOG" >/dev/null \
  && { echo "not ok - --no-clean-start must not invoke compose down"; fail=$((fail+1)); cat "$REC_LOG"; } \
  || { echo "ok - --no-clean-start → no docker down"; pass=$((pass+1)); }
grep -q 'rm -f' "$REC_LOG" >/dev/null 2>&1 \
  && { echo "not ok - --no-clean-start must not docker rm collectors"; fail=$((fail+1)); } \
  || { echo "ok - --no-clean-start → no docker rm"; pass=$((pass+1)); }

# Control: without the flag, preflight still runs stop_stacks (down present).
: >"$REC_LOG"
STOP_OUT="$TMP/with-stop-stacks-run"
set +e
(
  cd "$ROOT"
  FAKE_DOCKER_CALL_LOG="$REC_LOG" PATH="$REC_BIN:$PATH" \
    ./scripts/quality-gate.sh \
      --skip unit-tests --skip clean-start --skip post-clean-health \
      --skip c1-rate-limit \
      --skip functional-tests --skip elective-tests --skip playwright \
      --skip churn-init --skip churn --skip health \
      >"$STOP_OUT.log" 2>&1
)
stop_ec=$?
set -e
assert_eq "$stop_ec" "4" "preflight-only (no --no-clean-start) → exit 4"
grep -E '(^|[[:space:]])down([[:space:]]|$)' "$REC_LOG" >/dev/null \
  && echo "ok - default preflight still invokes compose down" && pass=$((pass+1)) \
  || { echo "not ok - default preflight still invokes compose down"; fail=$((fail+1)); cat "$REC_LOG"; }

# 12) Playwright regenerates Orval before UI tests (#915 defect 6).
# Fake npm records script order; fake curl satisfies stack_up (Admin+Crypto probes);
# all_healthy keeps check_replicas from rewriting GREEN→AMBER. Failing generate:api
# must RED and must not invoke UI test npm scripts. Missing Admin UI deps → npm ci
# first (fresh worktree); npm ci failure → RED, no UI tests.
NPM_REC_BIN="$TMP/bin-npm-record"
NPM_REC_LOG="$TMP/npm-calls.log"
mkdir -p "$NPM_REC_BIN"
: >"$NPM_REC_LOG"
cat >"$NPM_REC_BIN/npm" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
# Record npm argv (ci / run generate:api / run test:browser*).
printf '%s\n' "$*" >>"${FAKE_NPM_CALL_LOG:?}"
if [[ "${1:-}" == "ci" && "${FAKE_NPM_CI_FAIL:-0}" == "1" ]]; then
  echo "fake-npm: npm ci failed (test stub)" >&2
  exit 1
fi
if [[ "${1:-}" == "run" && "${2:-}" == "generate:api" && "${FAKE_NPM_GENERATE_FAIL:-0}" == "1" ]]; then
  echo "fake-npm: generate:api failed (test stub)" >&2
  exit 1
fi
exit 0
EOF
chmod +x "$NPM_REC_BIN/npm"
# stack_up: curl -sf http://127.0.0.1:9080/... && curl -sf http://127.0.0.1:8084/...
cat >"$NPM_REC_BIN/curl" <<'EOF'
#!/usr/bin/env bash
exit 0
EOF
chmod +x "$NPM_REC_BIN/curl"

PW_SKIP=(
  --skip preflight --skip unit-tests --skip clean-start --skip post-clean-health
  --skip c1-rate-limit
  --skip functional-tests --skip elective-tests
  --skip churn-init --skip churn --skip health
)

# Seed the full gate HA_REPLICAS set (harness all_healthy only covers admin-api-1/2).
seed_gate_replicas_healthy() {
  local n
  for n in ezkey-admin-api-1 ezkey-admin-api-2 \
           ezkey-auth-api-1 ezkey-auth-api-2 \
           ezkey-integration-api-1 ezkey-integration-api-2 \
           ezkey-crypto-api-ha; do
    set_replica "$n" running healthy 0
  done
}

# Hide/restore Orval so the gate sees missing Admin UI deps without moving
# the whole node_modules tree. Keep the backup beside .bin (not under $TMP)
# and restore on EXIT so a failed assertion cannot leave Orval missing.
# CI checkouts often have no ezkey-admin-ui/node_modules — seed a stub Orval
# for the "deps present" cases, then remove only that stub on EXIT.
ORVAL_BIN="$ROOT/ezkey-admin-ui/node_modules/.bin/orval"
ORVAL_HIDE=""
STUB_ORVAL=0
ensure_admin_ui_deps_present_for_test() {
  mkdir -p "$(dirname "$ORVAL_BIN")"
  if [[ ! -e "$ORVAL_BIN" && ! -L "$ORVAL_BIN" ]]; then
    printf '#!/bin/sh\nexit 0\n' >"$ORVAL_BIN"
    chmod +x "$ORVAL_BIN"
    STUB_ORVAL=1
  fi
}
cleanup_stub_admin_ui_orval() {
  if [[ "${STUB_ORVAL:-0}" -eq 1 ]]; then
    rm -f "$ORVAL_BIN"
    rmdir "$(dirname "$ORVAL_BIN")" 2>/dev/null || true
    rmdir "$ROOT/ezkey-admin-ui/node_modules" 2>/dev/null || true
    STUB_ORVAL=0
  fi
}
hide_admin_ui_orval() {
  ORVAL_HIDE=""
  if [[ -e "$ORVAL_BIN" || -L "$ORVAL_BIN" ]]; then
    ORVAL_HIDE="${ORVAL_BIN}.__qg_ha_bak"
    mv "$ORVAL_BIN" "$ORVAL_HIDE"
  fi
}
restore_admin_ui_orval() {
  if [[ -n "${ORVAL_HIDE:-}" && -e "$ORVAL_HIDE" ]]; then
    mkdir -p "$(dirname "$ORVAL_BIN")"
    mv "$ORVAL_HIDE" "$ORVAL_BIN"
    ORVAL_HIDE=""
  fi
  # Stale backup from a killed prior run.
  if [[ -e "${ORVAL_BIN}.__qg_ha_bak" && ! -e "$ORVAL_BIN" ]]; then
    mv "${ORVAL_BIN}.__qg_ha_bak" "$ORVAL_BIN"
  fi
}
trap 'restore_admin_ui_orval; cleanup_stub_admin_ui_orval; rm -rf "$TMP"' EXIT

# 12a) deps present → no npm ci; generate:api runs before UI test npm scripts.
ensure_admin_ui_deps_present_for_test
seed_gate_replicas_healthy
: >"$NPM_REC_LOG"
PW_OK_OUT="$TMP/playwright-orval-ok"
set +e
(
  cd "$ROOT"
  FAKE_NPM_CALL_LOG="$NPM_REC_LOG" PATH="$NPM_REC_BIN:$PATH" \
    ./scripts/quality-gate.sh "${PW_SKIP[@]}" \
    >"$PW_OK_OUT.log" 2>&1
)
pw_ok_ec=$?
set -e
# Skipped phases → exit 4 when playwright GREEN; RED would be 1.
[[ "$pw_ok_ec" -eq 4 || "$pw_ok_ec" -eq 0 ]] \
  && echo "ok - playwright+Orval regen → exit $pw_ok_ec (not NO-GO)" && pass=$((pass+1)) \
  || { echo "not ok - playwright+Orval regen unexpected exit $pw_ok_ec"; fail=$((fail+1)); \
       cat "$PW_OK_OUT.log" || true; cat "$NPM_REC_LOG" || true; }
PW_OK_RUN="$(sed -n 's/.*run dir: //p' "$PW_OK_OUT.log" | head -1)"
[[ -n "$PW_OK_RUN" && -f "$PW_OK_RUN/phases.tsv" ]] \
  && grep -E $'^playwright\tGREEN\t' "$PW_OK_RUN/phases.tsv" >/dev/null \
  && echo "ok - playwright phase GREEN after generate:api" && pass=$((pass+1)) \
  || { echo "not ok - playwright phase GREEN after generate:api"; fail=$((fail+1)); \
       echo "run_dir=${PW_OK_RUN:-missing}"; cat "$PW_OK_OUT.log" || true; \
       [[ -n "${PW_OK_RUN:-}" ]] && cat "$PW_OK_RUN/phases/playwright.log" 2>/dev/null || true; \
       [[ -n "${PW_OK_RUN:-}" ]] && cat "$PW_OK_RUN/phases.tsv" 2>/dev/null || true; }
# First npm run must be generate:api; a UI-test script must appear later.
gen_line="$(grep -nE '^run generate:api([[:space:]]|$)' "$NPM_REC_LOG" | head -1 | cut -d: -f1)"
ui_line="$(grep -nE '^run test:browser' "$NPM_REC_LOG" | head -1 | cut -d: -f1)"
[[ -n "$gen_line" && -n "$ui_line" && "$gen_line" -lt "$ui_line" ]] \
  && echo "ok - generate:api before test:browser* (lines $gen_line < $ui_line)" && pass=$((pass+1)) \
  || { echo "not ok - generate:api before test:browser* (gen=$gen_line ui=$ui_line)"; fail=$((fail+1)); \
       cat "$NPM_REC_LOG" || true; }
grep -E '^ci([[:space:]]|$)' "$NPM_REC_LOG" >/dev/null \
  && { echo "not ok - deps present must not run npm ci"; fail=$((fail+1)); cat "$NPM_REC_LOG"; } \
  || { echo "ok - deps present → no npm ci"; pass=$((pass+1)); }

# 12b) failing generate:api → RED; UI tests never invoked.
seed_gate_replicas_healthy
: >"$NPM_REC_LOG"
PW_FAIL_OUT="$TMP/playwright-orval-fail"
set +e
(
  cd "$ROOT"
  FAKE_NPM_CALL_LOG="$NPM_REC_LOG" FAKE_NPM_GENERATE_FAIL=1 PATH="$NPM_REC_BIN:$PATH" \
    ./scripts/quality-gate.sh "${PW_SKIP[@]}" \
    >"$PW_FAIL_OUT.log" 2>&1
)
pw_fail_ec=$?
set -e
assert_eq "$pw_fail_ec" "1" "generate:api fail → exit 1 (NO-GO)"
PW_FAIL_RUN="$(sed -n 's/.*run dir: //p' "$PW_FAIL_OUT.log" | head -1)"
[[ -n "$PW_FAIL_RUN" && -f "$PW_FAIL_RUN/phases.tsv" ]] \
  && grep -E $'^playwright\tRED\t' "$PW_FAIL_RUN/phases.tsv" >/dev/null \
  && echo "ok - generate:api fail → playwright RED" && pass=$((pass+1)) \
  || { echo "not ok - generate:api fail → playwright RED"; fail=$((fail+1)); \
       echo "run_dir=${PW_FAIL_RUN:-missing}"; cat "$PW_FAIL_OUT.log" || true; }
[[ -n "$PW_FAIL_RUN" && -f "$PW_FAIL_RUN/phases/playwright.log" ]] \
  && grep -q 'refusing Playwright with a stale Orval client' "$PW_FAIL_RUN/phases/playwright.log" \
  && echo "ok - generate:api fail → clear stale-client note in log" && pass=$((pass+1)) \
  || { echo "not ok - generate:api fail → clear stale-client note in log"; fail=$((fail+1)); \
       [[ -n "${PW_FAIL_RUN:-}" ]] && cat "$PW_FAIL_RUN/phases/playwright.log" 2>/dev/null || true; }
grep -E '^run test:browser' "$NPM_REC_LOG" >/dev/null \
  && { echo "not ok - generate:api fail must not run test:browser*"; fail=$((fail+1)); cat "$NPM_REC_LOG"; } \
  || { echo "ok - generate:api fail → no test:browser*"; pass=$((pass+1)); }
grep -E '^run generate:api([[:space:]]|$)' "$NPM_REC_LOG" >/dev/null \
  && echo "ok - generate:api was attempted before abort" && pass=$((pass+1)) \
  || { echo "not ok - generate:api was attempted before abort"; fail=$((fail+1)); cat "$NPM_REC_LOG"; }

# 12c) deps missing → npm ci ok → generate:api (and UI tests) run.
seed_gate_replicas_healthy
: >"$NPM_REC_LOG"
hide_admin_ui_orval
PW_CI_OK_OUT="$TMP/playwright-npm-ci-ok"
set +e
(
  cd "$ROOT"
  FAKE_NPM_CALL_LOG="$NPM_REC_LOG" PATH="$NPM_REC_BIN:$PATH" \
    ./scripts/quality-gate.sh "${PW_SKIP[@]}" \
    >"$PW_CI_OK_OUT.log" 2>&1
)
pw_ci_ok_ec=$?
set -e
restore_admin_ui_orval
[[ "$pw_ci_ok_ec" -eq 4 || "$pw_ci_ok_ec" -eq 0 ]] \
  && echo "ok - deps missing + npm ci ok → exit $pw_ci_ok_ec (not NO-GO)" && pass=$((pass+1)) \
  || { echo "not ok - deps missing + npm ci ok unexpected exit $pw_ci_ok_ec"; fail=$((fail+1)); \
       cat "$PW_CI_OK_OUT.log" || true; cat "$NPM_REC_LOG" || true; }
PW_CI_OK_RUN="$(sed -n 's/.*run dir: //p' "$PW_CI_OK_OUT.log" | head -1)"
[[ -n "$PW_CI_OK_RUN" && -f "$PW_CI_OK_RUN/phases.tsv" ]] \
  && grep -E $'^playwright\tGREEN\t' "$PW_CI_OK_RUN/phases.tsv" >/dev/null \
  && echo "ok - deps missing + npm ci ok → playwright GREEN" && pass=$((pass+1)) \
  || { echo "not ok - deps missing + npm ci ok → playwright GREEN"; fail=$((fail+1)); \
       echo "run_dir=${PW_CI_OK_RUN:-missing}"; cat "$PW_CI_OK_OUT.log" || true; \
       [[ -n "${PW_CI_OK_RUN:-}" ]] && cat "$PW_CI_OK_RUN/phases/playwright.log" 2>/dev/null || true; }
[[ -n "$PW_CI_OK_RUN" && -f "$PW_CI_OK_RUN/phases/playwright.log" ]] \
  && grep -q 'npm ci (Admin UI deps missing)' "$PW_CI_OK_RUN/phases/playwright.log" \
  && echo "ok - deps missing → npm ci logged to phase log" && pass=$((pass+1)) \
  || { echo "not ok - deps missing → npm ci logged to phase log"; fail=$((fail+1)); \
       [[ -n "${PW_CI_OK_RUN:-}" ]] && cat "$PW_CI_OK_RUN/phases/playwright.log" 2>/dev/null || true; }
ci_line="$(grep -nE '^ci([[:space:]]|$)' "$NPM_REC_LOG" | head -1 | cut -d: -f1)"
gen_line="$(grep -nE '^run generate:api([[:space:]]|$)' "$NPM_REC_LOG" | head -1 | cut -d: -f1)"
ui_line="$(grep -nE '^run test:browser' "$NPM_REC_LOG" | head -1 | cut -d: -f1)"
[[ -n "$ci_line" && -n "$gen_line" && "$ci_line" -lt "$gen_line" ]] \
  && echo "ok - npm ci before generate:api (lines $ci_line < $gen_line)" && pass=$((pass+1)) \
  || { echo "not ok - npm ci before generate:api (ci=$ci_line gen=$gen_line)"; fail=$((fail+1)); \
       cat "$NPM_REC_LOG" || true; }
[[ -n "$gen_line" && -n "$ui_line" && "$gen_line" -lt "$ui_line" ]] \
  && echo "ok - deps missing path: generate:api before test:browser*" && pass=$((pass+1)) \
  || { echo "not ok - deps missing path: generate:api before test:browser*"; fail=$((fail+1)); \
       cat "$NPM_REC_LOG" || true; }

# 12d) npm ci fails → RED; UI tests never invoked (nor generate:api).
seed_gate_replicas_healthy
: >"$NPM_REC_LOG"
hide_admin_ui_orval
PW_CI_FAIL_OUT="$TMP/playwright-npm-ci-fail"
set +e
(
  cd "$ROOT"
  FAKE_NPM_CALL_LOG="$NPM_REC_LOG" FAKE_NPM_CI_FAIL=1 PATH="$NPM_REC_BIN:$PATH" \
    ./scripts/quality-gate.sh "${PW_SKIP[@]}" \
    >"$PW_CI_FAIL_OUT.log" 2>&1
)
pw_ci_fail_ec=$?
set -e
restore_admin_ui_orval
assert_eq "$pw_ci_fail_ec" "1" "npm ci fail → exit 1 (NO-GO)"
PW_CI_FAIL_RUN="$(sed -n 's/.*run dir: //p' "$PW_CI_FAIL_OUT.log" | head -1)"
[[ -n "$PW_CI_FAIL_RUN" && -f "$PW_CI_FAIL_RUN/phases.tsv" ]] \
  && grep -E $'^playwright\tRED\t' "$PW_CI_FAIL_RUN/phases.tsv" >/dev/null \
  && echo "ok - npm ci fail → playwright RED" && pass=$((pass+1)) \
  || { echo "not ok - npm ci fail → playwright RED"; fail=$((fail+1)); \
       echo "run_dir=${PW_CI_FAIL_RUN:-missing}"; cat "$PW_CI_FAIL_OUT.log" || true; }
[[ -n "$PW_CI_FAIL_RUN" && -f "$PW_CI_FAIL_RUN/phases/playwright.log" ]] \
  && grep -q 'FATAL: npm ci failed in ezkey-admin-ui' "$PW_CI_FAIL_RUN/phases/playwright.log" \
  && echo "ok - npm ci fail → clear FATAL in phase log" && pass=$((pass+1)) \
  || { echo "not ok - npm ci fail → clear FATAL in phase log"; fail=$((fail+1)); \
       [[ -n "${PW_CI_FAIL_RUN:-}" ]] && cat "$PW_CI_FAIL_RUN/phases/playwright.log" 2>/dev/null || true; }
grep -E '^ci([[:space:]]|$)' "$NPM_REC_LOG" >/dev/null \
  && echo "ok - npm ci was attempted before abort" && pass=$((pass+1)) \
  || { echo "not ok - npm ci was attempted before abort"; fail=$((fail+1)); cat "$NPM_REC_LOG"; }
grep -E '^run generate:api([[:space:]]|$)' "$NPM_REC_LOG" >/dev/null \
  && { echo "not ok - npm ci fail must not run generate:api"; fail=$((fail+1)); cat "$NPM_REC_LOG"; } \
  || { echo "ok - npm ci fail → no generate:api"; pass=$((pass+1)); }
grep -E '^run test:browser' "$NPM_REC_LOG" >/dev/null \
  && { echo "not ok - npm ci fail must not run test:browser*"; fail=$((fail+1)); cat "$NPM_REC_LOG"; } \
  || { echo "ok - npm ci fail → no test:browser*"; pass=$((pass+1)); }

# 13) Gate C1 (#912) overlay hygiene: deploy grep guard + threshold/env sync +
# prod-safe refusal + fail-closed phase on guard fail. No live Docker recreate.
REPO_ROOT="$ROOT"

if quality_gate_assert_gate_c1_overlay_not_in_deploy; then
  echo "ok - gate-c1 overlay not referenced from tracked compose/.env (excl. ezkey-tests/)" && pass=$((pass+1))
else
  echo "not ok - gate-c1 overlay not referenced from tracked compose/.env (excl. ezkey-tests/)"; fail=$((fail+1))
fi

# Threshold properties must match compose overlay env (no silent drift).
C1_PROPS="$ROOT/ezkey-tests/gate-c1/rate-limit-thresholds.properties"
C1_YML="$ROOT/ezkey-tests/gate-c1/docker-compose.ha.gate-c1-test.yml"
C1_CP="$ROOT/ezkey-tests/src/test/resources/gate-c1/rate-limit-thresholds.properties"
[[ -f "$C1_PROPS" && -f "$C1_YML" && -f "$C1_CP" ]] \
  && echo "ok - gate-c1 overlay + thresholds files present" && pass=$((pass+1)) \
  || { echo "not ok - gate-c1 overlay + thresholds files present"; fail=$((fail+1)); }
cmp -s "$C1_PROPS" "$C1_CP" \
  && echo "ok - gate-c1 thresholds classpath copy matches canon" && pass=$((pass+1)) \
  || { echo "not ok - gate-c1 thresholds classpath copy matches canon"; fail=$((fail+1)); }

prop_val() { grep -E "^$1=" "$C1_PROPS" | head -1 | cut -d= -f2-; }
yml_val() { grep -E "^[[:space:]]*$1:" "$C1_YML" | head -1 | sed -E 's/.*:[[:space:]]*"?([^"]*)"?/\1/'; }
for pair in \
  "ezkey.rate-limit.enabled=EZKEY_RATE_LIMIT_ENABLED" \
  "ezkey.rate-limit.respond.requests=EZKEY_RATE_LIMIT_RESPOND_REQUESTS" \
  "ezkey.rate-limit.respond.window-minutes=EZKEY_RATE_LIMIT_RESPOND_WINDOW_MINUTES" \
  "ezkey.rate-limit.respond.fail-ip-requests=EZKEY_RATE_LIMIT_RESPOND_FAIL_IP_REQUESTS" \
  "ezkey.rate-limit.pending.fail-ip-requests=EZKEY_RATE_LIMIT_PENDING_FAIL_IP_REQUESTS"
do
  pk="${pair%%=*}"
  yk="${pair#*=}"
  pv="$(prop_val "$pk")"
  yv="$(yml_val "$yk")"
  [[ "$pv" == "$yv" ]] \
    && echo "ok - gate-c1 sync $pk=$pv" && pass=$((pass+1)) \
    || { echo "not ok - gate-c1 sync $pk (props=$pv yml=$yv)"; fail=$((fail+1)); }
done

# Overlay must not mention admin rate-limit / Actuator relaxation.
grep -Ei 'admin\.rate-limit|ADMIN_RATE_LIMIT|management\.endpoints\.web\.exposure' "$C1_YML" >/dev/null \
  && { echo "not ok - gate-c1 overlay must not touch AdminRateLimitFilter / Actuator exposure"; fail=$((fail+1)); } \
  || { echo "ok - gate-c1 overlay Auth-only (no Admin/Actuator relax)"; pass=$((pass+1)); }

PROD_SAFE=true
if quality_gate_assert_gate_c1_not_with_prod_safe 2>/dev/null; then
  echo "not ok - gate-c1 must refuse PROD_SAFE"; fail=$((fail+1))
else
  echo "ok - gate-c1 refuses PROD_SAFE" && pass=$((pass+1))
fi
unset PROD_SAFE
SPRING_PROFILES_ACTIVE=docker
if quality_gate_assert_gate_c1_not_with_prod_safe 2>/dev/null; then
  echo "not ok - gate-c1 must refuse profiles without docker-test (docker only)"; fail=$((fail+1))
else
  echo "ok - gate-c1 refuses profiles without docker-test (docker only)" && pass=$((pass+1))
fi
SPRING_PROFILES_ACTIVE=docker,docker-dev
if quality_gate_assert_gate_c1_not_with_prod_safe 2>/dev/null; then
  echo "not ok - gate-c1 must refuse docker,docker-dev (no docker-test)"; fail=$((fail+1))
else
  echo "ok - gate-c1 refuses docker,docker-dev (no docker-test)" && pass=$((pass+1))
fi
SPRING_PROFILES_ACTIVE=docker,docker-dev,docker-test
if quality_gate_assert_gate_c1_not_with_prod_safe; then
  echo "ok - gate-c1 allows docker,docker-dev,docker-test" && pass=$((pass+1))
else
  echo "not ok - gate-c1 allows docker,docker-dev,docker-test"; fail=$((fail+1))
fi
unset SPRING_PROFILES_ACTIVE

# Negative: tracked compose outside ezkey-tests/ that mentions gate-c1 must trip the guard.
FAKE_DEPLOY="$TMP/fake-deploy-ref"
rm -rf "$FAKE_DEPLOY"
mkdir -p "$FAKE_DEPLOY/scripts/lab"
echo 'include: ezkey-tests/gate-c1/docker-compose.ha.gate-c1-test.yml' \
  >"$FAKE_DEPLOY/scripts/lab/docker-compose.yml"
(
  cd "$FAKE_DEPLOY"
  git init -q
  git add scripts/lab/docker-compose.yml
)
REPO_ROOT="$FAKE_DEPLOY"
if quality_gate_assert_gate_c1_overlay_not_in_deploy 2>/dev/null; then
  echo "not ok - gate-c1 deploy grep guard must RED on planted scripts/lab reference"; fail=$((fail+1))
else
  echo "ok - gate-c1 deploy grep guard detects planted scripts/lab reference" && pass=$((pass+1))
fi
REPO_ROOT="$ROOT"

# B1: forced guard fail → c1-rate-limit phase RED (fail-closed; no overlay-on).
# Fake curl satisfies stack_up; other phases skipped.
C1_GUARD_BIN="$TMP/bin-c1-guard"
mkdir -p "$C1_GUARD_BIN"
cat >"$C1_GUARD_BIN/curl" <<'EOF'
#!/usr/bin/env bash
exit 0
EOF
chmod +x "$C1_GUARD_BIN/curl"
seed_gate_replicas_healthy
C1_GUARD_OUT="$TMP/c1-guard-fail-run"
set +e
(
  cd "$ROOT"
  QUALITY_GATE_C1_FORCE_GUARD_FAIL=1 PATH="$C1_GUARD_BIN:$PATH" \
    ./scripts/quality-gate.sh \
      --skip preflight --skip unit-tests --skip clean-start --skip post-clean-health \
      --skip functional-tests --skip elective-tests --skip playwright \
      --skip churn-init --skip churn --skip health \
      >"$C1_GUARD_OUT.log" 2>&1
)
c1_guard_ec=$?
set -e
assert_eq "$c1_guard_ec" "1" "forced gate-c1 guard fail → exit 1 (NO-GO)"
C1_GUARD_RUN="$(sed -n 's/.*run dir: //p' "$C1_GUARD_OUT.log" | head -1)"
[[ -n "$C1_GUARD_RUN" && -f "$C1_GUARD_RUN/phases.tsv" ]] \
  && grep -E $'^c1-rate-limit\tRED\t' "$C1_GUARD_RUN/phases.tsv" >/dev/null \
  && echo "ok - forced guard fail → c1-rate-limit RED" && pass=$((pass+1)) \
  || { echo "not ok - forced guard fail → c1-rate-limit RED"; fail=$((fail+1)); \
       echo "run_dir=${C1_GUARD_RUN:-missing}"; cat "$C1_GUARD_OUT.log" || true; \
       [[ -n "${C1_GUARD_RUN:-}" ]] && cat "$C1_GUARD_RUN/phases.tsv" 2>/dev/null || true; }
[[ -n "$C1_GUARD_RUN" && -f "$C1_GUARD_RUN/phases/c1-rate-limit.log" ]] \
  && grep -q 'forced fail (test hook)' "$C1_GUARD_RUN/phases/c1-rate-limit.log" \
  && echo "ok - forced guard fail logged in c1-rate-limit phase" && pass=$((pass+1)) \
  || { echo "not ok - forced guard fail logged in c1-rate-limit phase"; fail=$((fail+1)); \
       [[ -n "${C1_GUARD_RUN:-}" ]] && cat "$C1_GUARD_RUN/phases/c1-rate-limit.log" 2>/dev/null || true; }

# 14) JavaMelody expected-error cap for integration cancel:
# <=15/16 stays GREEN; over-cap stays RED (no endpoint exclusion). Rows use the names JavaMelody
# really reports: `path METHOD`, digits and UUIDs replaced by `$` (http-transform-pattern).
JM_THR="$TMP/jm-thresholds.json"
cat >"$JM_THR" <<'EOF'
{
  "javamelody": {
    "maxAgeSeconds": 600,
    "topHttpMeanMs": { "amber": 200, "red": 1000 },
    "topHttpMaxMs": { "amber": 5000, "red": 30000 },
    "httpErrorPct": { "amber": 5.0, "red": 15.0, "minHits": 20 },
    "httpErrorPctExclusions": {
      "pattern": "^Error\\d+",
      "justification": "test fixture"
    },
    "httpErrorPctExpectedErrors": [
      {
        "pattern": "^POST /api/v1/auth-attempts/[^/]+/cancel$",
        "maxErrors": 15,
        "perHits": 16,
        "justification": "test fixture"
      }
    ]
  },
  "containers": {}
}
EOF
JM_FIXTURE="$TMP/jm-fixture"
mkdir -p "$JM_FIXTURE/raw"
printf '{"capturedAt":"%s"}\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" >"$JM_FIXTURE/raw/snapshot-meta.json"

mk_jm_fixture() {
  local error_pct="$1"
  cat >"$JM_FIXTURE/javamelody.curated.json" <<EOF
{
  "ranked": {
    "admin-api": { "http": [], "sql": [] },
    "auth-api": { "http": [], "sql": [] },
    "integration-api": {
      "http": [
        {
          "name": "${JM_CANCEL_NAME:-/api/v\$/auth-attempts/\$/cancel POST}",
          "hits": 64,
          "mean": 12,
          "maximum": 33,
          "errorRatePct": ${error_pct}
        }
      ],
      "sql": []
    }
  },
  "perApp": {
    "admin-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } },
    "auth-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } },
    "integration-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } }
  }
}
EOF
}

read_http_error_verdict() {
  node -e 'const fs=require("fs"); const j=JSON.parse(fs.readFileSync(process.argv[1],"utf8")); const c=(j.checks||[]).find((x)=>x.id==="jm.integration-api.httpErrorPct"); console.log(c?c.verdict:"MISSING");' "$1"
}

JM_OK_OUT="$TMP/jm-cap-ok"
mk_jm_fixture 93.75
set +e
node "$ROOT/scripts/stack-health-check.mjs" \
  --output-dir "$JM_OK_OUT" \
  --jm-dir "$JM_FIXTURE" \
  --jm-ok 1 \
  --thresholds "$JM_THR" \
  --allowlist "$ROOT/config/quality-gate/log-allowlist.txt" \
  >"$TMP/jm-cap-ok.log" 2>&1
jm_ok_ec=$?
set -e
[[ "$jm_ok_ec" -eq 0 || "$jm_ok_ec" -eq 1 ]] \
  && echo "ok - stack-health-check completed for cap-at-limit fixture" && pass=$((pass+1)) \
  || { echo "not ok - stack-health-check completed for cap-at-limit fixture (ec=$jm_ok_ec)"; fail=$((fail+1)); cat "$TMP/jm-cap-ok.log" || true; }
jm_ok_verdict="$(read_http_error_verdict "$JM_OK_OUT/health.json")"
assert_eq "$jm_ok_verdict" "GREEN" "15/16 cancel error rate scores GREEN on jm.integration-api.httpErrorPct"

JM_OVER_OUT="$TMP/jm-cap-over"
mk_jm_fixture 100
set +e
node "$ROOT/scripts/stack-health-check.mjs" \
  --output-dir "$JM_OVER_OUT" \
  --jm-dir "$JM_FIXTURE" \
  --jm-ok 1 \
  --thresholds "$JM_THR" \
  --allowlist "$ROOT/config/quality-gate/log-allowlist.txt" \
  >"$TMP/jm-cap-over.log" 2>&1
jm_over_ec=$?
set -e
assert_eq "$jm_over_ec" "1" "over-cap cancel error rate still yields RED"
jm_over_verdict="$(read_http_error_verdict "$JM_OVER_OUT/health.json")"
assert_eq "$jm_over_verdict" "RED" "over-cap cancel error rate scores RED on jm.integration-api.httpErrorPct"

# The #1448 exemption in the real thresholds matches the real JavaMelody name too.
JM_REAL_CAP_OUT="$TMP/jm-cap-real-thresholds"
mk_jm_fixture 93.75
set +e
node "$ROOT/scripts/stack-health-check.mjs" \
  --output-dir "$JM_REAL_CAP_OUT" \
  --jm-dir "$JM_FIXTURE" \
  --jm-ok 1 \
  --thresholds "$ROOT/config/quality-gate/thresholds.json" \
  --allowlist "$ROOT/config/quality-gate/log-allowlist.txt" \
  >"$TMP/jm-cap-real-thresholds.log" 2>&1
set -e
assert_eq "$(read_http_error_verdict "$JM_REAL_CAP_OUT/health.json")" "GREEN" \
  "real thresholds: 15/16 errors on '/api/v\$/auth-attempts/\$/cancel POST' fall under the #1448 cap"

# The same JavaMelody name exists on admin-api. The #1448 cap is integration-api only, so 93.75%
# there stays RED while integration-api stays exempt (#1603).
mk_cancel_both_fixture() {
  cat >"$JM_FIXTURE/javamelody.curated.json" <<'EOF'
{
  "ranked": {
    "admin-api": {
      "http": [
        { "name": "/api/v$/auth-attempts/$/cancel POST", "hits": 64, "mean": 12, "maximum": 33, "errorRatePct": 93.75 }
      ],
      "sql": []
    },
    "auth-api": { "http": [], "sql": [] },
    "integration-api": {
      "http": [
        { "name": "/api/v$/auth-attempts/$/cancel POST", "hits": 64, "mean": 12, "maximum": 33, "errorRatePct": 93.75 }
      ],
      "sql": []
    }
  },
  "perApp": {
    "admin-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } },
    "auth-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } },
    "integration-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } }
  }
}
EOF
}

read_named_verdict() {
  node -e 'const fs=require("fs"); const j=JSON.parse(fs.readFileSync(process.argv[1],"utf8")); const c=(j.checks||[]).find((x)=>x.id===process.argv[2]); console.log(c?c.verdict:"MISSING");' "$1" "$2"
}

JM_BOTH_OUT="$TMP/jm-cap-both-apps"
mk_cancel_both_fixture
set +e
node "$ROOT/scripts/stack-health-check.mjs" \
  --output-dir "$JM_BOTH_OUT" \
  --jm-dir "$JM_FIXTURE" \
  --jm-ok 1 \
  --thresholds "$ROOT/config/quality-gate/thresholds.json" \
  --allowlist "$ROOT/config/quality-gate/log-allowlist.txt" \
  >"$TMP/jm-cap-both-apps.log" 2>&1
set -e
assert_eq "$(read_named_verdict "$JM_BOTH_OUT/health.json" jm.admin-api.httpErrorPct)" "RED" \
  "real thresholds: 15/16 errors on admin-api '/api/v\$/auth-attempts/\$/cancel POST' stay RED"
assert_eq "$(read_named_verdict "$JM_BOTH_OUT/health.json" jm.integration-api.httpErrorPct)" "GREEN" \
  "real thresholds: the same row on integration-api stays under the #1448 cap"

# The `METHOD path` form (older collectors, hand-written fixtures) still matches.
JM_METHOD_FIRST_OUT="$TMP/jm-cap-method-first"
JM_CANCEL_NAME='POST /api/v1/auth-attempts/8f4e3f63-2b44-441f-a2ae-f56f68c8092b/cancel' mk_jm_fixture 93.75
set +e
node "$ROOT/scripts/stack-health-check.mjs" \
  --output-dir "$JM_METHOD_FIRST_OUT" \
  --jm-dir "$JM_FIXTURE" \
  --jm-ok 1 \
  --thresholds "$JM_THR" \
  --allowlist "$ROOT/config/quality-gate/log-allowlist.txt" \
  >"$TMP/jm-cap-method-first.log" 2>&1
set -e
assert_eq "$(read_http_error_verdict "$JM_METHOD_FIRST_OUT/health.json")" "GREEN" \
  "15/16 errors on 'POST /api/v1/auth-attempts/<uuid>/cancel' fall under the cap"

# 15) Per-route latency bands (#1603): long polls and floored login/cancel are scored on their
# own bands and leave the global ones; httpErrorPct still sees them. Row names are the real
# JavaMelody ones (`path METHOD`, `v$`); every band must produce its jm.*.route.* checks.
mk_route_fixture() {
  local wait_max="$1" login_mean="$2" wait_err="$3" cancel_mean="${4:-300}"
  cat >"$JM_FIXTURE/javamelody.curated.json" <<EOF
{
  "ranked": {
    "admin-api": {
      "http": [
        { "name": "/api/v\$/admin/auth/passwordless-wait POST", "hits": 40, "mean": 60000, "maximum": ${wait_max}, "errorRatePct": ${wait_err} },
        { "name": "/api/v\$/admin/auth/login POST", "hits": 40, "mean": ${login_mean}, "maximum": 2000, "errorRatePct": 0 },
        { "name": "/api/v\$/admin/auth/passwordless-cancel POST", "hits": 40, "mean": ${cancel_mean}, "maximum": 900, "errorRatePct": 0 },
        { "name": "/api/v\$/admin/tenants GET", "hits": 40, "mean": 50, "maximum": 400, "errorRatePct": 0 }
      ],
      "sql": []
    },
    "auth-api": { "http": [], "sql": [] },
    "integration-api": {
      "http": [
        { "name": "/api/v\$/auth-attempts/\$/wait GET", "hits": 40, "mean": 30000, "maximum": 121000, "errorRatePct": 0 }
      ],
      "sql": []
    }
  },
  "perApp": {
    "admin-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } },
    "auth-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } },
    "integration-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } }
  }
}
EOF
}

read_check_verdict() {
  node -e 'const fs=require("fs"); const j=JSON.parse(fs.readFileSync(process.argv[1],"utf8")); const c=(j.checks||[]).find((x)=>x.id===process.argv[2]); console.log(c?c.verdict:"MISSING");' "$1" "$2"
}

# An empty log dir keeps the JavaMelody band fixtures off whatever containers run on this host.
mkdir -p "$TMP/no-container-logs"
run_route_fixture() {
  set +e
  node "$ROOT/scripts/stack-health-check.mjs" \
    --output-dir "$1" \
    --jm-dir "$JM_FIXTURE" \
    --jm-ok 1 \
    --thresholds "$ROOT/config/quality-gate/thresholds.json" \
    --allowlist "$ROOT/config/quality-gate/log-allowlist.txt" \
    --container-log-dir "$TMP/no-container-logs" \
    >"$1.log" 2>&1
  set -e
}

JM_ROUTE_OK="$TMP/jm-route-ok"
mk_route_fixture 121000 300 0
run_route_fixture "$JM_ROUTE_OK"
assert_eq "$(read_check_verdict "$JM_ROUTE_OK/health.json" jm.admin-api.httpMean)" "GREEN" \
  "route bands: global admin httpMean ignores the long poll and the floored login"
assert_eq "$(read_check_verdict "$JM_ROUTE_OK/health.json" jm.admin-api.httpMax)" "GREEN" \
  "route bands: global admin httpMax ignores the long poll"
assert_eq "$(read_check_verdict "$JM_ROUTE_OK/health.json" jm.admin-api.route.long-poll.httpMax)" "GREEN" \
  "route bands: a 121 s passwordless-wait is GREEN on the long-poll band"
assert_eq "$(read_check_verdict "$JM_ROUTE_OK/health.json" jm.admin-api.route.long-poll.httpMean)" "MISSING" \
  "route bands: the long-poll band scores max only"
assert_eq "$(read_check_verdict "$JM_ROUTE_OK/health.json" jm.integration-api.route.long-poll.httpMax)" "GREEN" \
  "route bands: integration /wait uses the long-poll band"
assert_eq "$(read_check_verdict "$JM_ROUTE_OK/health.json" jm.admin-api.route.login.httpMean)" "GREEN" \
  "route bands: a 300 ms login mean is GREEN on the login band"
assert_eq "$(read_check_verdict "$JM_ROUTE_OK/health.json" jm.admin-api.route.login.httpMax)" "GREEN" \
  "route bands: the login band scores max too"
assert_eq "$(read_check_verdict "$JM_ROUTE_OK/health.json" jm.admin-api.route.cancel.httpMean)" "GREEN" \
  "route bands: a 300 ms passwordless-cancel mean is GREEN on the cancel band"
assert_eq "$(read_check_verdict "$JM_ROUTE_OK/health.json" jm.admin-api.route.cancel.httpMax)" "GREEN" \
  "route bands: the cancel band scores max too"

JM_ROUTE_RED="$TMP/jm-route-red"
mk_route_fixture 150000 1200 50 1100
run_route_fixture "$JM_ROUTE_RED"
assert_eq "$(read_check_verdict "$JM_ROUTE_RED/health.json" jm.admin-api.route.long-poll.httpMax)" "RED" \
  "route bands: a 150 s wait is RED on the long-poll band"
assert_eq "$(read_check_verdict "$JM_ROUTE_RED/health.json" jm.admin-api.route.login.httpMean)" "RED" \
  "route bands: a 1200 ms login mean is RED on the login band"
assert_eq "$(read_check_verdict "$JM_ROUTE_RED/health.json" jm.admin-api.httpErrorPct)" "RED" \
  "route bands: httpErrorPct still applies to the long-poll route"
assert_eq "$(read_check_verdict "$JM_ROUTE_RED/health.json" jm.admin-api.route.cancel.httpMean)" "RED" \
  "route bands: a 1100 ms passwordless-cancel mean is RED on the cancel band"

# 16) Post-clean SQL bands (#1644): one cold enrollment insert and startup partition DDL
# do not fail sqlMean/sqlMax. A repeated slow query still does. Values match the
# 2026-12-03 gate (insert 1x937 ms, create_monthly_partition max 1010 ms).
read_check_value() {
  node -e 'const fs=require("fs"); const j=JSON.parse(fs.readFileSync(process.argv[1],"utf8")); const c=(j.checks||[]).find((x)=>x.id===process.argv[2]); console.log(c?String(c.value):"MISSING");' "$1" "$2"
}

read_overall_verdict() {
  node -e 'const fs=require("fs"); const j=JSON.parse(fs.readFileSync(process.argv[1],"utf8")); console.log(j.verdict||"MISSING");' "$1"
}

read_sql_scored() {
  node -e 'const fs=require("fs"); const j=JSON.parse(fs.readFileSync(process.argv[1],"utf8")); const rows=j.javamelody?.perApp?.["admin-api"]?.topSql||[]; const row=rows.find((r)=>String(r.name||"").includes(process.argv[2])); console.log(row?(row.scored?"scored":"excluded"):"MISSING");' "$1" "$2"
}

read_sql_single_hit() {
  node -e 'const fs=require("fs"); const j=JSON.parse(fs.readFileSync(process.argv[1],"utf8")); const rows=j.javamelody?.perApp?.["admin-api"]?.topSql||[]; const row=rows.find((r)=>String(r.name||"").includes(process.argv[2])); console.log(row?(row.singleHit?"single-hit":"no"):"MISSING");' "$1" "$2"
}

read_check_band() {
  node -e 'const fs=require("fs"); const j=JSON.parse(fs.readFileSync(process.argv[1],"utf8")); const c=(j.checks||[]).find((x)=>x.id===process.argv[2]); console.log(c?String(c.amber)+","+String(c.red):"MISSING");' "$1" "$2"
}

mk_sql_band_fixture() {
  local repeated="$1"
  local insert_ms="${2:-937}"
  local repeated_row=""
  if [[ "$repeated" == "yes" ]]; then
    repeated_row='{ "name": "select a0_.api_key_id from ezkey_api_key a0_ where a0_.key_hash=?", "hits": 2, "mean": 250, "maximum": 1500 },'
  fi
  cat >"$JM_FIXTURE/javamelody.curated.json" <<EOF
{
  "ranked": {
    "admin-api": {
      "http": [],
      "sql": [
        { "name": "insert into ezkey_enrollment (enrollment_id, integration_id, enrollment_status) values (?, ?, ?)", "hits": 1, "mean": ${insert_ms}, "maximum": ${insert_ms} },
        { "name": "SELECT create_monthly_partition(?, ?, ?, ?)", "hits": 16, "mean": 74.56, "maximum": 1010 },
        { "name": "CREATE TABLE ezkey_audit_log_2027_03 PARTITION OF ezkey_audit_log FOR VALUES FROM (?) TO (?)", "hits": 4, "mean": 800, "maximum": 2000 },
        ${repeated_row}
        { "name": "select ezkey_admin0_.admin_id from ezkey_admin ezkey_admin0_ where ezkey_admin0_.admin_id=?", "hits": 30, "mean": 0.4, "maximum": 9 }
      ]
    },
    "auth-api": { "http": [], "sql": [] },
    "integration-api": { "http": [], "sql": [] }
  },
  "perApp": {
    "admin-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } },
    "auth-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } },
    "integration-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } }
  }
}
EOF
}

run_sql_band_fixture() {
  set +e
  node "$ROOT/scripts/stack-health-check.mjs" \
    --output-dir "$1" \
    --jm-dir "$JM_FIXTURE" \
    --jm-ok 1 \
    --thresholds "$ROOT/config/quality-gate/thresholds.json" \
    --allowlist "$ROOT/config/quality-gate/log-allowlist.txt" \
    --container-log-dir "$TMP/no-container-logs" \
    >"$1.log" 2>&1
  set -e
}

JM_SQL_COLD="$TMP/jm-sql-cold"
mk_sql_band_fixture no
run_sql_band_fixture "$JM_SQL_COLD"
assert_eq "$(read_check_verdict "$JM_SQL_COLD/health.json" jm.admin-api.sqlMean)" "GREEN" \
  "sql bands: one cold enrollment insert (1x937 ms) does not RED sqlMean"
assert_eq "$(read_check_value "$JM_SQL_COLD/health.json" jm.admin-api.sqlMean)" "0.4" \
  "sql bands: sqlMean is the repeated fast select (0.4), not the 937 ms insert"
assert_eq "$(read_check_verdict "$JM_SQL_COLD/health.json" jm.admin-api.sqlMax)" "GREEN" \
  "sql bands: create_monthly_partition max 1010 ms does not RED sqlMax"
assert_eq "$(read_check_value "$JM_SQL_COLD/health.json" jm.admin-api.sqlMax)" "9" \
  "sql bands: sqlMax is the repeated fast select (9), not the 1010 ms partition create"
assert_eq "$(read_sql_scored "$JM_SQL_COLD/health.json" "insert into ezkey_enrollment")" "excluded" \
  "sql bands: the 1-hit enrollment insert stays off sqlMean/sqlMax"
assert_eq "$(read_sql_single_hit "$JM_SQL_COLD/health.json" "insert into ezkey_enrollment")" "single-hit" \
  "sql bands: the 1-hit enrollment insert is on the single-hit band"
assert_eq "$(read_check_verdict "$JM_SQL_COLD/health.json" jm.admin-api.sqlSingleHit)" "AMBER" \
  "sql bands: one cold enrollment insert (1x937 ms) is AMBER on sqlSingleHit, not silent green"
assert_eq "$(read_check_value "$JM_SQL_COLD/health.json" jm.admin-api.sqlSingleHit)" "937" \
  "sql bands: sqlSingleHit reports the 937 ms insert"
assert_eq "$(read_check_band "$JM_SQL_COLD/health.json" jm.admin-api.sqlSingleHit)" "500,2000" \
  "sql bands: sqlSingleHit is AMBER at 500 ms and RED at 2000 ms"
assert_eq "$(read_overall_verdict "$JM_SQL_COLD/health.json")" "AMBER" \
  "sql bands: the cold-insert fixture verdict is AMBER"
assert_eq "$(read_sql_scored "$JM_SQL_COLD/health.json" "create_monthly_partition")" "excluded" \
  "sql bands: create_monthly_partition is excluded from sqlMean/sqlMax"
assert_eq "$(read_sql_single_hit "$JM_SQL_COLD/health.json" "create_monthly_partition")" "no" \
  "sql bands: create_monthly_partition is not on the single-hit band"
assert_eq "$(read_sql_scored "$JM_SQL_COLD/health.json" "CREATE TABLE ezkey_audit_log")" "excluded" \
  "sql bands: leading DDL is excluded from sqlMean/sqlMax"
assert_eq "$(read_sql_single_hit "$JM_SQL_COLD/health.json" "CREATE TABLE ezkey_audit_log")" "no" \
  "sql bands: leading DDL is not on the single-hit band"
grep -q 'not scored' "$JM_SQL_COLD/HEALTH.md" \
  && echo "ok - sql bands: HEALTH.md marks excluded SQL as not scored" && pass=$((pass+1)) \
  || { echo "not ok - sql bands: HEALTH.md marks excluded SQL as not scored"; fail=$((fail+1)); }
grep -q 'single-hit band' "$JM_SQL_COLD/HEALTH.md" \
  && echo "ok - sql bands: HEALTH.md marks the cold insert on the single-hit band" && pass=$((pass+1)) \
  || { echo "not ok - sql bands: HEALTH.md marks the cold insert on the single-hit band"; fail=$((fail+1)); }

JM_SQL_SINGLE_RED="$TMP/jm-sql-single-red"
mk_sql_band_fixture no 2000
run_sql_band_fixture "$JM_SQL_SINGLE_RED"
assert_eq "$(read_check_verdict "$JM_SQL_SINGLE_RED/health.json" jm.admin-api.sqlSingleHit)" "RED" \
  "sql bands: a 2000 ms single-hit statement is RED"
assert_eq "$(read_check_verdict "$JM_SQL_SINGLE_RED/health.json" jm.admin-api.sqlMean)" "GREEN" \
  "sql bands: a single-hit RED does not move sqlMean"

JM_SQL_REPEATED="$TMP/jm-sql-repeated"
mk_sql_band_fixture yes
run_sql_band_fixture "$JM_SQL_REPEATED"
assert_eq "$(read_check_verdict "$JM_SQL_REPEATED/health.json" jm.admin-api.sqlMean)" "RED" \
  "sql bands: a repeated slow query (2 hits, mean 250 ms) still RED sqlMean"
assert_eq "$(read_check_value "$JM_SQL_REPEATED/health.json" jm.admin-api.sqlMean)" "250" \
  "sql bands: repeated slow query drives sqlMean"
assert_eq "$(read_check_verdict "$JM_SQL_REPEATED/health.json" jm.admin-api.sqlMax)" "RED" \
  "sql bands: a repeated slow query (2 hits, max 1500 ms) still RED sqlMax"
assert_eq "$(read_sql_scored "$JM_SQL_REPEATED/health.json" "ezkey_api_key")" "scored" \
  "sql bands: the repeated slow query is scored"
assert_eq "$(read_check_verdict "$JM_SQL_REPEATED/health.json" jm.admin-api.sqlSingleHit)" "AMBER" \
  "sql bands: the repeated slow query stays off sqlSingleHit; the 937 ms insert stays AMBER"
assert_eq "$(read_check_value "$JM_SQL_REPEATED/health.json" jm.admin-api.sqlSingleHit)" "937" \
  "sql bands: sqlSingleHit is still the 937 ms insert when a repeated query is present"

# 17) PostgreSQL deadlock lines are their own check (#1656). A relieved SQL band
# (the #1645 one-shot / partition-DDL relief) and an allowlisted ERROR signature
# must not hide `deadlock detected` / 40P01.
DL_THR="$TMP/deadlock-thresholds.json"
node -e '
const fs = require("fs");
const data = JSON.parse(fs.readFileSync(process.argv[1], "utf8"));
data.javamelody = data.javamelody || {};
data.javamelody.topSqlMeanMs = { amber: 100000, red: 100000 };
data.javamelody.topSqlMaxMs = { amber: 100000, red: 100000 };
const band = (data.containers || {}).postgresDeadlock;
if (!band || band.amber !== 1 || band.red !== 1) {
  console.error("thresholds.json postgresDeadlock must be amber 1 / red 1, got " + JSON.stringify(band));
  process.exit(1);
}
const lockBand = (data.containers || {}).postgresLockWait;
if (!lockBand || lockBand.amber !== 1 || lockBand.red !== 1) {
  console.error("thresholds.json postgresLockWait must be amber 1 / red 1, got " + JSON.stringify(lockBand));
  process.exit(1);
}
const single = (data.javamelody || {}).topSqlSingleHitMs;
if (!single || single.amber !== 500 || single.red !== 2000) {
  console.error("thresholds.json topSqlSingleHitMs must be amber 500 / red 2000, got " + JSON.stringify(single));
  process.exit(1);
}
fs.writeFileSync(process.argv[2], JSON.stringify(data));
' "$ROOT/config/quality-gate/thresholds.json" "$DL_THR"
DL_DIR="$TMP/deadlock-logs"
mkdir -p "$DL_DIR"
cat >"$DL_DIR/ezkey-postgres.log" <<'EOF'
ERROR:  deadlock detected
DETAIL: Process 42 waits for AccessExclusiveLock on relation ezkey_audit_log. SQLSTATE 40P01
EOF
cat >"$DL_DIR/ezkey-admin-api.log" <<'EOF'
ERROR deadlock detected mentioned only in the application log
EOF
cat >"$JM_FIXTURE/javamelody.curated.json" <<'EOF'
{
  "ranked": {
    "admin-api": {
      "http": [],
      "sql": [
        { "name": "SELECT create_monthly_partition(?, ?, ?, ?)", "hits": 1, "mean": 1010, "maximum": 1010 }
      ]
    },
    "auth-api": { "http": [], "sql": [] },
    "integration-api": { "http": [], "sql": [] }
  },
  "perApp": {
    "admin-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } },
    "auth-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } },
    "integration-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } }
  }
}
EOF
DL_ALLOW="$TMP/deadlock-allowlist.txt"
cat >"$DL_ALLOW" <<'EOF'
ezkey-postgres | * | ^ERROR: deadlock detected$ | #1656 | expires=2027-12-31 | fixture: allowlisting the ERROR line must not clear containers.postgresDeadlock
EOF
DL_OUT="$TMP/deadlock-red"
set +e
node "$ROOT/scripts/stack-health-check.mjs" \
  --output-dir "$DL_OUT" \
  --jm-dir "$JM_FIXTURE" \
  --jm-ok 1 \
  --thresholds "$DL_THR" \
  --allowlist "$DL_ALLOW" \
  --container-log-dir "$DL_DIR" \
  >"$TMP/deadlock-red.log" 2>&1
dl_ec=$?
set -e
assert_eq "$dl_ec" "1" "postgres deadlock fixture exits RED"
assert_eq "$(read_check_verdict "$DL_OUT/health.json" containers.postgresDeadlock)" "RED" \
  "deadlock detected / 40P01 is RED on containers.postgresDeadlock"
assert_eq "$(read_check_verdict "$DL_OUT/health.json" jm.admin-api.sqlMax)" "GREEN" \
  "relieved SQL band stays GREEN while the deadlock check is RED (#1645 independence)"
assert_eq "$(read_check_verdict "$DL_OUT/health.json" jm.admin-api.sqlMean)" "GREEN" \
  "relieved SQL mean stays GREEN while the deadlock check is RED"
assert_eq "$(read_check_verdict "$DL_OUT/health.json" jm.admin-api.sqlSingleHit)" "GREEN" \
  "a 1-hit create_monthly_partition stays off sqlSingleHit"
assert_eq "$(read_check_value "$DL_OUT/health.json" jm.admin-api.sqlSingleHit)" "0" \
  "sqlSingleHit is 0 when the only statement is partition DDL"
assert_eq "$(read_check_verdict "$DL_OUT/health.json" containers.postgresLockWait)" "GREEN" \
  "a 40P01 deadlock line does not trip containers.postgresLockWait"

# Same logs with no deadlock text: the check is GREEN and is not the SQL band.
mkdir -p "$TMP/deadlock-clean-logs"
printf '%s\n' '2026-12-03T01:00:00.000000000Z LOG:  checkpoint complete' \
  >"$TMP/deadlock-clean-logs/ezkey-postgres.log"
DL_GREEN="$TMP/deadlock-green"
set +e
node "$ROOT/scripts/stack-health-check.mjs" \
  --output-dir "$DL_GREEN" \
  --jm-dir "$JM_FIXTURE" \
  --jm-ok 1 \
  --thresholds "$DL_THR" \
  --allowlist "$DL_ALLOW" \
  --container-log-dir "$TMP/deadlock-clean-logs" \
  >"$TMP/deadlock-green.log" 2>&1
dl_green_ec=$?
set -e
assert_eq "$dl_green_ec" "0" "no deadlock line keeps the gate from going RED on this fixture"
assert_eq "$(read_check_verdict "$DL_GREEN/health.json" containers.postgresDeadlock)" "GREEN" \
  "containers.postgresDeadlock is GREEN when the PostgreSQL log has no deadlock"
assert_eq "$(read_check_verdict "$DL_GREEN/health.json" containers.postgresLockWait)" "GREEN" \
  "containers.postgresLockWait is GREEN when the PostgreSQL log has no lock wait"

# 18) A plain lock wait is its own check (#1645 follow-up). Independent of 40P01.
# An allowlisted ERROR line and an application log that mentions the same words
# must not hide or invent the count. "acquired ShareLock" is a completed wait.
LW_DIR="$TMP/lockwait-logs"
mkdir -p "$LW_DIR"
cat >"$LW_DIR/ezkey-postgres.log" <<'EOF'
ERROR:  canceling statement due to lock timeout
DETAIL: SQLSTATE 55P03
LOG:  process 7 still waiting for ShareLock on transaction 123 after 1001.003 ms
LOG:  process 8 acquired ShareLock on transaction 123 after 1100.000 ms
EOF
cat >"$LW_DIR/ezkey-admin-api.log" <<'EOF'
ERROR lock timeout mentioned only in the application log SQLSTATE 55P03
EOF
cat >"$JM_FIXTURE/javamelody.curated.json" <<'EOF'
{
  "ranked": {
    "admin-api": { "http": [], "sql": [] },
    "auth-api": { "http": [], "sql": [] },
    "integration-api": { "http": [], "sql": [] }
  },
  "perApp": {
    "admin-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } },
    "auth-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } },
    "integration-api": { "errorHits": 0, "lastValue": { "waitingConnections": 0 } }
  }
}
EOF
LW_ALLOW="$TMP/lockwait-allowlist.txt"
cat >"$LW_ALLOW" <<'EOF'
ezkey-postgres | * | ^ERROR: canceling statement due to lock timeout$ | #1645 | expires=2027-12-31 | fixture: allowlisting the ERROR line must not clear containers.postgresLockWait
EOF
LW_OUT="$TMP/lockwait-red"
set +e
node "$ROOT/scripts/stack-health-check.mjs" \
  --output-dir "$LW_OUT" \
  --jm-dir "$JM_FIXTURE" \
  --jm-ok 1 \
  --thresholds "$DL_THR" \
  --allowlist "$LW_ALLOW" \
  --container-log-dir "$LW_DIR" \
  >"$TMP/lockwait-red.log" 2>&1
lw_ec=$?
set -e
assert_eq "$lw_ec" "1" "postgres lock-wait fixture exits RED"
assert_eq "$(read_check_verdict "$LW_OUT/health.json" containers.postgresLockWait)" "RED" \
  "lock timeout / 55P03 / still waiting for ShareLock is RED on containers.postgresLockWait"
assert_eq "$(read_check_value "$LW_OUT/health.json" containers.postgresLockWait)" "3" \
  "lock-wait count is the three postgres lines, not the acquired line or the app log"
assert_eq "$(read_check_verdict "$LW_OUT/health.json" containers.postgresDeadlock)" "GREEN" \
  "a lock-wait fixture does not trip containers.postgresDeadlock"

grep -q 'log_lock_waits=on' "$ROOT/docker/docker-compose.ha.quality-gate.yml" \
  && echo "ok - gate overlay enables log_lock_waits" && pass=$((pass+1)) \
  || { echo "not ok - gate overlay enables log_lock_waits"; fail=$((fail+1)); }
if grep -q 'log_lock_waits' "$ROOT/docker/docker-compose.yml" "$ROOT/docker/docker-compose.ha.yml"; then
  echo "not ok - product compose must not set log_lock_waits"
  fail=$((fail+1))
else
  echo "ok - product compose does not set log_lock_waits"
  pass=$((pass+1))
fi

# 19) Host Jenkins shares the ezkey name prefix but is not the stack under test: its
# opaque-looking init script names must not turn containers.secretsInRawLogs RED.
mkdir -p "$TMP/jenkins-logs"
printf '%s\n' '2026-10-22T14:25:13.097000000Z INFO j.util.groovy.GroovyHookScript#execute: Executing /var/jenkins_home/init.groovy.d/Aa1Bb2Cc3Dd4Ee5Ff6Gg7Hh8Ii9Jj0Kk1Ll2Mm3.groovy' \
  >"$TMP/jenkins-logs/ezkey-jenkins.log"
printf '%s\n' '2026-12-18T01:00:00.000000000Z Executing /var/x/Aa1Bb2Cc3Dd4Ee5Ff6Gg7Hh8Ii9Jj0Kk1Ll2Mm3.groovy' \
  >"$TMP/jenkins-logs/ezkey-pr1902-https-e2e.log"
printf '%s\n' '2026-12-03T01:00:00.000000000Z LOG:  checkpoint complete' \
  >"$TMP/jenkins-logs/ezkey-postgres.log"
JK_OUT="$TMP/jenkins-skip"
set +e
node "$ROOT/scripts/stack-health-check.mjs" \
  --output-dir "$JK_OUT" \
  --jm-dir "$JM_FIXTURE" \
  --jm-ok 1 \
  --thresholds "$DL_THR" \
  --allowlist "$DL_ALLOW" \
  --container-log-dir "$TMP/jenkins-logs" \
  >"$TMP/jenkins-skip.log" 2>&1
set -e
assert_eq "$(read_check_verdict "$JK_OUT/health.json" containers.secretsInRawLogs)" "GREEN" \
  "ezkey-jenkins and *-e2e logs are not scanned for secrets"

echo "passes=$pass fails=$fail"
[[ "$fail" -eq 0 ]]
