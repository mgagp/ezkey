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
| Export compliance | **No declaration in the app (decision pending, #1260).** `ITSAppUsesNonExemptEncryption` is absent on purpose: the position is analysed and decided first (maintainer lock on #1260), so App Store Connect asks the question for each build until then. Added by #1640 on 2026-12-03 without that decision, removed on 2026-12-09. Analysis: [`mobile-encryption-export-position-2026-12.md`](../../docs/security/mobile-encryption-export-position-2026-12.md); decision: ADR-0022 (provisional). |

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

**Before the first upload, and on every build until ADR-0022 is final:** inspect the exported
.ipa with `./scripts/ios-ipa-crypto-inventory.sh build/testflight/<build>/export/EzkeyMobile.ipa`.
It fails if the export-compliance key is present, a library is bundled, or any binary carries its
own cryptography library. Result of the first run (2026-12-09, 202612091600): pass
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

**Automation direction:** a CI workflow (App Store Connect API key, fastlane or `xcrun altool`) can
follow the Android pipeline idea
[`I-2026-11-24-mobile-android-release-pipeline`](../../product-docs/global/backlog/ideas/I-2026-11-24-mobile-android-release-pipeline.md)
once the manual path has shipped a few builds.
