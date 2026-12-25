# Ezkey Mobile — Agent Notes

For agents working in `ezkey_mobile/`.

## Purpose

React Native companion app for Ezkey MFA. Core flows only: enroll, list enrollments, approve or deny authentication requests. User-facing content supports English and French, with English as the default runtime language and a manual language switch in Settings.

## Documentation Routing

- Start with `docs/README.md` for the current mobile documentation corpus.
- Test layer contract (Jest vs JVM vs instrumented vs Maestro): [`docs/MOBILE_TEST_STRATEGY.md`](docs/MOBILE_TEST_STRATEGY.md).
- Treat `docs/MOBILE_API_MAPPINGS.md`, `docs/MOBILE_FUNCTIONAL_FLOWS.md`, `docs/MOBILE_APP_STATE_MACHINE.md`, `docs/MOBILE_DATA_MODEL.md`, `docs/MOBILE_SCREENS_AND_WIREFLOWS.md`, `docs/MOBILE_STACK_AND_ARCHITECTURE.md`, and `docs/MOBILE_POSITIONING.md` as the primary conceptual set.
- **Settings / Paramètres informational copy (About, What's new, Coming soon, Security):** follow the end-user editorial compass [`../product-docs/components/mobile/settings-copy-end-user-compass.md`](../product-docs/components/mobile/settings-copy-end-user-compass.md). Primary audience is the non-technical end user; do not reintroduce protocol manifesto, passkey essays, nested Coming-next inside What's new, or privacy notes outside About. Source of truth for strings: `app/i18n/resources.ts` (EN + FR).
- Wire protocol for third-party or alternative mobile clients is the repository-level companion [`docs/MOBILE_DEVELOPER_GUIDE.md`](../docs/MOBILE_DEVELOPER_GUIDE.md) — not the RN screen corpus.
- Challenge-code direction / MFA fatigue / number matching → [`docs/SECURITY_POSTURE.md`](../docs/SECURITY_POSTURE.md) § Challenge-code direction (Decision #960); inverted mode parked: [`I-2026-10-21-inverted-challenge-code-mode`](../product-docs/global/backlog/ideas/I-2026-10-21-inverted-challenge-code-mode.md).
- For release and publishing work, follow the end-to-end runbook in [`docs/MOBILE_PLAY_PUBLISHING.md`](docs/MOBILE_PLAY_PUBLISHING.md) § *Release runbook (end to end)*, with signing detail in [`docs/MOBILE_RELEASE_SIGNING.md`](docs/MOBILE_RELEASE_SIGNING.md). [`docs/MOBILE_PLAY_RELEASE_READINESS_AUDIT.md`](docs/MOBILE_PLAY_RELEASE_READINESS_AUDIT.md) and [`docs/MOBILE_RELEASE_DECISION_MEMO.md`](docs/MOBILE_RELEASE_DECISION_MEMO.md) are **historical snapshots** (2026-08-14 era), not the current procedure.
- Treat `package.json`, Android Gradle files, and manifests as the source of truth for the current workspace stack and release configuration.

## Directives

- Keep the app simple. Avoid feature creep, decorative UI, and extra screens.
- Production IA: Home list + Scan to sign in (#1892) + primary add + Settings hub (What's new, About, Language, Danger Zone,
  Licenses). Release announcements are a top-of-home card plus Settings → What's new — not a
  floating bottom-left badge. About stays static identity (version, site, support).
  Do not reintroduce a Diagnostics screen in production chrome. Delete-one and clear-all live only
  in Danger Zone, except the confirmed `Remove from this device` on a row that cannot work anymore:
  unusable local data (MOB-015) or an enrollment the server no longer accepts
  (`auth-attempt-binding-failed` on pending; see `docs/MOBILE_FUNCTIONAL_FLOWS.md`, closed PR #565).
  Identical cards show their local `Added` date; do not add it to unique cards.   Home card title is Purpose (localized Administration for admin MFA, else
  `integrationName`); subtitle is Account (`enrollmentName`); Role line for every
  system-integration enrollment (FR Role: `Admin tenant`, not *locataire*). Order inside an
  installation: `docs/MOBILE_POSITIONING.md` § Home order within an installation (#1904). After a
  successful delete-one, `navigation.goBack()` —
  exceptional cleanup, not a batch-delete loop.
- Nested `installation` on each stored enrollment is the local trust zone. Identity is the
  normalized `authUrl` (`installation.id`). Do not re-flatten `installation*` onto enrollment,
  and do not add a second persisted installation collection. Enrolled branding
  (`name` / `description` / `aboutUrl`) comes from signed
  `POST /api/v1/enrollments/instance-info` and is display-only — never a cryptographic trust
  anchor or identity. Do not call or fall back to public `GET /api/v1/public/instance-info` on
  enrolled paths. Canon: [`docs/MOBILE_DATA_MODEL.md`](docs/MOBILE_DATA_MODEL.md).
- Security first: proof tokens stay in memory or secure storage only.
- Keep the pull model: no background polling for auth attempts.
- Do not reintroduce integration logos or related fields.
- When discussing stack modernization, treat React, React Native, `react-native-vision-camera`, and camera-adjacent dependencies as a coupled compatibility slice rather than as independent bumps.
- Babel stays on **7.x** (`@babel/core`, `@babel/runtime`) like React Native itself; Dependabot ignores `@babel/*` majors until RN officially supports Babel 8 (#1425). Do **not** add `react-native-worklets/plugin` to `babel.config.js` unless a real frame-processor/`'worklet'` path needs that transform: the enrollment QR path (`useBarcodeScannerOutput` / ML Kit) does not. Under the former Babel 8 pin the plugin failed the JS bundle (`Requires Babel "^7.0.0-0", but was loaded with "8.0.1"`); on Babel 7 that blocker is gone but the plugin is untested here.
- For VisionCamera **5.1+**, resolve a concrete device with `useCameraDevice('back')` before mounting `<Camera />`. Passing the position string `device="back"` can throw while the device list is still empty (`This device does not have any "back" Cameras!`) and trip `AppErrorBoundary`.
- Treat the current mobile product and security posture as **Android-first**: Android is the reference implementation. The **iOS rebuild is in progress** (issue #152, ADR-MOB-0005, `TB-2026-0004`): `ios/` is being regenerated as a clean React Native scaffold that reuses all shared TypeScript, with only the iOS native layer rewritten. Until the iOS milestone lands, missing iOS parity is expected work, not a defect, unless documentation overclaims it. iOS catches up in periodic syncs from the *iOS synced through* line of `docs/IOS_ANDROID_PARITY.md` (`scripts/ios-sync-report.sh`); a PR that changes Android native code or a shared Maestro flow says its iOS impact in one line (none, covered, or left for the next sync).
- **Swift code standards (iOS native layer):** swift-format (Apple, Google Swift style defaults, `ios/.swift-format`) + SwiftLint (`ios/.swiftlint.yml`), both strict. Run `yarn ios:lint` (`--fix` via `bash scripts/ios-lint.sh --fix`) and `yarn ios:test` before committing Swift (CI job `mobile-ios` runs both on macOS); new files carry the repo-standard license header. Edit `project.pbxproj` only through the `xcodeproj` gem. Details: `docs/IOS_SETUP.md` § Swift code standards.
- **Platform support floor:** decided 2026-12-09 (#1744): Android **17+** (`minSdk` **37**), deleted
  Conscrypt, merged in #1756 (Gradle `minSdk` and `targetSdk` are **37**). Canon: `docs/MOBILE_ANDROID_PLATFORM_SUPPORT.md` (Android and
  iOS inventory, review log). **Quarterly review** is due **2027-03** (habit title: Platform support
  floor — quarterly review, #1745). Do not “fix” MOB-012 by raising `minSdk` to 35; that finding is a runtime Keystore
  flag gate.

## Mobile test operator segmentation

- For clean-start mobile test sessions, treat `admin.docker` as a human-reserved recovery account.
- Prefer a dedicated global admin for agent-driven mobile testing (`mobile_tester` now, target naming `admin.mobile`).
- Agent automation should operate on the dedicated mobile test admin and avoid consuming `admin.docker` recovery codes unless explicitly requested by the maintainer.
- Validate baseline before any churn run:
  - dedicated test admin exists and is `GLOBAL_ADMIN`, active, lifecycle `ACTIVE`;
  - linked enrollment is `VERIFIED` with `device_public_key` present;
  - Demo Device has a persisted enrollment JSON entry under `data/enrollments/` for that enrollment id.
- Do not hardcode one-shot credentials in docs, scripts, or committed files. Generate fresh bind material per run.

## Contract-First Rules

- Orval is pinned exactly in `package.json`. Config uses verb-aware defaults only (`query: { version: 5 }` —
  no global `useQuery` / `useMutation`). Same Option B as Admin UI `TB-2026-05-28` checkpoints 8.10 / 8.11.
  Bump autonomy follows the **Orval risk grid** (O0–O3) in skill `dependabot-curated` § *Orval risk
  grid* (pointer: [`../product-docs/global/hygiene/dependabot/README.md`](../product-docs/global/hygiene/dependabot/README.md));
  evaluate mobile **separately** from Admin UI. Generated client is committed — PR diff is the
  oracle. Phone smoke after O0/O1 is recommended, non-blocking for merge, tracked (e.g. `#627`) and
  gates the next Play AAB.
  Do not enable `useDatesTransform` unless Admin UI does — it is opt-in date deserialization.
  Orval 8.33+ types `getHeaders` via `RequestInit['headers']` (RN types already cover this); the
  former `orval-dom-shim.d.ts` (`HeadersInit`) is no longer required.
- Orval reads `../specs/auth-api/openapi-spec.json` directly (no local `openapi-spec.json` symlink/copy — #833). Never hand-edit the canonical file under `specs/`.
- Refresh specs only through the root script `scripts/update-specs.sh` (Git Bash) after a human has started a clean Docker stack.
- After refreshing the spec, run `yarn generate:api`.
- Treat `app/services/api/generated/auth-api/model/` as the source of truth for Auth API DTOs.
- Keep `app/services/api/types.ts` thin: local mobile domain types and wrapper input shapes are fine, but no second hand-maintained copy of the Auth API contract.
- Verify `challengeResponse` is required. The UI wrapper may keep it as `string`; `enrollmentsApi.verify`
  serializes it as a JSON number. Do not make it optional.

## Security Rules

- Never break Auth API contracts without backend coordination.
- Add a mobile protocol field only if removing it breaks bind, verify, pending, respond, or
  signature verification. Do not reintroduce `authAttemptChallengeRequiredByPolicy` (rolled back:
  it disclosed enrollment policy and was not required for protocol execution).
- After enrollment bind, require `integrationKeyAlgorithm === "ed25519"` via
  `integrationKeyAlgorithmBindError` (`app/utils/integrationKeyAlgorithm.ts`). Abort enrollment on
  mismatch (fail closed). Do not assume Ed25519 from `integrationPublicKey` alone.
- Generate device proof tokens only via `app/utils/generateProofToken.ts` (native CSPRNG in
  `EzkeyCryptoModule`). Do not mint `deviceProofToken` with `Date.now()` or
  `react-native-get-random-values`.
- Keep EC P-256 key handling on the native keystore path.
- For Android wording, prefer `Android Keystore` and `StrongBox when available`.
- Do not revive deleted historical analysis notes when the living corpus already states the current rule.
- **Auth API base URL:** the per-enrollment `authUrl` from the enrollment invitation (server
  `ezkey.qr.auth-base-url`) is required (#1300); an invitation without it is refused, and there is no
  `EZKEY_API_BASE_URL` fallback for enrollment. Do **not** hard-code tunnel hostnames (e.g. ngrok) in
  committed env defaults.

## Toolchain upgrade gate (React, Gradle, AGP, Kotlin)

A warm `assembleRelease` or a debug install does **not** prove a Play AAB. When a change touches React, React Native, the Gradle wrapper, Android Gradle Plugin, or Kotlin, follow [`docs/MOBILE_DEPENDENCY_HYGIENE_CEREMONY.md`](docs/MOBILE_DEPENDENCY_HYGIENE_CEREMONY.md) § *Cold release gate*. Delete the included plugin build under `node_modules/@react-native/gradle-plugin` and produce both a release APK and `app-release.aab` from a cold `--no-daemon` run. Incident: 2026-09-22 phone install (`versionCode` 2 / `1.0.0`, RN 0.87.1) succeeded from cache; a later cold `bundleRelease` failed because the RN Gradle plugin (Kotlin 2.1.20) cannot read Gradle 9.4.1's Kotlin 2.3 metadata, and AGP 9.2.1 will not run on an older Gradle.

## Android debug build (agents — read first)

For #1906, separate [optical, debug-paste and protocol evidence](../docs/QR_SIGN_IN.md).
Check the enrolled Auth URL against the tunnel and Integration API configuration without
printing secrets. Keep the existing stack ports. Never clear app data to retry a scan.
If Windows Ninja repeats a dirty manifest or long path error, build the same sources and
local ignored configuration under a short path, then update the debug package in place.
Open the app before starting a time-limited attempt on a slow wireless connection.
Check pasted text byte-for-byte if a keyboard changes case. Never normalize the signed
or hashed input to accommodate a test tool.

**Do not improvise `JAVA_HOME` or bare `./gradlew` on Windows.** The maintainer PATH often exposes **JDK 25** (`C:\Tools\jdk-25…`), which breaks React Native 0.87 Android (`Unsupported class file major version 69`, `com.facebook.react.settings` plugin errors). Android Studio JBR is also **not** always at `C:\Program Files\Android\Android Studio\jbr` (this workstation uses `Android Studio1\jbr`).

**macOS (#1175):** `resolve-android-jdk.sh` finds a JDK 17 under `~/.sdkman/candidates/java/17.*`,
`/Library/Java/JavaVirtualMachines/temurin-17*`, or the Android Studio JBR when it is 17 or 21 (Android
Studio 2026.2 ships JDK 25, which is skipped). It also exports `ANDROID_HOME=~/Library/Android/sdk`
when unset and puts `adb` on `PATH`, so no shell-profile edit is needed. Emulator: AVD
`ezkey_pixel_9a` (Android 37, arm64), boot headless with
`$ANDROID_HOME/emulator/emulator -avd ezkey_pixel_9a -no-window -no-audio`.

**Debug package (#1330):** the debug build type is `org.ezkey.mobile.debug`, labelled "Ezkey Dev"
with an amber icon (not visible with Android themed icons, where only the label differs) and
"Debug" as the About channel, so it installs beside the Play app with its own
enrollments. Release stays `org.ezkey.mobile` / "Ezkey" (Gradle guard + `assert-release-identity.sh`).
The activity class keeps the namespace: `adb shell am start -n org.ezkey.mobile.debug/org.ezkey.mobile.MainActivity`.

### Mandatory agent workflow

1. **Git Bash** from `ezkey_mobile/` (not bare PowerShell for Gradle). Yarn scripts that invoke `.sh` go through `scripts/run-with-git-bash.mjs` so Windows does not pick WSL `System32\bash.exe`.
2. **Device before Gradle** (install path): `adb devices -l` — if empty, stop; do not start a multi-minute build (wireless adb often drops mid-build). For assemble-only: `./scripts/build-install-debug-clean.sh --build-only` (or `yarn android:assemble:debug:clean`).
3. **Canonical install** (JDK probe + clean + install + launch):

   ```bash
   cd ezkey_mobile
   corepack enable
   ./scripts/build-install-debug-clean.sh
   ```

   Or: `yarn android:install:debug:clean` (same script).

   **Preferred when iterating on device:** avoid a second full clean by assembling once, then installing:

   ```bash
   ./scripts/build-install-debug-clean.sh --build-only
   ./scripts/build-install-debug-clean.sh --skip-clean --with-metro-reverse
   ```

4. **JDK resolution** is centralized in `scripts/resolve-android-jdk.sh`. **Project standard is JDK 17** (CI Temurin 17). Prefer `EZKEY_ANDROID_JAVA_HOME`, then `C:\Tools\jdk17` / globbed Microsoft·Temurin JDK 17 / macOS `java_home -v 17`; Studio JBR 21 is accepted locally only as fallback (stderr warning when used). Never silently prefer 21 when 17 exists. Do not reintroduce `gradle-daemon-jvm.properties` / Foojay auto-download (CI guard: `scripts/assert-no-gradle-daemon-jvm.sh`). Migrating the project to JDK 21 is a separate decision.
5. After dependency changes: `corepack yarn install --immutable` then the script above.
6. **Fast reinstall** when APK already built and device reconnected: `./scripts/build-install-debug-clean.sh --skip-clean`.
7. **Metro on a physical device:** when `ezkey.useMetroInDebug=true` (or `--with-metro-reverse`), the install script re-applies `adb reverse` every run (wireless ADB drops it). Non-default port: `--metro-port` / `EZKEY_METRO_PORT` / `RCT_METRO_PORT`. The script warns if a packager on that port looks tied to another worktree (Windows paths normalized; self-test: `./scripts/metro-adb-selftest.sh`).

### Do not

- Set `JAVA_HOME` to the repo JDK 25 or guess a single Android Studio path without probing.
- Run `unset JAVA_HOME` and hope Gradle picks a good JDK (PATH may still be 25).
- Use `yarn android:install:debug` alone unless `resolve-android-jdk.sh` is sourced in the same shell session.
- Commit `android/gradle/gradle-daemon-jvm.properties` (delete it; keep `org.gradle.java.installations.auto-download=false`).

### Related scripts

| Script | Use |
|--------|-----|
| `scripts/build-install-debug-clean.sh` | **Default** — clean debug build + install on device (`--build-only`, `--metro-port`, `--with-metro-reverse`) |
| `scripts/build-install-release-clean.sh` | Clean **release** build + install (offline-capable; no Metro); runs 16 KB gate on APK. **Warning:** uninstalls `org.ezkey.mobile` and wipes enrollments — not the Play upload path (use `bundle-release.sh` / `yarn android:bundle:release`) |
| `scripts/bundle-release.sh` | `yarn android:bundle:release` — `bundleRelease` + 16 KB gate on AAB |
| `scripts/check-16kb-alignment.sh` | ELF PT_LOAD + GNU_RELRO (+ APK zipalign -P 16) gate; see docs § 16 KB |
| `scripts/resolve-android-jdk.sh` | Source to export `JAVA_HOME` for any Gradle command |
| `scripts/assert-no-gradle-daemon-jvm.sh` | CI/local guard: fail if daemon JVM pin file returns |
| `scripts/run-with-git-bash.mjs` | Yarn entry: Git Bash on Windows, `bash` elsewhere |
| `scripts/android-with-jdk17.sh` | `react-native run-android` with correct JDK |
| `scripts/install-debug-after-uninstall.sh` | Uninstall + `installDebug` (signature mismatch) |
| `scripts/run-android-instrumented-crypto-tests.sh` | MOB-006 — `EzkeyCryptoModule` Keystore `androidTest` (emulator OK; not StrongBox CI) |

Human-oriented troubleshooting: `README.md` § Android build troubleshooting.

### Native Keystore instrumentation (MOB-006)

- **Emulator / any adb device** (JDK 17 resolver, Git Bash from `ezkey_mobile/`):

  ```bash
  adb devices -l
  yarn android:test:instrumented:crypto
  # or: ./scripts/run-android-instrumented-crypto-tests.sh
  ```

- Covers enrollment key create → `getPublicKey` → `sign` round-trip, `deleteKeyPair`,
  `sealSecret` / `unsealSecret` via the module, and
  `getEnrollmentPrivateKeyStorageTier` ∈ `{NONE,STANDARD,STRONG}`.
- **Do not** treat a green emulator run as StrongBox proof. Physical StrongBox evidence:
  [`docs/MOBILE_STRONGBOX_MANUAL_CHECKLIST.md`](docs/MOBILE_STRONGBOX_MANUAL_CHECKLIST.md).

## Build Reset Heuristic

- If Android starts crashing in React Native infrastructure code after a branch switch, dependency change, or reinstall, suspect stale build artifacts before investigating business logic.
- First-line reset sequence:
  - `corepack yarn install --immutable`
  - `./scripts/build-install-debug-clean.sh` (preferred) or `./scripts/build-install-debug-clean.sh --skip-clean` if APK is fresh

## Useful Commands

```bash
corepack yarn install --immutable
corepack yarn generate:api
corepack yarn validate:ci
./scripts/build-install-debug-clean.sh
yarn android:test:instrumented:crypto
yarn doctor:curated
```

Real-device Maestro campaign (`TB-2026-0002`): canonical runner
`./ezkey-tests/scripts/run-mobile-real-device.sh` (JUnit API + Maestro UI + compact RCA). Single-flow
inventory still uses [`maestro/README.md`](maestro/README.md) and `scripts/run-real-device-pilot-maestro.sh`.
On failure, read `SESSION-table.md` then `iterations/<n>/rca.md` before full Maestro logs. F2b camera/QR
is out of scope. Campaigns keep the screen awake for the run (see `maestro/README.md` § Screen stay-awake).
StrongBox physical checklist (MOB-006): [`docs/MOBILE_STRONGBOX_MANUAL_CHECKLIST.md`](docs/MOBILE_STRONGBOX_MANUAL_CHECKLIST.md).

## Production-clean test automation

- Canonical contract: [`docs/MOBILE_TEST_AUTOMATION_PRODUCTION_CLEAN.md`](docs/MOBILE_TEST_AUTOMATION_PRODUCTION_CLEAN.md).
- **Release / production-intent builds** must not activate F2a enrollment seed bypass, respond-path
  flow trace, or pending-auth debug panel — even if a local `.env` still has those flags set for
  harness work.
- F2a availability = native **debug** build type (`BuildConfig.DEBUG`) + explicit env enable +
  ack `F2A_TEST_ONLY`. Do **not** equate this with React Native `__DEV__`.
- Release install script runs `scripts/assert-release-production-clean-env.sh` before Gradle.
- Do not reintroduce `RespondMitmLabControl` or in-app respond MITM tamper into a release/Play JS
  bundle (removed 2026-04; Play malicious-behavior risk).
- When `mobile-doctor-curated` or a skeptical review flags harness/bypass code: read the contract
  first; missing mechanical gates are P1; gated intentional harness code is not.

## Mobile doctor-curated pass

- Keyword for humans and agents: **`mobile-doctor-curated`**.
- Purpose: a **punctual** React Native + Kotlin + Swift hygiene pass (react-doctor + Semgrep +
  Detekt, plus the iOS lane on macOS: SwiftLint curated set + Periphery → curated P1/P2/P3
  shortlist). **Not** a CI gate and **not** a zero-warning campaign.
- Default commands from `ezkey_mobile/`:

```bash
yarn doctor:curated
./scripts/mobile-doctor-curated.sh
```

  Optional: `--skip-react-doctor`, `--skip-semgrep`, `--skip-detekt`, `--skip-swiftlint`,
  `--skip-periphery`, `--curate-only`. iOS lane: `brew install swiftlint periphery`, and run
  `yarn ios:test` first when Swift changed (Periphery reads its index store).
- Outputs under `logs/mobile-doctor/` (gitignored via root `logs/`):
  - `mobile-doctor.curated.md` — human-readable shortlist + planning contract
  - `mobile-doctor.curated.json` — machine-readable summary
  - `raw/` — react-doctor / Semgrep / Detekt inputs
- Config: `config/mobile-doctor/suppressions.json` (reasons required).
- Campaign decision notes (HITL): `product-docs/global/hygiene/mobile-doctor/` (copy `TEMPLATE.md`).
- Trace (hygiene, not program): dedicated branch + PR; do **not** invent `I-*` / `TB-*` per finding.
- Authority: `product-docs/global/mobile-doctor-curated-evaluation-2026-07-11.md`,
  `I-2026-07-11-mobile-doctor-curated-hygiene`, `TB-2026-07-11-mobile-doctor-curated-mvp`.

### HITL contract (mandatory for cold agents)

When the operator asks for a **`mobile-doctor-curated`** improvement pass:

1. Run the script; read `logs/mobile-doctor/mobile-doctor.curated.md`.
2. Propose a **small prioritized lot** (usually 3–6 items), not a zero-warning campaign.
3. **Before any code change — interactive HITL loop:** iterate **one finding at a time**; wait for
   Go / No-Go / suppress / skip on that item before the next. Do not replace dialogue with one dense
   options matrix.
4. **Fuzzy signal rule:** if the finding cannot be tied clearly to source, **skip**.
5. **If it ain't broken, don't fix it** — especially in crypto / keystore / proof-token code.
6. Record decisions in a dated campaign note under `product-docs/global/hygiene/mobile-doctor/`.
7. Only then implement accepted fixes on a **dedicated hygiene branch + PR**; put the briefing in
   the PR body. Modest low-signal allotment after high-signal items is allowed when the operator agrees.