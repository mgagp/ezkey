# Maestro — Android real-device and emulator pilot (`TB-2026-0002`, #1175)

Maestro drives **critical-path UI** on a **physical Android device** (`adb`). Backend setup and queueing of pending auth attempts stay with the **clean-start Docker stack** and **`ezkey-tests` JUnit** building blocks. Do not re-queue attempts in Admin UI when using the campaign runner.

## Campaign runner (canonical)

From the **repository root** (Git Bash):

```bash
./ezkey-tests/scripts/run-mobile-real-device.sh --enrollment-id 12 --iterations 3
./ezkey-tests/scripts/run-mobile-real-device.sh --bootstrap-f2a --auth-url https://your-auth-host.example --scenarios approve,deny,skip-consume --iterations 4 --seed 42
```

`--auth-url` must be reachable **from the phone**. Preferred: **`http://localhost:8080`**. For a
`localhost` / `127.0.0.1` URL the runner applies `adb reverse` before each step (USB or wireless ADB;
a wireless reconnect drops the mapping, hence every iteration), so the Android emulator and a phone
reach the local Docker stack at the same URL as the iOS simulator, with no LAN exposure and no
ngrok (#1175). A LAN IP or `EZKEY_QR_AUTH_BASE_URL` still works.

**Mac quick start (Android emulator, verified 2026-11-03):** clean-start the stack, boot the AVD
headless (`$ANDROID_HOME/emulator/emulator -avd ezkey_pixel_9a -no-window -no-audio`), install the
debug APK (`ezkey_mobile/scripts/build-install-debug-clean.sh`, F2a flags in `.env`), run
`mvn install -DskipTests` once (the JUnit helpers), then:

```bash
./ezkey-tests/scripts/run-mobile-real-device.sh --bootstrap-f2a --auth-url http://localhost:8080 \
  --scenarios approve,deny,skip-consume --iterations 4 --seed 7
```

Maven profile: `-P mobile-real-device-tests` (excluded from default Surefire).

### Agent RCA read-order (do not dump full Maestro logs first)

1. `logs/mobile-churn/<session>/SESSION.md` and `SESSION-table.md`
2. `iterations/<n>/rca.md`
3. `iterations/<n>/logcat-filtered.txt`
4. Full `maestro.log` / `logcat.txt` only if still inconclusive

Debug APK for campaigns: `EZKEY_PENDING_AUTH_FLOW_TRACE=true` and F2a flags in local `.env`, then `./scripts/build-install-debug-clean.sh`. Logcat capture is **on by default** in the campaign runner (`--no-logcat` to skip).

Single-flow inventory still uses `scripts/run-real-device-pilot-maestro.sh` below.

## Prerequisites

- **JDK / Android**: debug APK installed on the device. The Android `pilot_*` flows target the debug package `org.ezkey.mobile.debug` (#1330); to run one against a release install, change its `appId` to `org.ezkey.mobile` locally. The iOS Debug build carries the same identity (`org.ezkey.mobile.debug`, "Ezkey Dev"), so the `ios_*` flows and the shared `pilot_*` flows target it too.
- **`adb`**: one device in `device` state (`adb devices -l`).
- **Maestro CLI**: [Maestro installation](https://docs.maestro.dev/getting-started/installing-maestro).
- **Shell**: Git Bash on Windows (repo convention), bash on macOS; use `scripts/run-real-device-pilot-maestro.sh`.
- **Screen stay-awake**: campaigns and the Maestro wrapper keep the display on for the run, then restore the previous settings on `EXIT` / `INT` / `TERM`. See **Screen stay-awake** below.
- **Enrollment**: complete enrollment once (QR/bootstrap). Note the numeric **server enrollment id** from Admin UI or API. Home `testID` is `ezkey.e2e.home.enrollment.<serverId>` (not the local `i{hex}_e{serverId}` storage handle). Until a debug APK with that testID is installed, Maestro flows also match the local-handle form. That row exists in the accessibility tree **only when its installation section is expanded** (see **Home list** below).

### Debug enrollment without the controlled seed field

An Ezkey Debug build can show **Open scanner** and the normal paste field while omitting the F2a test control. The package name alone does not establish F2a availability. Use `flows/pilot_enrollment_paste_code_runtime.yaml` with the single-flow runner to bind and verify through the normal paste field on Android. It uses the same `ENROLLMENT_*` variables as the F2a runtime flow. Give `ENROLLMENT_AUTH_URL` the Auth API URL reachable by the phone, such as the active Rootbeer HTTPS ngrok tunnel or loopback with the ADB reverse mapping described above. The flow formats the proof token and URL as the enrollment QR JSON. This covers pasted enrollment material and leaves optical QR scanning for a separate check (#1788).

## Screen stay-awake

Pixel display timeout (often **30 seconds**) will lock the device between JUnit steps and Maestro waits, which looks like flaky taps. The wrappers apply, then restore:

| Setting | During the run | Why |
| --- | --- | --- |
| `settings put global stay_on_while_plugged_in` | OR of the previous value with `3` (USB+AC). `EZKEY_ANDROID_STAY_ON_WHILE_PLUGGED_IN` to request more bits (`7` wireless, `15` dock). | Does not strip an existing fuller mask. **Not enough if the phone is unplugged.** |
| `settings put system screen_off_timeout 1800000` | 30 minutes (`EZKEY_ANDROID_SCREEN_OFF_TIMEOUT_MS`). | **Required on Wi-Fi debugging.** Wi-Fi ADB is not USB/AC, so `stay_on_while_plugged_in` alone does nothing if the phone is unplugged. |

Opt out: campaign `--no-stay-awake`, or `EZKEY_ANDROID_STAY_AWAKE=0` for a standalone Maestro run. Nested Maestro under the campaign runner does not restore (parent owns the setting via `EZKEY_ANDROID_STAY_AWAKE_OWNED=1`).

Verify:

```bash
adb shell settings get global stay_on_while_plugged_in
adb shell settings get system screen_off_timeout
```

## Home list (installations accordion)

Enrollments are grouped under **installation** headers (`+` / `−`). Rows use `testID` **`ezkey.e2e.home.enrollment.<id>`** only while the parent section is **expanded**. On cold start, the app expands **all** installation sections when there are **at most six** groups (so Maestro can find rows without manual taps); with **more than six** groups, only the first stays open by default — use **`ezkey.e2e.home.installation.<installationId>`** to tap the header and expand before `scrollUntilVisible` on an enrollment. **`ENROLLMENT_ID`** must still match an enrollment that **exists on the device** (wrong id → permanent “element not found”).

When a handset already has several trust zones, several headers can share the same display name. Select the header by its normalized Auth API URL, for example `ezkey.e2e.home.installation.<https-ngrok-url>` on Rootbeer. If the enrollment row is absent after the app returns to Home, check the server state before retrying enrollment. A VERIFIED row may be hidden under a collapsed zone (#1788).

The Home visibility and pending authentication flows expect a completed enrollment. Use a QR scan or one of the runtime enrollment flows above before running them.

Each run **stops and relaunches** the app (`stopApp: true`) so Maestro always starts from the **Home** stack root. If you used `stopApp: false`, leaving the app on Enrollment Detail or Pending would make the first assertion on the Home shell fail even though the UI is “fine”. Flows wait on **`ezkey.e2e.home.root`** (not only the FAB): on some devices Maestro’s visibility check is flaky for a small floating action button near the bottom safe area.

## Pending auth attempt

Every auth attempt carries a challenge code, and the code selects the attempt on the phone. Queue one for that enrollment, then pass **`CHALLENGE_CODE`** (the digits the attempt shows, e.g. `export CHALLENGE_CODE=42`) to the runner script for `flows/pilot_pending_respond.yaml` and `flows/pilot_pending_deny.yaml`. The flows type it on Enrollment Detail (`ezkey.e2e.enrollmentDetail.codeInput`) before **Check pending**; a wrong code finds no attempt. Approve sends the same code; Deny sends none. Reinstall the debug APK after changing Enrollment Detail / Pending auth / `usePendingAuth`.

After a failed run, search the Maestro log or a UI dump for these ids: if **`ezkey.e2e.pendingAuth.globalErrorState`** appears, the app stayed on Pending auth with **`respond` or verification** failure; if **`ezkey.e2e.pendingAuth.respondInFlight`** stays visible for the whole timeout, the **`respond` HTTP** call may be hanging; if **`ezkey.e2e.enrollmentDetail.screen`** appears without **`checkPending`**, something else is wrong with layout.

## Investigation method (Android hierarchy)

Use this loop when **Maestro says a command ran** but **Admin or logcat show no business effect**, or when **`Element not found`** for a `testID` you believe you set.

1. **Treat the accessibility / UiAutomator tree as ground truth** for what Maestro can select. It is **not** the same as the React tree: React Native may merge children, omit `resource-id` on hidden `TextInput`s, or flatten views (`collapsable`).
2. **Pull evidence** from the same moment in the run:
   - Maestro verbose log (often includes a `TreeNode` snippet with `resource-id=…`).
   - Optional full dump: `adb shell uiautomator dump /sdcard/window_dump.xml` then `adb pull /sdcard/window_dump.xml` and search for your `testID` string (or Android Studio **Layout Inspector** on the foreground activity).
3. **Confirm instrumentation**: If your `testID` never appears as `resource-id` on any node, **`tapOn` by id cannot work** — fix the native hierarchy (layout, `collapsable`, parent `accessible` behavior) or **change the automation strategy** (see below).
4. **Remember Maestro `id` is matched as regex** unless you escape dots; a pattern like `foo.bar` matches more than the literal string. Prefer a single known-good id from the dump, or escape: `foo\\.bar`.
5. **Prefer resilient gestures**: When only a **parent** exposes an id (e.g. `challengeDigits`) but the real focus target is an overlay `TextInput`, use Maestro **`tapOn` that id with `point`** (percentages relative to the element bounds) so the coordinates land on the overlay — see [Maestro `tapOn`](https://docs.maestro.dev/reference/commands-available/tapon). **`retryTapIfNoChange`** helps flaky first taps.
6. **Correlate time and layers**: Align timestamps between Maestro steps, **`[PendingAuthRespond]`** logcat lines (when `EZKEY_PENDING_AUTH_FLOW_TRACE` is on), and Admin / Auth API behaviour to see whether the gap is **focus/input**, **JS early return**, **network**, or **crypto**. Use the **UI vs hook** split: `pendingAuth_ui_approve_press` fires in the button `onPress` **before** `handleRespond`; if it is **missing** after a Maestro Approve tap, the gesture never reached React (`onPress` not run). If **`pendingAuth_ui_approve_press`** is followed by **`handleRespond_skipped_*`** instead of **`handleRespond_try_begin`**, the hook returned early (e.g. challenge length, already processing). If **`try_begin`** appears but not **`handleRespond_after_device_sign`**, suspect **biometric / device-credential** blocking `signForRespond`. If **`after_device_sign`** but not **`handleRespond_http_verified`**, suspect **HTTP / Auth URL**. If **`handleRespond_catch`** or **`abort_*`**, read the logged message / outcome.

### Maestro daemon lines (tag `Maestro`)

During **`extendedWaitUntil`**, the Maestro process often logs **`QueryController: Could not detect idle state`** while polling — the UI framework is not reporting “idle”; that alone is not proof of an app defect.

**`Skipping invisible child`** on an `org.ezkey.mobile` **`EditText`** that still shows **`text: 98`** (or your digits) with **`visible: false`** is typical for RN **opacity‑0** inputs: they exist in the accessibility tree but are filtered as not visible. If the **same** subtree (including that `EditText`) repeats for the whole wait while **`checkPending` never matches**, the app likely **stayed on Pending auth** (navigation did not occur). Pair this with **`ReactNativeJS`** lines **`[PendingAuthRespond]`**: no `pendingAuth_ui_approve_press` → the Approve tap did not run JS; press without `try_begin` → unlikely; `try_begin` without later steps → see step 6 above.

## Respond-path logging (device)

<!-- Hypothesis-validation (Maestro pilot): remove this whole section when diagnosis is complete. -->

1. Set **`EZKEY_PENDING_AUTH_FLOW_TRACE=true`** in `.env` (see `.env.example`) and **rebuild** the native app (`react-native-config` bakes values at compile time).
2. Capture logs in one of two ways:
   - **Manual:** in a second terminal, `adb logcat | grep PendingAuthRespond` while Maestro runs.
   - **Bundled:** from `ezkey_mobile/`, run with **`MAESTRO_LOGCAT=1`** so `scripts/run-real-device-pilot-maestro.sh` clears logcat, tees **ReactNativeJS** / **ReactNative** lines to `maestro/reports/maestro-pilot-<UTC>-logcat.txt`, and stops the pipe when the script exits.

Example (after a **debug rebuild** with `EZKEY_PENDING_AUTH_FLOW_TRACE=true` in `.env`):

```bash
export ENROLLMENT_ID=9
export CHALLENGE_CODE=94
MAESTRO_LOGCAT=1 ./scripts/run-real-device-pilot-maestro.sh
```

Lines use prefix **`[PendingAuthRespond]`** with an ISO timestamp and a step id, for example:

| Step id | Meaning |
| --- | --- |
| `pendingAuth_ui_approve_press` | Approve / Deny `TouchableOpacity` `onPress` ran (UI layer). |
| `handleRespond_try_begin` | Hook entered the respond `try` (after challenge length gate). |
| `handleRespond_after_prefs` | Includes **`protectedSigning`** (app biometric/device-credential prompt when true). |
| `handleRespond_after_device_sign` | Device signing finished; about to call HTTP `respond`. |
| `handleRespond_http_verified` | HTTP response verified; about to navigate back. |
| `handleRespond_skipped_*` / `handleRespond_abort_*` / `handleRespond_catch` | Early exit or error (see JSON detail / truncated message). |

No challenge digits or tokens are logged — correlate **`authAttemptId`** with Admin.

**Note:** `EZKEY_PENDING_AUTH_FLOW_TRACE` must be **true in the built app**; exporting it only in the shell before `maestro` does **not** enable JS logs unless your build already read it from `.env`.

## Local auth / biometrics

If **Settings → Security** uses a protected mode in which the app requests biometric or device-credential confirmation before **respond**, Maestro may block on the system sheet. For the first pilot iterations, use **standard** signing posture on the device, or complete the prompt manually when experimenting.

## Selector inventory (`testID`)

| id | Screen / component |
| --- | --- |
| `ezkey.e2e.home.root` | Home — full-screen container (prefer this over the FAB for Maestro “visible” waits; small absolute FABs can fail visibility heuristics near the gesture bar) |
| `ezkey.e2e.home.fabAddEnrollment` | Home — FAB add enrollment |
| `ezkey.e2e.home.installation.<installationId>` | Home — installation section header (expand/collapse) |
| `ezkey.e2e.home.enrollment.<serverEnrollmentId>` | Home — enrollment row (server id; Maestro also matches local `i{hex}_e{serverId}` on older debug APKs) |
| `ezkey.e2e.enrollmentDetail.screen` | Enrollment detail — root screen container (after content loaded) |
| `ezkey.e2e.enrollmentDetail.loading` | Enrollment detail — loading branch (no `checkPending` in hierarchy yet) |
| `ezkey.e2e.enrollmentDetail.checkPending` | Enrollment detail — Check pending |
| `ezkey.e2e.pendingAuth.attemptScroll` | Pending auth — main scroll area when a pending attempt is shown |
| `ezkey.e2e.pendingAuth.globalErrorState` | Pending auth — full-screen error branch (`respond` / network failure) |
| `ezkey.e2e.pendingAuth.respondInFlight` | Pending auth — thin marker row while `respond` request is in flight (`isProcessing`) |
| `ezkey.e2e.enrollmentDetail.codeInput` | Enrollment detail — the code typed before the pull (selects the attempt). |
| `ezkey.e2e.pendingAuth.approve` | Pending auth — Approve (`tapOn` with **`point: "50%,50%"`** and **`retryTapIfNoChange: true`** in pilot flows). |
| `ezkey.e2e.pendingAuth.deny` | Pending auth — Deny |
| `ezkey.e2e.pendingAuth.tryAgain` | Pending auth — error try again |

## Flows

| File | Purpose |
| --- | --- |
| `flows/pilot_pending_respond.yaml` | Home → detail → type the code → check pending → approve. |
| `flows/pilot_pending_deny.yaml` | Home → detail → type the code → check pending → deny (no code sent at respond). |
| `flows/pilot_home_enrollment_visible.yaml` | Preflight: Home row for `ENROLLMENT_ID` is visible. |
| `flows/pilot_enrollment_seed_bypass.yaml` | Home → wizard → controlled test seed (F2a) to reach verify stage without camera scan. |
| `flows/pilot_enrollment_seed_bypass_visibility.yaml` | Home → wizard; asserts controlled bypass entry is visible (does **not** type a seed). |
| `flows/pilot_enrollment_full_runtime.yaml` | F2a bind+verify with runtime `ENROLLMENT_*` env (used by `--bootstrap-f2a`). |
| `flows/pilot_enrollment_paste_code_runtime.yaml` | Android Debug bind+verify through the normal paste field using runtime `ENROLLMENT_*` env. F2a is optional. |
| `flows/pilot_reenroll_remove_revoked.yaml` | Android Debug: start on Home with the test zone expanded and the revoked test row in view. Pass the old fixture's `ENROLLMENT_ID`, the zone's `ENROLLMENT_AUTH_URL`, and a numeric `CHALLENGE_CODE`. The flow checks the inactive notice and confirms local removal of that row. |
| `flows/enrollment_paste_code_release.yaml` | **Release** build: wizard shows the "Can't scan?" paste field (no F2a); malformed text gets *Invalid enrollment code* and no bind (#1185). |

## Controlled Seed Bypass (F2a)

`pilot_enrollment_seed_bypass.yaml` is a **debug/test bootstrap aid**, not a product shortcut.

Canonical contract: [`docs/MOBILE_TEST_AUTOMATION_PRODUCTION_CLEAN.md`](../docs/MOBILE_TEST_AUTOMATION_PRODUCTION_CLEAN.md).

Security boundaries:

- Available only on native **debug** builds (`BuildConfig.DEBUG` via `readIsDebugBuild()`), **not**
  React Native `__DEV__` alone (offline debug APKs may have `__DEV__ === false`).
- Requires explicit env opt-in and acknowledgement token at build time.
- Does not bypass bind/verify cryptographic trust checks.
- Release assemble fails preflight if bypass/trace/debug-panel flags are still true in `.env`.
- Must never be used to justify skipping periodic human validation of camera + QR path.

Relevant env flags in `.env` (requires native **debug** rebuild):

- `EZKEY_ENROLLMENT_SEED_BYPASS_ENABLED=true`
- `EZKEY_ENROLLMENT_SEED_BYPASS_ACK=F2A_TEST_ONLY`
- `EZKEY_ENROLLMENT_SEED_BYPASS_QR_PAYLOAD=...`

## Autonomous Fresh Enrollment Seed (PowerShell)

Because enrollment invitations are one-shot, rerunning full bind+verify with stale values will fail
before or at verify. For unattended loops on Windows, use:

- `scripts/get-fresh-enrollment-seed.ps1`

This script calls:

1. `POST /api/v1/admin/auth/recover`
2. `POST /api/v1/admin/enrollments/reset`

Then it emits fresh values for Maestro (`ENROLLMENT_ID`, `ENROLLMENT_PROOF_TOKEN`,
`ENROLLMENT_AUTH_URL`, `ENROLLMENT_CHALLENGE`) and can immediately run
`flows/pilot_enrollment_full_runtime.yaml`.

Example (from `ezkey_mobile/`):

```powershell
.\scripts\get-fresh-enrollment-seed.ps1 `
   -AdminApiBaseUrl "http://localhost:8082" `
   -Username "admin" `
   -RecoveryCode "1111-2222-3333-4444-5555-6666-7777-8888" `
   -EnrollmentAuthUrl "https://your-auth-url.example" `
   -RunMaestro
```

Notes:

- `reason` sent to reset must be at least 10 characters (backend validation).
- The script writes outputs to `maestro/reports/fresh-enrollment-seed.json` and
   `maestro/reports/fresh-enrollment-seed.ps1` by default.

## Runner

From `ezkey_mobile/` (Git Bash):

```bash
export ENROLLMENT_ID=123   # required
./scripts/run-real-device-pilot-maestro.sh
```

Optional:

```bash
export CHALLENGE_CODE=42   # required to approve
export FLOW=/path/to/custom.yaml
export REPORT_DIR=./maestro/reports
export MAESTRO_VERBOSE=0   # disable maestro --verbose (quieter)
export MAESTRO_DEBUG_OUTPUT=1   # maestro.log + artifacts under maestro/reports/debug-<UTC>/
export MAESTRO_LOGCAT=1   # tee adb logcat (ReactNative*) to maestro-pilot-<UTC>-logcat.txt during the run
```

Each run writes a **full console transcript** to `maestro/reports/maestro-pilot-<UTC>.log` (same folder as the JUnit XML).

## Short repeat loop

Maestro does not create auth attempts. To exercise a **short loop** today: queue a new attempt on the backend between runs (Admin UI, Postman, or a future thin script), then re-run the same Maestro flow. Example:

```bash
for i in 1 2 3; do
  echo "Queue pending attempt $i (backend), then Enter"; read -r _
  ENROLLMENT_ID=123 ./scripts/run-real-device-pilot-maestro.sh || break
done
```

**Campaign (2026-08-26):** JUnit-driven loops, per-iteration artifact folders, compact RCA, and seeded scenario variance: `./ezkey-tests/scripts/run-mobile-real-device.sh`. Residual out of scope: F2b camera/QR, wall-clock admin-timeout, unbounded 2 h vanity runs. Design: `ezkey_mobile/docs/MOBILE_REAL_DEVICE_CHURN_AND_EVIDENCE.md`.

## Campaign and churn orchestration

Canonical Bash runner (JUnit + Maestro + RCA): see **Campaign runner** at the top of this file.

Interim PowerShell (`run-mobile-test-campaign.ps1`, `run-mobile-churn-no-recovery.ps1`, `get-fresh-enrollment-seed.ps1`) remains for historical sessions. Prefer `--bootstrap-f2a` (fresh enrollment POST) over recover+reset.

**Lane rule:** Demo Device enrollment JSON does **not** populate the phone Home list.

**GitHub:** F2a [#254](https://github.com/mgagp/ezkey/issues/254) (closed). F1 GitHub #239/#179 tracking retired 2026-08-26; canon is `TB-2026-0002`.

## `ezkey-tests` touchpoints

- **`TestDataFactory#createAuthAttempt`** — programmatic queue via Admin API.
- **`OperationalChurnTest`** — full bind/verify/pending/respond churn pattern against the Docker stack (reference for steady-state semantics, not a substitute for Maestro UI driving the phone).

Bootstrap admin tokens are typically cached under **`ezkey-tests/.ezkey-test/bootstrap-credentials.json`** after stack bootstrap (see `ezkey-tests/README.md`).
