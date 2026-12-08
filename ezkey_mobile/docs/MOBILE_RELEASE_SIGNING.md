# Mobile release signing & versioning

How to produce a Play Store-ready Android App Bundle (AAB) for Ezkey Mobile.

## 1. Generate the upload keystore (one-time)

The **upload key** is what you use to sign every AAB you upload to the Play Console.
Google Play App Signing then re-signs the artifact with its own managed key before
distribution. If your upload key is ever lost or compromised, you can rotate it
through the Play Console without users needing to reinstall the app.

Generate the keystore once on your workstation, **outside this repository**:

```powershell
# From an empty directory of your choice (NOT the repo)
keytool -genkeypair -v `
  -keystore ezkey-upload.keystore `
  -alias ezkey-upload `
  -keyalg RSA -keysize 4096 -validity 10000 `
  -dname "CN=Ezkey, OU=Mobile, O=Ezkey, L=Pincourt, ST=QC, C=CA"
```

You will be prompted for a **store password** and a **key password**. Use long,
distinct values and store them in a password manager (1Password, Bitwarden, etc.).

> Recommended storage: keep the `.keystore` file in a password-manager attachment
> (or an encrypted offline backup), and keep a separate copy in
> `~/.gradle/ezkey-upload.keystore` on your dev machine for local builds.

## 2. Configure Gradle to find the keystore

Add the credentials to **`~/.gradle/gradle.properties`** (user-scope, never
committed). Replace the values with what you used above:

```properties
EZKEY_UPLOAD_STORE_FILE=C:\\Users\\<you>\\.gradle\\ezkey-upload.keystore
EZKEY_UPLOAD_STORE_PASSWORD=<store password>
EZKEY_UPLOAD_KEY_ALIAS=ezkey-upload
EZKEY_UPLOAD_KEY_PASSWORD=<key password>
```

When all four properties are present **and** the keystore file exists,
`android/app/build.gradle` registers a `release` signing config and uses it for
release builds. When any property is missing, release builds **fall back to the
debug keystore** with a loud warning so that local debug workflows keep working,
but the resulting artifact **cannot** be uploaded to the Play Console.

For CI, set the same names as `ORG_GRADLE_PROJECT_EZKEY_UPLOAD_*` environment
variables (Gradle automatically maps them to project properties).

## 3. Build a signed AAB

```bash
yarn android:bundle:release
```

That script runs `bundleRelease`, then
[`scripts/check-16kb-alignment.sh`](../scripts/check-16kb-alignment.sh) on the AAB (16 KB
PT_LOAD + GNU_RELRO gate; see [`MOBILE_ANDROID_PLATFORM_SUPPORT.md`](MOBILE_ANDROID_PLATFORM_SUPPORT.md)
§ *16 KB page-size gate*). Do not use `useLegacyPackaging` to silence failures.

The bundle lands at:

```
ezkey_mobile/android/app/build/outputs/bundle/release/app-release.aab
```

Verify the signature:

```bash
jarsigner -verify -verbose -certs app-release.aab
```

The output should contain `jar verified` and the certificate CN you set above
(`CN=Ezkey`). A **PKIX path building** error and a **missing timestamp** are
normal for this self-signed upload key — they do not mean the AAB is unsigned.
Verbose jarsigner also prints many lines of the form
`Entry … is signed in JarFile but is not signed in JarInputStream`; those lines
are **normal** for an AAB and can be ignored — only `jar verified` and the
certificate matter. Record the AAB SHA-256 (for dry-run / real-upload
reconciliation) before leaving the build host.

## 4. Test the signed AAB on a device

**Do not** install an upload-key-signed AAB or APK over a Play-installed
`org.ezkey.mobile`. Play App Signing re-signs the distributed artifact, so the
device signature differs from the upload key and the install is refused (or would
require uninstall). Do **not** run `build-install-release-clean.sh`, `adb uninstall`,
or `pm clear` on that package — they wipe enrollments. Validate a Play candidate
through the **internal-testing** Play update on a tester device.

`bundletool` local install is only for a device that has **no** Play install of
`org.ezkey.mobile`:

```bash
bundletool build-apks --bundle=app-release.aab --output=ezkey.apks `
  --ks=<path to keystore> --ks-key-alias=ezkey-upload
bundletool install-apks --apks=ezkey.apks
```

On that clean device, run the critical end-to-end flow with R8 enabled (QR scan →
enroll → pending auth → respond). If anything crashes only in release mode, it is
almost always a missing ProGuard `-keep` rule; add it to
`android/app/proguard-rules.pro` and rebuild.

## 5. Version bumping

Canon: [`MOBILE_PLAY_PUBLISHING.md`](MOBILE_PLAY_PUBLISHING.md) § *Versioning policy*;
product SemVer:
[`docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md`](../../docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md)
(ADR-0017 / [#1211](https://github.com/mgagp/ezkey/issues/1211)).

- **`versionName`** — `ezkey_mobile/package.json` `"version"` equals product `X.Y.Z` (optional
  matching pre-release). Gradle injects it as Android `versionName`. iOS `MARKETING_VERSION`
  uses the same string. It changes when the product cut changes, not on every Play upload.
- **`versionCode`** — bump in `android/app/build.gradle` every Play upload (strictly increasing).
- **Play release name** — `play-upload-internal.sh` sets `'<versionCode> (<versionName>)'`.

Confirm the next `versionCode` against **Play Console → App bundle explorer** before upload.
Same `versionName` across uploads is fine when `versionCode` increases; vc4 went out as a bare
name and the Console could not tell it from vc3. The release name carries both.

> Play Console rejects an AAB whose `versionCode` is not strictly greater than
> every previously uploaded AAB for the app.

## 6. What never goes in the repo

- `*.keystore` (already in `.gitignore`, except `debug.keystore`).
- `~/.gradle/gradle.properties`.
- Any screenshot or recording revealing real enrollment data.

When in doubt, run `git status` before committing.
