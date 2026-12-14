# Ezkey Mobile — iOS / Android parity checklist

Status of the iOS rebuild (issue #152, ADR-MOB-0005) against the Android reference app, area by
area. Written for phase 7 (`plans/mobile_ios_phase_7_auth_flow_parity_and_hardening.plan.md`),
recorded 2026-11-03, last synced 2026-12-10 (see *Sync with Android*). Parity is judged on **trust boundaries** (keys, secrets, signatures, wipe),
not on screens: all TypeScript (screens, flows, protocol, signed-payload checks) is shared, so
behavior differs only where the native layer or the OS differs.

## Sync with Android

**iOS synced through:** `18cc6e70d` (main, 2026-12-10; sync PR for #152, previous sync `66712692c`)

Android is the reference: features land there first, and iOS catches up in a periodic sync. The line
above is the last `main` commit an iOS sync reviewed; a sync PR moves it to the `main` commit its
branch started from (commits merged meanwhile stay for the next sync). Change it only in a sync
PR, never by hand elsewhere. Procedure:

1. `scripts/ios-sync-report.sh` lists the `ezkey_mobile` commits since that line, tagged by iOS
   impact. Each `⚠` (Android native code, no iOS change) gets a port or a one-line reason here.
2. Baseline on the branch: `yarn install`, `bundle exec pod install`, `yarn lint && yarn typecheck
   && yarn test`, `yarn ios:lint`, `yarn ios:test`.
3. Native dependency upgrades that touch stored data (Keychain, AsyncStorage): install the build of
   the previous sync on the simulator, enroll, install the new build over it, then approve and
   clear-all. A fresh install does not prove an upgrade. Both builds must share one bundle id, or
   the second installs beside the first and finds nothing: build both in Debug with
   `FORCE_BUNDLING=1` (JS embedded, no Metro) and the same `PRODUCT_BUNDLE_IDENTIFIER=...` override
   on the `xcodebuild` command line.
4. Clean-start stack, then the shared Maestro flows on the iOS Debug build (`pilot_enrollment_*`,
   `pilot_pending_*`, `ios_*`); the `ezkey-tests` `mobile-real-device-tests` profile creates the
   enrollments and auth attempts and asserts their server status. `yarn ios:test` reinstalls the Debug app
   without embedded JS on the same simulator: reinstall the `FORCE_BUNDLING=1` build (or start
   Metro) before the Maestro flows.
5. Update the tables below and the line above in the same PR.

Sync log: 2026-11-06 #1236 (language, sensitive screens); 2026-12-01 #1627, `7308d9d90` → `e4fe80f33`
(Keychain 11 upgrade, proof-token-only bind, Debug identity, app icon, #1353, #1530, Maestro fixes). Its `⚠`
commits: #1330 ported (Debug identity); #1288 and #1544 (conscrypt, Ed25519 on old Android) need
nothing, iOS verifies with CryptoKit; #1345 (Gradle wrapper pin) is Android build tooling. 2026-12-06,
`e4fe80f33` → `79f6b422e` (code-selected pull #1651, contextual authentication retired #1650, code on
every attempt #1649). Its `⚠` commits need nothing on iOS: #1650 and #1651 change only the Kotlin
verifier test and its fixture notes (the signed strings are built in shared TypeScript), #1613 and
#1639 only `build.gradle`. Found on iOS and fixed in the sync: on iPhone SE the number pad hid
*Continue* on the code step, with no way to dismiss it. 2026-12-09, `79f6b422e` → `66712692c` (17 mobile
commits: attempts coexist up to a cap #1652, localized failed-respond message #1685, keyboard fix on the
code step #1736, JavaScript dependency lots, `compileSdk` 37). Its `⚠` commits need nothing on iOS: #1711
and #1731 change only Android Gradle files (`versionCode`, `compileSdk`, `androidx.biometric`; iOS uses
LocalAuthentication), #1719 is Android documentation. Checked on `66712692c`: `yarn lint`, `typecheck`,
`test` (531), `ios:test` (XCTest), and a signed Release archive exported with `ios-testflight-upload.sh
--dry-run` (not uploaded). Runtime on simulators for this range is the #1736 evidence of 2026-12-08
(iPhone 18 Pro and SE size, approve and deny); this sync did not rerun the Maestro flows. 2026-12-10, `66712692c` → `18cc6e70d` (13 mobile commits: Android floor 37 and bundled Conscrypt deleted #1756, dead floor branches and the in-app language fallback removed #1761, paste the enrollment code in release builds #1781, `versionCode` 9 and 10, a lockfile-only dependency bump). Its `⚠` commits need nothing on iOS: #1739 and #1759 change only `versionCode` in `build.gradle`, #1758 is Kotlin comments and documentation, and #1756 is the Android floor and the removal of Conscrypt, which iOS never bundled (CryptoKit verifies Ed25519); its shared TypeScript is the Android floor constant, two Android-only messages and the license snapshot. #1761 touched two Swift comments (`EzkeyCryptoModule`, `EzkeyLocaleModule`) and the shared language code, covered by `yarn ios:test` and Jest. Found on iOS and fixed in the sync: the *What's new* screen (Settings → What's new) is shared and read "Ezkey Mobile for Android" and "Android 17 or later" on an iPhone; it now has an iPhone wording (`*_ios` keys, i18next context, EN and FR; the iOS version follows the deployment target, 15.5). Checked on `18cc6e70d`: `yarn lint` (0 errors), `typecheck`, `test` (545), `ios:lint`, `ios:test` (XCTest), and a signed Release archive exported with `ios-testflight-upload.sh --dry-run` (not uploaded) whose `.ipa` passes `ios-ipa-crypto-inventory.sh`. Runtime on an iPhone 18 Pro Max simulator (iOS 27.0), Release build of the branch: Settings → What's new shows the iPhone wording in English and in French, and Maestro `enrollment_paste_code_release.yaml` passes (paste field visible in Release, the F2a bypass field absent, a malformed code rejected with *Invalid enrollment code*, no bind). Not run in this sync: the paste happy path with a real Admin UI code, which consumes a code and belongs to the real-iPhone walk (step 6); the other Maestro flows.

Legend: **=** same behavior · **≈** equivalent by a different mechanism (reason given) · **—** not
applicable on this platform · **≠** accepted, intentional difference · **open** not proven yet.

## Core flow and protocol

| Area | Android | iOS | Status | Evidence |
|------|---------|-----|--------|----------|
| `bind` / `verify` / `pending` / `respond` | Shared TypeScript | Shared TypeScript | **=** | iOS simulator against the local stack, 2026-11-02: enroll (F2a seed), test authentication request, Approve ([IOS_SETUP.md](IOS_SETUP.md) § step 5) |
| Signature format (SHA256withECDSA, DER, low-S) | Kotlin | Swift / CryptoKit, normalized to low-S | **=** | XCTest `EzkeyCryptoCodecTests`; the Auth API rejects high-S, and the e2e run passed |
| Signed-result trust checks (Ed25519 verify, fail-closed algorithm checks, ADR-MOB-0003) | Shared TypeScript + native `verify` | Shared TypeScript + native `verify` | **=** | XCTest bridge tests (`EZK_*` codes), Jest |
| Proof token (CSPRNG) | `SecureRandom` | `SecRandomCopyBytes` | **=** | Same wire format, XCTest |
| Code step before the pull (#1651) | Shared TypeScript; *Continue* above the input (#1730). Edge-to-edge does not resize the window, so the screen pads by the measured keyboard overlap and scrolls | Shared TypeScript; *Continue* above the input (#1730). The number pad has no dismiss key, so the screen scrolls above it, keeping the input visible when large text does not fit | **≈** | Simulators, 2026-12-07: approve and deny on iPhone 18 Pro and SE (3rd gen); wrong, replaced and time-expired codes select nothing on SE; largest accessibility text on SE keeps the input visible and reaches *Approve*. Android emulator: approve and deny. After #1730 (2026-12-08), 2 and 6 digit codes with the keyboard open: approve and deny on the Android emulator, iPhone 18 Pro and SE (3rd gen) simulators; largest accessibility text on SE shows *Continue* and all six digits and reaches approve. No physical device |
| Leave-as-deny, pending TTL, no background polling (ADR-MOB-0001) | Shared TypeScript | Shared TypeScript | **=** | Jest (FSM) |

## Keys and local secrets

| Area | Android | iOS | Status | Evidence |
|------|---------|-----|--------|----------|
| Enrollment key (EC P-256, one per enrollment) | Android Keystore, StrongBox when available | Keychain item holding a Secure Enclave key (device) or a software key (simulator) | **≈** | XCTest key lifecycle |
| Storage tier reported to the Auth API | `STRONG` (StrongBox) / `STANDARD` (TEE) / `NONE` | `STRONG` (Secure Enclave) / `NONE` (simulator, by policy) | **done** (2026-12-12) | iOS has no TEE-without-SE tier; a simulator never claims `STRONG`. On the 2026-12-12 iPhone walk the community-instance enrollment record shows security level Strong Isolation, the Secure Enclave / `STRONG` tier (owner, 2026-12-14) |
| Local authentication before signing | BiometricPrompt | `LAContext` `.deviceOwnerAuthentication` | **≈**; deferred to #1634 (owner decision 2026-12-14) | Simulator only (Face ID simulation). The real Face ID or passcode prompt is deferred to [#1634](https://github.com/mgagp/ezkey/issues/1634), outside v0.2.0 |
| Long-lived secrets (proof token, integration public key) | AES/GCM seal key per installation, ciphertext in AsyncStorage (ADR-MOB-0006, MOB-017) | One Keychain item per secret per enrollment, `AfterFirstUnlockThisDeviceOnly`, never synchronizable (`cloudSync: false`, react-native-keychain 11, #1384) (ADR-MOB-0007) | **≈** | Isolation is per enrollment on iOS (the item name contains the installation-scoped local enrollment id), finer than per installation. Simulator, 2026-12-01: items carry `sync=0`, `pdmn=cku`; an enrollment made by the #1236 build (Keychain 10) is read, signs an approval (`ACCEPTED`) and is wiped by clear-all after an in-place upgrade to the Keychain 11 build |
| Clear-all (Danger Zone) is a true local reset (MOB-015) | Deletes metadata, sealed payloads, every `ezkey_seal_*` key | Deletes metadata and every enrollment secret item in the Keychain, orphans included (prefix sweep) | **=** | Jest `enrollmentStorage` / `secureStorage` (sweep, fail-open) |
| Reinstall | The OS deletes the app's Keystore keys | Keychain survives uninstall: enrollment keys are purged before first use (fail-closed); orphaned secret items stay unreachable until the next clear-all | **≈**; physical purge deferred to #1634 (owner decision 2026-12-14) | XCTest purge probe (seed → uninstall → check). The physical reinstall purge is deferred to [#1634](https://github.com/mgagp/ezkey/issues/1634), outside v0.2.0 |

## Platform features

| Area | Android | iOS | Status | Note |
|------|---------|-----|--------|------|
| QR enrollment capture | VisionCamera + ML Kit | VisionCamera + AVFoundation object output; `NSCameraUsageDescription` restored 2026-11-06 (lost in the rebuild, iOS ends an app that requests the camera without it) | **done** (2026-12-12) | The simulator has no camera; F2a bypass for tests. On the physical iPhone walk the camera and QR capture work (1 external tester, TestFlight `0.2.0 (202612110152)`, owner 2026-12-14) |
| What's new screen (Settings) | `releaseNotes.*`, Android wording ("Ezkey Mobile for Android", "Android 17 or later") | iPhone wording through the same keys with the `ios` i18next context (`title_ios`, `intro_ios`, `requirementsBody_ios`); "iOS 15.5 or later" must follow `IPHONEOS_DEPLOYMENT_TARGET` | **=** | Found 2026-12-10: the screen is shared and said Android on iPhone. Jest `ReleaseNotesScreen` (both platforms) and `releaseNotesContext` (the real i18next library on the real resources) |
| Paste the enrollment code (#1185, #1781) | Shared TypeScript: "Can't scan?" field on the scan stage, release builds | Same screen; system paste only, no clipboard library | **=** | Jest `EnrollmentWizardScreen`, `useEnrollmentWizard`; Maestro `enrollment_paste_code_release.yaml` on an iPhone simulator, 2026-12-10 (field visible in Release, malformed code rejected, no bind); the happy path with a real code is the device walk |
| No-telemetry guard | CI: no `datatransport` in the APK (#1147, #1150) | CI: no telemetry pod, privacy manifests declare no tracking or collection (`ios-privacy-check.sh`) | **≈** | iOS does not link ML Kit |
| App language (#1157) | Settings → App languages (Android 13+), `LocaleManager` | Settings → Ezkey → Language, `AppleLanguages` in the app's own defaults; declared in `CFBundleLocalizations` | **≈** | XCTest `EzkeyLocaleModuleTests`, Maestro `ios_language.yaml`, `ios_language_system_settings.yaml`. iOS relaunches the app after a change in Settings, hides the row on a phone with one language, and treats the phone's first language as no choice (the app then shows System default). Permission prompts (`fr.lproj/InfoPlist.strings`) follow an in-app change at the next launch. Time format seen on the simulator with a fr-CA phone: `09:02` (Android: `09 h 02`) |
| Screenshots on Approve / Deny (#1154) | Blocked (`FLAG_SECURE`) | **Not blocked**: iOS has no public API for this | **≠** | Accepted as intentional with Marc, 2026-11-06: the request is short-lived and the key signature carries the guarantee. The known workaround (a secure text field layer) relies on undocumented behavior: judged too fragile for now, so not a final decision on it |
| App switcher / Recents thumbnail on Approve / Deny (#1154) | Hidden (`FLAG_SECURE`) | Hidden: cover window shown when the scene deactivates | **≈** | Simulator, 2026-11-06: snapshot in `Library/SplashBoard` is blank on Approve / Deny, normal on other screens; XCTest `EzkeyWindowSecurityModuleTests` |
| Screen recording / mirroring on Approve / Deny (#1154) | Black in the recording, the user keeps the screen | Cover with a notice on the phone too; Approve and Deny are blocked until the capture stops | **≈**; deferred to #1634 (owner decision 2026-12-14) | XCTest only: the simulator does not report a capture (`UIScreen.isCaptured`). Cover during a real screen recording is deferred to [#1634](https://github.com/mgagp/ezkey/issues/1634), outside v0.2.0 |
| Third-party overlays on Approve / Deny (#1154) | Hidden, obscured touches dropped | No third-party overlays on iOS | **—** | |
| Backup and device transfer of enrollment metadata (#1154) | Excluded (`data_extraction_rules.xml`) | AsyncStorage directory excluded from backup by the library's default; Keychain items are `ThisDeviceOnly` | **=** | Simulator, 2026-11-06: attribute `com_apple_backup_excludeItem` on `RCTAsyncLocalStorage_V1`. `Library/Preferences` is backed up: no secret there (install marker, language, appearance) |
| Open source notices | Maven + JS + C/C++ in `react-android` | CocoaPods (RN, Hermes) + JS + C/C++ in `ReactNativeDependencies` | **=** | #1149, #1153; Maestro `ios_licenses.yaml` |
| Appearance (Light / Dark / System default, #1156) | Per-app night mode (`UiModeManager`), kept by the system: splash, system dialogs and first frame match from the next cold start | Choice kept in `UserDefaults`, applied to the window by `SceneDelegate` before React Native starts; plain launch screen (`AppBackground` color, light / dark variants) | **≈** | #1188; XCTest `EzkeyAppearanceModuleTests`, Maestro `ios_appearance.yaml`. iOS limit: the launch screen follows the system appearance (no API applies an app's choice there), so an app on Light with the phone in dark shows a dark launch screen, then the light app with no flash |
| Debug install identity (#1330) | `org.ezkey.mobile.debug`, label "Ezkey Dev", amber icon background; release guard in Gradle and `assert-release-identity.sh` | Debug configuration: `org.ezkey.mobile.debug`, display name "Ezkey Dev" (`EZKEY_DISPLAY_NAME`), amber icon `AppIcon-Dev`; release guard in `scripts/ios-lint.sh` (CI) | **=** | Simulator, 2026-12-01: Debug and Release installed side by side with their own data and icons |
| App icon | Adaptive launcher icon from `logo.svg` on `#d6e6ff` (`generate_android_launcher_icons.py`) | Single-size 1024 px opaque icon from the same `logo.svg` and colors (`generate_ios_app_icon.py`): `AppIcon` (Release), `AppIcon-Dev` (Debug) | **=** | Added 2026-12-01 (the rebuilt `ios/` had none). iOS applies its own mask and glass effect |
| Build info on About | `BuildConfig` | Built Info.plist (`EzkeyBuildTimestamp`, `EzkeyGitShortSha`) | **=** | |
| In-app update prompt | Google Play flexible update | — | **—** | The App Store updates apps itself; TypeScript no-ops |
| 16 KB page-size alignment | CI check | — | **—** | Android-only constraint |
| OS floor | `androidOsSupport.ts` | iOS 15.5 | **≈** | [IOS_SETUP.md](IOS_SETUP.md) § platform support floor |

## Tests and CI

| Layer | Android | iOS |
|-------|---------|-----|
| Shared logic | Jest (`yarn validate`, Linux CI) | same |
| Native unit tests | JVM unit tests (`android-jvm-unit-tests`) | Hosted XCTest `EzkeyMobileTests` (`yarn ios:test`, CI `mobile-ios`) |
| Native lint | Detekt (curated pass) | swift-format + SwiftLint, strict (`yarn ios:lint`, CI) |
| UI flows | Maestro | Maestro (`back` and long texts behave differently, see [IOS_SETUP.md](IOS_SETUP.md)). Debug build only: the first tap low on the screen (about the bottom 85 pt) after a cold start can be lost, so the enrollment flows tap the FAB again on iOS when the wizard did not open (Release: first tap works, 3/3, 2026-12-01) |
| Real device | Documented churn and StrongBox checklists | **done** (2026-12-12; evidence under Follow-up) |

## Follow-up backlog

**Essential path closed (owner decision 2026-12-14).** Step 6 is closed for v0.2.0. Walked on a
physical iPhone on 2026-12-12, TestFlight `0.2.0 (202612110152)`, 1 external tester
(`plans/mobile_ios_phase_6_real_device_bind_verify.plan.md`):

1. Real enrollment against the community instance (ezkey.online) via its Demo Login integration,
   then both the approve and deny paths. Community-instance audit log the same day, Demo Login:
   attempt 367 ACCEPTED at 13:03 ET, attempt 368 REJECTED at 13:05 ET, attempt 369 ACCEPTED at
   13:06 ET. Verified by the owner as global admin. The camera and QR capture work. The
   community-instance enrollment record shows security level Strong Isolation (Secure Enclave /
   `STRONG`). Tester feedback is still pending.

Deferred to [#1634](https://github.com/mgagp/ezkey/issues/1634) (owner decision 2026-12-14), outside
the v0.2.0 release, and not blocking:

- the real Face ID or passcode prompt
- the reinstall purge
- the cover during a screen recording
- the Android on-device step 6 walk (vc11 is released to Play internal testers; see
  [`MOBILE_PLAY_PUBLISHING.md`](MOBILE_PLAY_PUBLISHING.md))

**Later (not core):**

- App Store publication: privacy "nutrition label" (counterpart of Play Data safety), signing,
  listing. Only when App Store distribution is in scope.
- Optional: sweep orphaned Keychain secrets at first launch after a reinstall, not only on
  clear-all. Low value: the items are unreachable without their metadata and enrollment key.
- `android:com.parse.bolts:bolts-tasks` has a license link but no bundled text (Android, #1149).
