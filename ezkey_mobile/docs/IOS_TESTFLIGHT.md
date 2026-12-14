# Ezkey Mobile — iOS TestFlight distribution

iOS counterpart of the Play internal-track path in
[`MOBILE_PLAY_PUBLISHING.md`](MOBILE_PLAY_PUBLISHING.md). Scope: getting a signed Release build to
beta testers through TestFlight. App Store production is out of scope (#152).

## Account and identifiers

| Item | Value |
|------|-------|
| Apple Developer Program | Individual, team **Marc Gagnon**, Team ID `YZZ2XK2NPR` (active since 2026-12-01) |
| Bundle ID (Release) | `org.ezkey.mobile` (Debug: `org.ezkey.mobile.debug`, never uploaded) |
| App Store Connect name | **Ezkey Authenticator** (launcher name stays **Ezkey**) |
| Signing | Xcode automatic signing; `DEVELOPMENT_TEAM` set in the project |
| Export compliance | **No declaration in the app.** `ITSAppUsesNonExemptEncryption` stays absent (ADR-0022). The App Store Connect answer for build `202612110152` was given per ADR-0022 (encryption limited to the Apple operating system). Added by #1640 on 2026-12-03 without that decision, removed on 2026-12-09. Analysis: [`mobile-encryption-export-position-2026-12.md`](../../docs/security/mobile-encryption-export-position-2026-12.md); decision: ADR-0022 (final, 2026-12-14, #1260). |

The uploading Mac must have Xcode signed in to the team (Xcode > Settings > Accounts). The first
archive creates the Apple Distribution certificate and registers the App ID through
`-allowProvisioningUpdates`.

## Testers

TestFlight has two kinds of testers, unlike Play's single email list on the internal track:

- **Internal:** members of the App Store Connect team (up to 100). No Apple review; a build is
  available minutes after processing.
- **External:** anyone invited by email or public link (up to 10,000). The first build of each
  version goes through **Beta App Review** (usually under 24 h); later builds of the same version
  usually skip it.

Ezkey beta testers are **external testers by email** (Marc's decision, 2026-12-02): no access to the
developer account is handed out. Beta App Review needs a way to exercise the app; give the
reviewer notes on how to enroll (a demo enrollment QR from the community instance) in the TestFlight
**Test Information** page.

Builds expire 90 days after upload.

## Version policy

Same product line as Android ([`MOBILE_PLAY_PUBLISHING.md`](MOBILE_PLAY_PUBLISHING.md) § Versioning
policy): `MARKETING_VERSION` = `package.json` `version`. The build number (`CFBundleVersion`) is a
UTC timestamp `YYYYMMDDHHMM` set at archive time: it always increases, so no App Store Connect lookup
and no bump commit are needed. It is independent of Android's `versionCode`.

## Upload

From `ezkey_mobile/`:

```bash
./scripts/ios-testflight-upload.sh --dry-run   # signed archive + local .ipa, nothing sent
./scripts/ios-testflight-upload.sh             # archive + upload to App Store Connect
```

The script builds with an **empty env file** (checked by
`assert-release-production-clean-env.sh`), so test-only flags and a localhost API URL cannot reach a
TestFlight build; the enrollment QR carries the Auth API URL. Output goes to
`build/testflight/<build-number>/` (git-ignored).

The pre-upload `.ipa` inventory passed on 2026-12-09 (build 202612091600) and ADR-0022 is **final**
(2026-12-14). Repeat `./scripts/ios-ipa-crypto-inventory.sh build/testflight/<build>/export/EzkeyMobile.ipa`
when a re-check trigger fires. It fails if the export-compliance key is present, a library is
bundled, or any binary carries its own cryptography library
([ADR-0022](../../product-docs/global/architecture-decisions.md) § Validation).

Two things the script does on purpose:

- **Unsigned archive, signed export.** Automatic signing would sign the archive for development
  first, which fails with "Your team has no devices" until an iPhone is registered. The export step
  signs for App Store distribution, which needs no device.
- **dSYM warnings are expected.** The upload warns that `React.framework`,
  `ReactNativeDependencies.framework` and `hermesvm.framework` have no dSYM: they ship prebuilt.
  Crash reports still symbolicate the app's own code.

After upload, App Store Connect processes the build (about 5 to 30 minutes). Then, in
App Store Connect > Ezkey Authenticator > TestFlight: add the build to the external group, fill in
**What to Test**, and submit for Beta App Review when asked. Promotion to testers stays a human
action, as on Play.

## Upload history

Times are Eastern. The build number is the UTC timestamp of the archive. A real upload leaves no local
`.ipa`, so the encryption inventory is run on the `--dry-run` export of the same commit just before it.

| Build | Uploaded | From `main` | What it is | State (as of 2026-12-14) |
|-------|----------|-------------|------------|--------------------------------|
| `202612021411` | 2026-12-02 09:14 | before the code-selected pull (#1651) | First TestFlight build (#1640), made while the plist still carried the export-compliance key | **Expired** by the owner on 2026-12-10; never given to a tester |
| `202612091906` | 2026-12-09 14:30 | `cca4405c9` | First build with the code-selected pull; no export-compliance key (#1740). Its dry-run twin `…1904` passed the inventory | Ready to submit. **Not for testers**: it predates #1781 (paste the enrollment code) and the iPhone wording of *What's new* (#1798), so an examiner or tester could not enroll on one device and would read "Android". To expire now that `202612110152` is approved and distributed. Whether this build was expired is not recorded |
| `202612110152` | 2026-12-10 20:56 | `88e6891d9` (#1798 merged; also holds #1796, docs and a Gradle comment) | Build `0.2.0` for the first external tester. Dry-run `202612110150` on the same commit: lint, typecheck, 545 tests, `ios:lint`, signed export and inventory all passed. Encryption answer given per ADR-0022 | **Approved and distributed** to 1 external tester, who installed it on 2026-12-12. That tester completed a real enrollment on a physical iPhone against the community instance (ezkey.online) via its Demo Login integration. Community-instance audit log, 2026-12-12, Demo Login: attempt 367 ACCEPTED at 13:03 ET, attempt 368 REJECTED at 13:05 ET, attempt 369 ACCEPTED at 13:06 ET (approve and deny). Verified by the owner as global admin. Tester feedback is still pending |

Order that worked on 2026-12-10: sync PR merged → worktree on `origin/main`, clean tree →
`yarn install --immutable`, `pod install` → `yarn lint`, `typecheck`, `test`, `ios:lint` → `--dry-run` →
`ios-ipa-crypto-inventory.sh` on its `.ipa` → real upload on the owner's go.

Before submitting a build to **Beta App Review**:

- The privacy URL in *Test Information* must describe the iOS app (the policy of 2026-12-08 covered only
  Android; see #1797), and the page must be deployed, not only merged.
- The notes for the reviewer need an enrollment code that is still valid at review time (a pending
  invitation lasts 7 days unless `expiresAt` says otherwise, `docs/ENDPOINT.md`), and it must not be the
  tester's: a code enrolls once.
- Groups: **internal** groups hold App Store Connect users (account access), **external** groups hold
  testers by email. The owner's decision of 2026-12-02 is external, by email.
- The *Distribution* page of the app is the public App Store listing; TestFlight does not use it.

**Automation direction:** a CI workflow (App Store Connect API key, fastlane or `xcrun altool`) can
follow the Android pipeline idea
[`I-2026-11-24-mobile-android-release-pipeline`](../../product-docs/global/backlog/ideas/I-2026-11-24-mobile-android-release-pipeline.md)
once the manual path has shipped a few builds.
