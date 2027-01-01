# Ezkey Mobile — Android platform support floor

**Status:** Product policy (documented 2026-07-22; reviewed 2026-12-09, #1745)  
**Next review due:** **2027-03** (quarterly, every 3 months)  
**Keyword / habit:** Platform support floor — quarterly review

This document makes the Android OS support floor for the Ezkey **reference** mobile app an
**explicit product decision**. It is not an accidental leftover from a React Native compile default.

Related:

- Build values today: `ezkey_mobile/android/build.gradle` (`minSdkVersion`, `targetSdkVersion`)
- Crypto Keystore flag hygiene (separate): MOB-012 — **Fixed** 2026-07-23 (API 35+ gate in `EzkeyCryptoModule`)
- Play operations: `MOBILE_PLAY_PUBLISHING.md`, `MOBILE_PLAY_RELEASE_READINESS_AUDIT.md`

---

## Decision (2026)

| Field | Value |
| --- | --- |
| **Supported floor** | Android **17+** (decided 2026-12-09, Marc, #1744) |
| **Corresponding `minSdkVersion`** | **37** |
| **Not supported** | Android 16 and below |
| **Accepted cost** | About **0.9%** of devices today (Google data 2026-10-01); see the market snapshot |
| **Previous floor** | Android 12+ (`minSdk` 31, ~77.7% of devices in the same data), from #407 until #1744 |

**Rationale (short):** Ezkey is a self-hosted cryptographic MFA client we control, run as a lab with no
Android adopter in the coming months. API 37 is the first level where the platform verifies
Ed25519 on its own, so it lets the app delete the bundled Conscrypt library (and the export-position
trigger it carries, ADR-0022). Measured on emulators with RFC 8032 vectors through the real verifier:
API 33 and 34 have no Ed25519 `KeyFactory`; API 35 and 36 expose only the Android Keystore one; API 37
works. Cost and reversibility: reverting is a small change (restore Conscrypt, scoped to Ed25519), and
adoption of API 37 is expected to grow on its own. A raise to 33 was proposed first and withdrawn when
validation failed. The quarterly review tracks the API 37+ share; **about 25% is a soft signal**
that the floor suits a wider audience (see the checklist below).

---

## Market snapshot (Google distribution data, 2026-10-01)

Source class: Google Android Studio distribution data (devices that contacted Play in a 7-day
window), read through the [composables.com mirror](https://composables.com/android-distribution-chart.md)
on 2026-12-09 (Google's JSON was not fetched directly). Figures move; refresh them at each review.
The December 2025 snapshot is in git history.

| Floor `minSdk` | OS | Approx. coverage | Approx. excluded | Reading |
| --- | --- | --- | --- | --- |
| 29 | Android 10+ | 93.9% | 6.1% | Broad |
| 30 | Android 11+ | 88.2% | 11.8% | Broad |
| 31 (previous floor) | Android 12+ | 77.7% | 22.3% | Floor until #1744 |
| 33 (proposed, withdrawn) | Android 13+ | 68.1% | 31.9% | Would have cost 9.6 points; Conscrypt cannot be removed here |
| 34 | Android 14+ | 56.3% | 43.7% | A further 11.8 points; no Ed25519 `KeyFactory` (measured) |
| 35 | Android 15+ | 41.0% | 59.0% | Keystore-only Ed25519 `KeyFactory` (measured): Conscrypt still needed |
| 36 | Android 16+ | 26.3% | 73.7% | Same as 35 (measured) |
| **37 (floor, #1744)** | **Android 17+** | **0.9%** | **99.1%** | **First level where the platform alone works (measured); accepted cost** |

Version slices (same snapshot): Android 17 0.9%, 16 25.4%, 15 14.7%, 14 15.3%, 13 11.8%, 12 and 12L
9.6%, 11 10.5%, 10 5.7%, 9 and older about 6.1%.

### Security note (as of mid-2026; not re-verified 2026-12-09)

Platform security bulletins eventually drop older major versions (OEM patches may continue on some
devices). Treat “Google platform bulletin coverage” as one input to the quarterly review, not the only
one. Supporting Android 11 and below as a **promised** MFA client floor is no longer aligned with
Ezkey’s cryptographic-device posture.

---

## Policy vs code

| Layer | Value |
| --- | --- |
| Product / docs | This document: Android 17+ / API 37 |
| Gradle `minSdkVersion` | **37** (aligned with policy) |
| `targetSdkVersion` | **37** (AGP warns when `minSdk` exceeds `targetSdk`; Play publish requirements are met above 36) |
| `compileSdkVersion` | **37** (`androidx.biometric` in `android/app/build.gradle` needs 36.1 or later, #1724) |
| NDK | `ndkVersion` in [`../android/build.gradle`](../android/build.gradle) (r28+; 16 KB ELF / RELRO defaults). Known: it warns that platform 37 is beyond its maximum (35) and builds native code against 35. |

Debug, sideload, and Play builds from this tree refuse install on API &lt; 37. **Play device-catalog
filtering for end users applies after a published AAB that declares `minSdk` 37.**

---

## 16 KB page-size gate (Play + Pixel)

Play requires 16 KB page-size support for 64-bit devices when targeting Android 15+ (`targetSdk`
36 here). Official reference:
[Support 16 KB page sizes](https://developer.android.com/guide/practices/page-sizes).

**Rules for this repo:**

1. ABIs are **arm64-v8a** and **x86_64** only (no 32-bit).
2. `ndkVersion` is **r28+**, and all CMake native builds get
   `-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384` (NDK r28 alone pads LOAD to 16 KB
   but LLD still pads `GNU_RELRO` with 4 KB `common-page-size` unless raised).
3. Force **`androidx.datastore*`** to the version in [`../android/app/build.gradle`](../android/app/build.gradle) (fixes RELRO vs its previous pin). Conscrypt was removed in #1744.
4. Do **not** set `packagingOptions.jniLibs.useLegacyPackaging = true` — it does not fix RELRO.
5. After every release APK/AAB: run `./scripts/check-16kb-alignment.sh <artifact>`.
   - Fails on `PT_LOAD p_align < 0x4000` or `GNU_RELRO` end not 16 KB aligned.
   - APK also runs `zipalign -c -P 16 -v 4`.
   - Wired into `yarn android:bundle:release`, `build-install-release-clean.sh`, and CI.
6. **Allowlisted residuals (#659)** — keep tiny; exact basename match only; do not expand casually:
   - **Decision A:** React Native Maven prebuilts (`libhermestooling`, `libhermesvm`, `libjsi`,
     `libreactnative`, `libfbjni`, `libc++_shared`). No `libhermes` (RN ships `libhermesvm`).
     Reopen RN bump if Play rejects on these alone. This entry owns the measurement: the gate
     script, the CI comment and `MOBILE_PLAY_PUBLISHING.md` point here. Re-measure at every RN
     bump; last on RN 0.89.0 (2026-12-14, #1835): 38 PASS, 16 ALLOW (this list plus the
     third-party one below), 0 FAIL.
   - **Third-party AAR prebuilts** (not rebuilt by our NDK): Fresco `libimagepipeline` /
     `libnative-imagetranscoder` / `libnative-filters`, CameraX `libsurface_util_jni`,
     ML Kit `libbarhopper_v3` (x86_64).
   - Locally built libs (gesture-handler, VisionCamera, `libappmodules`, …) must **pass**.
   - Gate summary splits `ALLOW (RN …)` vs `ALLOW (third-party AAR …)` (plus `ALLOW total`).
   - On Windows (Git Bash), the gate resolves `llvm-readelf.exe` from PATH or
     `ndk/*/toolchains/llvm/prebuilt/windows-x86_64/bin` (no shim required).

Clean rebuild after NDK / linker-flag bumps: delete `android/app/build`, `android/build`,
`android/app/.cxx`, and each autolinked module’s `.cxx` under `node_modules/*/android/.cxx` if
present, then `assembleRelease` / `bundleRelease` (see `scripts/build-install-release-clean.sh`
and `scripts/bundle-release.sh`).

---

## Play Store lifecycle (when choices become actionable)

```text
Upload AAB --> minSdk baked in manifest/metadata
          --> Play device catalog filter (device API vs minSdk)
          --> Install or update offered (or not)
```

| Moment | What happens |
| --- | --- |
| **You set `minSdk` in Gradle and ship an AAB** | The floor becomes **distribution metadata**. There is no separate Play “policy form” for OS floor beyond what the binary declares (plus store listing copy you write yourself). |
| **User tries to install** | If device API &lt; app `minSdk`, Play **does not offer** the install (device incompatible). |
| **User already has an older build; you publish a higher `minSdk`** | Play **does not offer that update** on too-old OS versions. The user **keeps the last compatible build** until they upgrade the OS, clear the app, or sideload. |
| **App already running on a soon-to-be-unsupported OS** | Play does **not** show an in-app “update your OS” screen by itself. Ezkey ships its own in-app gate — see *In-app unsupported-OS gate* below. |

### `minSdk` vs `targetSdk` / `compileSdk`

- **`minSdk`**: who may **install** (and receive updates of that binary).
- **`targetSdk` / `compileSdk`**: modern behavior and Play **publish** requirements for new uploads.
  Ezkey targets 37, equal to `minSdk`. That does **not** by itself define the support floor.

---

## In-app unsupported-OS gate

`minSdk` blocks Play installs and updates, but a device can still run the app below the floor via
sideload, an old leftover build, or a debug artifact. The app therefore owns an explicit runtime
gate so operators never enroll or authenticate from an out-of-support OS without being told.

| Condition | Behavior |
| --- | --- |
| API level ≥ **37** | Normal app: navigation and Auth API flows mount |
| API level &lt; **37** | `UnsupportedOsScreen` replaces the whole app shell; no navigation, no enroll/pending calls |
| API level unresolvable, or non-Android | Treated as supported (fail-open; iOS is out of scope for this gate) |

- Floor constant and predicate: [`app/utils/androidOsSupport.ts`](../app/utils/androidOsSupport.ts)
  (`ANDROID_PRODUCT_MIN_SDK`) — keep in sync with Gradle `minSdkVersion`.
- Gate placement: [`app/providers/AppProviders.tsx`](../app/providers/AppProviders.tsx), after i18n
  initialization so the message renders in the operator's language (EN + FR).
- Copy stays honest and non-alarmist: state the floor, then one next step (update Android, or use
  another device). It is a support statement, not a security warning.

---

## Split from MOB-012 (Keystore unlocked-device flag)

| Topic | Mechanism | Change set |
| --- | --- | --- |
| **This policy** | Who we support / `minSdk` 37 | Docs + Gradle aligned |
| **MOB-012** | Runtime: `setUnlockedDeviceRequired(true)` is set on every new key. It was gated to API 35+ to avoid Android 12–14 platform bugs; with a floor of 37 the gate is always true and was removed (#1744). | **Fixed** 2026-07-23; gate removed with the floor raise |

---

## Floor pins and removals (inventory, 2026-12-09)

The question each quarter: **what pins the floor, and what would a one-level raise let us delete?**
A raise is worth it when the cost to the device pool is low **and** it improves posture, simplifies
maintenance or removes a compliance trigger (project posture:
[`product-intent.md`](../../product-docs/global/product-intent.md) § Reach and platform floor).

### Android (Gradle floor 31, decided 33)

| Item | What it needs or provides | Pinned to | Delete at 37? |
| --- | --- | --- | --- |
| `org.conscrypt:conscrypt-android` 2.10.0 (one file, `IntegrationKeyVerifier.kt`) | Ed25519 `KeyFactory` and `Signature`, plus a first-in-line JCA provider inserted process-wide; ships a native TLS/AES library; export-position trigger ([ADR-0022](../../product-docs/global/architecture-decisions.md)). Measured 2026-12-09: the platform has `Signature` Ed25519 from 33 but `KeyFactory` Ed25519 only at 37 (33, 34, 37 tested) | platform Ed25519 `KeyFactory` (API 37 or later) | **Done ([#1744](https://github.com/mgagp/ezkey/issues/1744), PR #1756)** |
| `Build.VERSION_CODES.S` guards in `EzkeyCryptoModule.kt` | `KeyInfo.getSecurityLevel()` | API 31 | Done (#1756) |
| `TIRAMISU` check in `EzkeyLocaleModule.kt`, `>= 33` in `appLanguage.ts` | per-app language | API 33 | Done (#1756 Kotlin; #1754 `appLanguage.ts` fallback and stored preference) |
| `O`, `P`, `R` guards in `EzkeyCryptoModule.kt` | StrongBox, device credential, `NO_PADDING` | API 26 to 30 | Done ([#1749](https://github.com/mgagp/ezkey/issues/1749)) |
| `androidx.core:core-splashscreen` (version in `android/app/build.gradle`) | post-splash theme switch (`installSplashScreen()`) | API 31 native splash; the library still carries the theme switch | No (kept) |
| `androidx.biometric` (version in `android/app/build.gradle`) | `BiometricPrompt` wrapper, device-credential fallback | API 23 | No |
| React Native (version in `package.json`), Hermes | runtime | API 24 | No (below our floor) |
| `play:app-update` (version in `android/app/build.gradle`) | Play in-app update | Play only | No |

**Conscrypt pinned the floor to the platform's Ed25519 `KeyFactory`, measured on emulators 2026-12-09 (RFC 8032 vectors through the real verifier):** absent at 33 and 34; at 35 and 36 `KeyFactory.getInstance("Ed25519")` resolves to the Android Keystore factory, which refuses an X.509 key spec; at 37 it resolves to the platform Conscrypt (`AndroidOpenSSL`) and the vectors pass. Marc decided to take API 37 (see the decision table). With a floor of 37 the `S`, `TIRAMISU` and `VANILLA_ICE_CREAM` guards in the Kotlin code are always true and go in the same change. **Reverting** (a lower floor later) means restoring Conscrypt, scoped to Ed25519: a small change.

### iOS (deployment target 15.5)

| Item | What it needs | Pinned to | Delete at 16 or 17? |
| --- | --- | --- | --- |
| React Native (version in `package.json`) | `min_ios_version_supported` | iOS 15.1 | No |
| `react-native-vision-camera-barcode-scanner` podspec | ML Kit floor; **not linked on iOS** (`react-native.config.js`) | iOS 15.5 | No (the 15.5 is inherited, costs nothing) |
| Swift/Objective-C code | no `#available` or version check in `ios/EzkeyMobile` | none | Nothing to delete |
| Xcode | rejects targets below iOS 15.0; Podfile `post_install` lifts pods to 15.5 | iOS 15.0 | No |

Reading: no code or library is pinned above React Native's own 15.1, so a raise would delete nothing.
Cost data is thin: Apple reported (June 2026) that 7% of iPhones able to run iOS 26 were on a version
earlier than iOS 18; a third-party counter (StatCounter, January 2026) showed iOS 16.7 at 2.2% and
iOS 15.8 at 1.8%. Decision: **keep 15.5**; raise when something becomes deletable or a library
raises its own floor.

## Review log

| Date | Floors | Decision | Next review |
| --- | --- | --- | --- |
| 2026-12-09 (#1745) | Android 31 now, **37 decided**, iOS 15.5 | Android: raise to 37 and delete Conscrypt (#1744), accepting 0.9% coverage; the 33 proposal was withdrawn after validation failed; dead pre-31 branches (#1749). iOS: keep 15.5, nothing deletable. Drift found: § 16 KB below says Conscrypt 2.7.0, Gradle has 2.10.0 (goes with Conscrypt in #1744). Not verified: Android Security Bulletin coverage by version. API 37+ share: **0.9%** (2026-10-01). | 2027-03 |

## Platform support floor — quarterly review

**Next review due: 2027-03**, then every 3 months.

Checklist:

1. Refresh Google distribution numbers (cumulative by API) and Apple's iOS adoption figures, and record the **share of the current floor and above** in the review log. **Soft signal: when API 37+ reaches about 25%, the floor is reasonable for a wider audience** (Marc, 2026-12-09). It is a signal to note and to revisit the audience, not an automatic action; below it the floor stands as a conscious choice.
2. Check which majors still appear in Android Security Bulletins and Apple security notes.
3. Re-run the inventory above: what pins each floor, what a one-level raise would delete.
4. Decide per floor: keep, raise, or stage. A raise or a removal is its own issue and PR; the
   review only decides and records (add a row to the review log, update **Next review due**).
5. If publishing a `minSdk` bump: release notes + Play listing honesty; smoke on the new floor API.

**Discoverability (no new methodology skill):**

- This file's **Next review due** line and review log
- `ezkey_mobile/AGENTS.md` (platform support floor directive)
- [`product-docs/global/hygiene/README.md`](../../product-docs/global/hygiene/README.md) lanes table
- [`HANDOFF-mobile-platform-support-quarterly-review.md`](../../product-docs/global/backlog/handoffs/HANDOFF-mobile-platform-support-quarterly-review.md)
- `MOBILE_PLAY_RELEASE_READINESS_AUDIT.md` release checklist item

---

## Follow-ups (actionable handoffs)

| # | Work | Route / evidence | Notes |
| --- | --- | --- | --- |
| 1 | Raise Gradle `minSdk` **24 → 31** + Play ship checklist | Completed in [PR #407](https://github.com/mgagp/ezkey/pull/407) | **Done** (Gradle + in-repo ship notes) |
| 2 | In-app unsupported-OS UX | Completed in [PR #408](https://github.com/mgagp/ezkey/pull/408); contract in *In-app unsupported-OS gate* above | **Done** (gate + EN/FR screen; Play still blocks fresh installs &lt; 31) |
| 3 | Quarterly floor review | [`HANDOFF-mobile-platform-support-quarterly-review.md`](../../product-docs/global/backlog/handoffs/HANDOFF-mobile-platform-support-quarterly-review.md) | First run **2026-12-09** (#1745); next **2027-03** |

MOB-012 (unlocked-device Keystore gate) is **done** — see campaign pass-2 / assessment §14.2.

Next: dead guards ([#1749](https://github.com/mgagp/ezkey/issues/1749)), the in-app language fallback ([#1754](https://github.com/mgagp/ezkey/issues/1754)). The quarterly review is calendar-driven (next 2027-03).

Do **not** create `I-*` / `TB-*` solely for this policy document. Promote to methodology backlog only
if a future floor change becomes a multi-sprint program.
