# Ezkey Mobile — Google Play publishing checklist

Short checklist for when you target a **production** Play listing. It is not a substitute for legal review.

Companion copy and form answers:

- Listing text, What's new, screenshot shot list: [`MOBILE_PLAY_STORE_LISTING.md`](MOBILE_PLAY_STORE_LISTING.md)
- Data Safety answers from current app behavior: [`MOBILE_PLAY_DATA_SAFETY.md`](MOBILE_PLAY_DATA_SAFETY.md)
- Signing: [`MOBILE_RELEASE_SIGNING.md`](MOBILE_RELEASE_SIGNING.md)
- Readiness / decision memos (historical snapshots, 2026-08-14 era): [`MOBILE_PLAY_RELEASE_READINESS_AUDIT.md`](MOBILE_PLAY_RELEASE_READINESS_AUDIT.md), [`MOBILE_RELEASE_DECISION_MEMO.md`](MOBILE_RELEASE_DECISION_MEMO.md) — current procedure is the [Release runbook](#release-runbook-end-to-end)

## Developer account

Prefer a **Google Play organization** account (DUNS, verified address, public organization name) when a legal entity exists or can be created quickly. A personal account is cheaper up front ($25 one-time) but migrating to an organization later is not trivial on Google's side. Organization accounts also match Ezkey's self-hosted / enterprise-facing posture.

## Release tracks

Use the same app, stacked tracks:

1. **Internal testing** — up to 100 email testers, minutes to propagate, no Play review. Validate the signed AAB and critical flows first.
2. **Closed testing** — email lists or Google Groups; light Play review. Personal accounts created after 2023-11-13: ≥12 testers opted in continuously for 14 days; organization accounts exempt.
3. **Production** — public listing.

Recommended path: **Internal → Closed → Production**. Open testing (public early access) is optional.

Delivery is **AAB** (not APK). Play App Signing holds the app-signing key; you keep the **upload key** — see [`MOBILE_RELEASE_SIGNING.md`](MOBILE_RELEASE_SIGNING.md).

## Export compliance (#1260)

Google Play shows no export questionnaire, but the publisher carries the US export duties all the same. The position and sources are owned by [`docs/security/mobile-encryption-export-position-2026-12.md`](../../docs/security/mobile-encryption-export-position-2026-12.md). The decision is ADR-0022 (**final**, 2026-12-14, #1260): no counsel until a re-check trigger fires. Distribution today is the Play **internal** test track, not a public listing. Android no longer ships a bundled crypto library (Conscrypt left with #1756), as on iOS; the Android floor is API 37, so a Play listing reaches about 1% of devices today.

## Prerequisites and who provides what

| Item | Who | Notes |
|------|-----|--------|
| Short Windows worktree (e.g. `C:\w\…`) | Operator / agent | Avoid long paths; see [`scripts/README.md`](../scripts/README.md#windows-path-length-caveat-native-cmake) |
| JDK 17 on the build host | Operator host setup | Never JDK 25; `scripts/resolve-android-jdk.sh` |
| Upload keystore + `EZKEY_UPLOAD_*` in `~/.gradle/gradle.properties` | **Marc**, out of band | Paths stay outside the repo; never commit |
| Play service-account JSON + `EZKEY_PLAY_SERVICE_ACCOUNT_JSON` | **Marc**, out of band | Conventionally under the operator `~/.gradle/` tree; never commit |
| `pip install -r scripts/requirements-play-upload.txt` and optional `EZKEY_PYTHON` | Agent on the build host | See [Upload signed AAB to internal testing (CLI)](#upload-signed-aab-to-internal-testing-cli) |
| Explicit go for a real upload / `--status completed` / draft publish in Console | **Marc** himself | Not a relayed go from another agent — see [GO / NO-GO status](#go--no-go-status) |
| Steps 11–12 (Console publish / track hygiene) | **Human (owner, Play Console)** | Agents stop after a successful draft upload (and step 10 post-upload dry-run) unless the owner orders otherwise |

One Gradle build at a time on the shared host. Do not touch other stacks (Admin UI, clean-start Docker, other worktrees’ daemons) during a Play release build.

## Release runbook (end to end)

Ordered path for a signed Android upload to the Play **internal** track. Use the linked sections for detail; do not skip the human gates.

1. Wait until the targeted PRs are merged into `main`. In a short Windows worktree (`C:\w\…`, Git Bash; see [`ezkey_mobile/scripts/README.md`](../scripts/README.md#windows-path-length-caveat-native-cmake), fast-forward only with `./scripts/git-ff-only.sh` (root [`scripts/README.md`](../../scripts/README.md) § Git fast-forward helper). The script refuses a detached HEAD: `git switch -c <local-branch>`, then re-run. No rebase, merge commit, reset, or push. Confirm HEAD contains the intended merge (`git merge-base --is-ancestor <merge-sha> HEAD`) and list `git log <merge-sha>..HEAD -- ezkey_mobile`; any extra user-visible commit must be in the notes or the build stops (#1773). Require a clean tree (`git status --porcelain` empty) before building.
2. Neutralize a debug `ezkey_mobile/.env` (a tunnel or localhost `EZKEY_API_BASE_URL` is baked into `BuildConfig`). **Ideal state for the release build: no `.env` file.** Rename the file to keep it; do not delete it; restore it afterwards when returning to debug builds. `assert-release-production-clean-env.sh` (sourced by `bundle-release.sh`) only rejects test-harness flags, not a non-production API URL.
3. After any `yarn.lock` change: from `ezkey_mobile/`, `corepack yarn install --immutable`.
4. JDK 17 via `scripts/resolve-android-jdk.sh` (never JDK 25). Run `adb devices -l` before a long build only when a device will be used; an AAB-only Play build does not need one.
5. Confirm `EZKEY_UPLOAD_*` in `~/.gradle/gradle.properties` and that the keystore exists outside the repo ([`MOBILE_RELEASE_SIGNING.md`](MOBILE_RELEASE_SIGNING.md) §2). A missing key falls back to the debug keystore with a Gradle warning; reject the artifact if that warning appears.
6. Apply a [Cold build](#cold-build) level (vc10 used **A+B**). Build with `yarn android:bundle:release` (16 KB gate). Keep the cold-build proof log on the build host **outside the repo**, named `release-clean-proof-vc<N>.log`; read the 16 KB gate summary: **FAIL must be 0**; record PASS/ALLOW counts in the GO status (#1773). Verify with `jarsigner -verify -verbose -certs` (`jar verified`, expected CN=Ezkey). A PKIX error and a missing timestamp are normal for this self-signed upload key. Many `Entry … is signed in JarFile but is not signed in JarInputStream` lines are normal — only `jar verified` and the certificate matter ([`MOBILE_RELEASE_SIGNING.md`](MOBILE_RELEASE_SIGNING.md) §3). When `BUNDLETOOL_JAR` is unset, `assert-release-identity.sh` prints a warning and skips AAB label checks; that is the current behaviour and whether to supply the jar is still open (owner decision pending). Check `minSdkVersion` in the release merged manifest (`android/app/build/intermediates/merged_manifest/release`) or via bundletool when `BUNDLETOOL_JAR` is set; it must match the floor stated in the notes (#1773). Record `git rev-parse HEAD`, `git status`, and the AAB SHA-256. Offline version read: `python scripts/lib/play_upload_internal.py --print-version-info <aab>` (tab-separated `versionCode` / `versionName`; no Play API call).
7. Read the highest Play `versionCode` (App bundle explorer, or `--dry-run` of [`play-upload-internal.sh`](#upload-signed-aab-to-internal-testing-cli), which prints it). Prerequisites for that CLI live in that section (`pip install -r scripts/requirements-play-upload.txt`, `EZKEY_PLAY_SERVICE_ACCOUNT_JSON`, optional `EZKEY_PYTHON`). If the workspace code is not strictly greater, bump `android/app/build.gradle`; that is a commit and needs the owner's explicit approval.
8. Draft EN/FR notes from the inventory, archive them under `docs/play-release-notes/vc<code>-<name>.md`, pass `--release-notes-file`. Reconcile the notes inventory up to the **built** SHA (`git rev-parse HEAD` from step 6), not only an earlier candidate tip. See [Release notes](#release-notes).
9. Stop after a successful dry-run and give a [GO / NO-GO status](#go--no-go-status). Upload for real only after the **owner's own** explicit go **replying to that status** (default status `draft`). A go announced in advance in the message that asks for preparation does **not** count; an agent relay is never a go (#1773). Re-check the AAB SHA-256 just before the real upload. One Play edit at a time. Never print keystore passwords, `EZKEY_UPLOAD_*` values, or the service-account JSON. CLI prerequisites again: [Upload signed AAB to internal testing (CLI)](#upload-signed-aab-to-internal-testing-cli).
10. **Post-upload dry-run (numbered proof).** Immediately after a successful real upload, run `play-upload-internal.sh --dry-run` again on the same AAB. The refusal `not strictly greater than highest on Play (N)` (where `N` is the versionCode just uploaded) is the expected proof that the draft is visible to the API (#1773). See [Expected CLI output (landmarks)](#expected-cli-output-landmarks).
11. **Human (owner, Play Console).** Before publishing the draft, the server with the matching protocol must already be deployed, confirmed by the owner. For the code-selected-pull cut (vc8+): deploy the server and the edge schemas first, then publish the chosen internal cut (see [upload history](#versioning-policy) and the cut's `play-release-notes/vc*.md` § Release order). Uploading as **draft** before that deploy is safe. Community instance procedure: [`docs/lightsail/community/UPGRADE-PLAYBOOK.md`](../../docs/lightsail/community/UPGRADE-PLAYBOOK.md). Play Console: Testing → Internal testing (**Test interne**) → the draft → Edit release (**Modifier la version**) → Next → review errors and warnings → Save / Roll out. Promote release (**Promouvoir la version**) appears only after a release is published; it is not how a draft becomes active.
12. **Human (owner, Play Console).** All app bundles (**Tous les bundles**): bundles cannot be deleted; Active means a track still serves that version; publishing on internal replaces the previous internal release. Alpha hygiene (promote or pause) is the owner's call. See [Track hygiene](#track-hygiene).
13. Do not install an upload-key-signed AAB/APK over a Play-installed `org.ezkey.mobile` (Play re-signs, so the signatures differ). Do not run `build-install-release-clean.sh`, `adb uninstall`, or `pm clear` on that package (it wipes enrollments). Validate on the device through the internal-testing Play update.
14. Record the uploaded git SHA, AAB SHA-256, draft/published dates, **Play edit id**, the owner's **publication** date/time, and the **track state after publication** (read by a dry-run) in the notes archive (#1773); that SHA is the next inventory baseline. A **cloud agent** opens the documentation PR that updates the archive, version-floor / “as of” wording, and upload history in [`MOBILE_PLAY_PUBLISHING.md`](MOBILE_PLAY_PUBLISHING.md) (do not restamp a version-specific “Next Play upload” line in `build.gradle` — that file points at this runbook); **the owner merges**.

### After publication

Once the owner publishes the draft in Play Console, run a `--dry-run` and confirm the track shows **completed** for the new `versionCode` (no leftover internal draft for that code) (#1773).

### Cold build

“Clean cache” is not a single action. For a normal Play release, choose a level and record which one was used. From `ezkey_mobile/` with JDK 17 (`scripts/resolve-android-jdk.sh`):

| Level | Commands |
|-------|----------|
| **A** | `cd android && ./gradlew clean --no-daemon`, then delete `android/app/build`, `android/build`, and `android/app/.cxx` |
| **B** | **A**, plus delete build directories under `node_modules/@react-native/gradle-plugin` |
| **C** | **B**, plus clear `~/.gradle/caches` and `android/.gradle` |

**vc10** (and 8 December 2026) used **A+B**. Keep the cold-build proof log on the build host outside the repo as `release-clean-proof-vc<N>.log` (#1773). Do **not** use `build-install-release-clean.sh` for a Play AAB: it uninstalls `org.ezkey.mobile` and wipes enrollments.

### GO / NO-GO status

After a successful `--dry-run`, stop and report a short status to the owner. Do **not** upload for real until the owner writes an explicit go **replying to that status** (a go announced in advance in the preparation ask does **not** count; a relayed go from another agent does **not** count) (#1773). `--status completed` is **never** the default and is used only on the owner's explicit order.

**As of 2026-12-14:** vc11 (`11 (0.2.0)`) is **released** to internal testers (Play Console, 2026-12-11 at 19:53 ET; draft upload 2026-12-11 at 16:57 EST, Play edit `12441658365332484698`). Highest `versionCode` on Play is **11**. vc12 (`12 (0.3.0)`) was uploaded on 2026-12-21 and is **released** to internal testers since that evening ([notes](play-release-notes/vc12-0.3.0.md)), so the workspace carries 12 and the next upload must be strictly greater (**versionCode 13**). The repo train on `main` is `0.3.1-SNAPSHOT` (`versionName` / `MARKETING_VERSION` `0.3.1`, the server patch after `v0.3.0`; no store upload is planned for it); the published internal build is `0.3.0`. A `0.3.0` build comes from tag `v0.3.0`. Inventory baseline for that next cut: `0e4a8d46924538b27f0c4724b83abf6caf1f2c6e`. An Android on-device step 6 walk of vc11 is deferred to [#1634](https://github.com/mgagp/ezkey/issues/1634) (owner decision 2026-12-14), outside v0.2.0.

Minimum status content:

- Built git SHA (`git rev-parse HEAD`) and clean/dirty (`git status` summary)
- Cold-build level used (A / A+B / C) and proof-log name (`release-clean-proof-vc<N>.log`)
- 16 KB gate summary: FAIL must be 0; record PASS / ALLOW counts
- AAB path, `versionCode` / `versionName`, AAB SHA-256
- Highest Play `versionCode` from the dry-run, and that the AAB is strictly greater
- Release notes file path and that en-CA / fr-CA validated
- Intended Play status (`draft` unless the owner ordered otherwise)
- Server / protocol deploy gate for **publish** (draft upload may proceed before deploy; publishing the draft waits on the owner's deploy confirmation)
- Explicit ask: GO or NO-GO for the real upload

### Expected CLI output (landmarks)

Exact track lists vary; these lines must appear (from `play_upload_internal.py` / the wrapper).

**Dry-run (before upload):** `AAB versionCode=… versionName=…`, `Play release name:…`, release-notes language lines when `--release-notes-file` is set, `Opened edit id=…`, `Tracks / releases (versionCodes):` (per-track `status=` / `versionCodes=` / `name=`), `Highest versionCode on any track:…`, `Dry-run: skipping bundles.upload / tracks.update / commit; deleting edit.`, `Deleted edit id=…`.

**Real upload (draft):** same preamble and track listing, then `Uploading AAB to edit (track=internal, status=draft)…`, `Uploaded bundle versionCode=…`, `Updated track 'internal' status=draft name='…'`, `Attached releaseNotes for en-CA, fr-CA` (when notes were passed), `Committed edit.` (no delete of a committed edit).

**Post-upload verification dry-run (runbook step 10):** lists the new internal **draft** and the previous internal **completed** release (for vc10: draft `10` then, after publication, completed `10`), then refuses with `Refusing upload: AAB versionCode N is not strictly greater than highest on Play (N).` That refusal is **expected** and proves the draft is visible to the API (#1773). **vc11 (2026-12-11):** exit 1, as expected (`AAB versionCode 11 is not strictly greater than highest on Play (11)`). The internal track showed draft `11 (0.2.0)` and completed `10 (0.2.0)`. Dry-run edit `15527106789854023090` was deleted. AAB SHA-256 `e876f5b03cab850d3e708e6ec65995a35f9a516ee8324a0bd2cea08be98f5213`, identical before and after the upload.

**Trace:** Android device build — the repository is the memory: a cold agent must reproduce a signed Play upload from this runbook, not from chat history.

## Store listing

- [x] **App name** — launcher and listing default **Ezkey** (`app.json` `displayName`, `strings.xml` `app_name`). Optional search subtitle "Authenticator" may be used in the short description only.
- [ ] **Screenshots** and **feature graphic** for phone (and tablet if required). Shot list: [`MOBILE_PLAY_STORE_LISTING.md`](MOBILE_PLAY_STORE_LISTING.md).
- [x] **Privacy policy URL** — `https://ezkey.org/privacy.html` (French: `https://ezkey.org/fr/confidentialite.html`).
- [x] **Support contact** — `support@ezkey.org` (same as the privacy page).

## Privacy and data

- [x] **Data safety** answers drafted from real permissions and storage: [`MOBILE_PLAY_DATA_SAFETY.md`](MOBILE_PLAY_DATA_SAFETY.md). Paste into Play Console at submit time.
- [x] No analytics / advertising SDKs in the current dependency set; **no surprise** telemetry.
  The one SDK that would phone home (ML Kit usage metrics, via the QR scanner) has its upload
  backend removed in the app manifest and guarded in CI; see
  [`MOBILE_PLAY_DATA_SAFETY.md`](MOBILE_PLAY_DATA_SAFETY.md) § Third-party SDK telemetry (#1147).

## Technical

- [x] **Release signing** path exists (upload key outside the repo). Repeat for the **final GA AAB** before submit.
- [x] **Version policy** documented below (`versionCode` bumps every Play upload; `versionName` stays on the product cut until that SemVer moves; release name `'<code> (<name>)'`). In-app chrome says Public alpha (plus git short SHA on About), not `v1.0.0`.
- [x] **Target API level** — `targetSdkVersion` **37**, `compileSdkVersion` **37**. `minSdkVersion` **37** (Android 17+; about 0.9% of devices, accepted, #1744).
- [x] **16 KB page-size** — NDK r28+, datastore 1.2.1 force, `yarn android:bundle:release` runs
  `scripts/check-16kb-alignment.sh` (see [`MOBILE_ANDROID_PLATFORM_SUPPORT.md`](MOBILE_ANDROID_PLATFORM_SUPPORT.md)).
  Do not use `useLegacyPackaging`. RN prebuilt RELRO residuals are an explicit Decision A
  allowlist (#659), re-measured at each RN bump (last result: the Decision A entry in
  [`MOBILE_ANDROID_PLATFORM_SUPPORT.md`](MOBILE_ANDROID_PLATFORM_SUPPORT.md)).
- [x] **Open source notices**: run `yarn license:app-data` after dependency changes; commit
  `app/data/thirdPartyLicenses.json` with the candidate. See *In-app third-party licenses
  snapshot* below.

## Optional polish

- [x] **Monochrome adaptive icon** (Android 13+) — see `mipmap-anydpi-v26/ic_launcher*.xml`.
- [ ] **Back gesture** and predictive back behavior on supported devices (smoke on device at GA).

## Versioning policy

Product SemVer is **one version for the whole monorepo**
([ADR-0017](../../product-docs/global/architecture-decisions.md#adr-0017--product-versioning--one-semver-for-the-monorepo),
[`docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md`](../../docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md),
[#1211](https://github.com/mgagp/ezkey/issues/1211)). Do not invent a second product line for
mobile; an own cadence later would be a **separate** decision.

| Field | Where | Rule |
|-------|--------|------|
| **`versionName`** | `ezkey_mobile/package.json` `"version"` | Equals the product version `X.Y.Z` (optional matching pre-release suffix when the product tag uses one, e.g. `0.2.0-alpha.1`). Product line starts at `0.2.0` because Play already shipped `0.1.2-alpha` (must not go backwards; ADR-0017 / [#1211](https://github.com/mgagp/ezkey/issues/1211)). Gradle injects this as Android `versionName`. iOS `MARKETING_VERSION` uses the same string. Settings/About show it. It stays put across Play uploads of one cut. |
| **`versionCode`** | `android/app/build.gradle` | Strictly increasing integer per Play upload (hard requirement). Monotonic; independent of SemVer and of the iOS build number. |
| **Play release name** | set by `play-upload-internal.sh` | `'<versionCode> (<versionName>)'` (e.g. `8 (0.2.0)`). Override with `--release-name` only when needed. |

**Trace:** Mobile `versionName` = product `X.Y.Z` with monotonic `versionCode` — store uploads stay
tied to the monorepo product line; Console still needs both code and name to tell uploads apart —
[#1211](https://github.com/mgagp/ezkey/issues/1211).

**Why `versionCode` stays in the release name:** vc4 went to the internal track as bare
`0.1.0-alpha` while alpha showed hand-named `3 (0.1.0-alpha)` — same `versionName` as vc3, so the
Console could not tell the uploads apart. Name releases with both code and name. Sharing a
`versionName` across uploads is expected for one product cut; the code in the release name is what
distinguishes them.

Align from the monorepo parent POM (strips Maven `-SNAPSHOT` for `versionName`):

```bash
./scripts/sync-version.sh
./scripts/check-version-alignment.sh
```

`versionCode` must be **strictly greater than the highest `versionCode` already on Play**
(highest on Play = **11**, internal test track, released to testers 2026-12-11; the workspace
still carries **11**). Confirm against App bundle explorer (or a `play-upload-internal.sh --dry-run`) before
each upload; bump in `android/app/build.gradle` when the workspace is not ahead.

**Trace:** Raising `minSdk` to **37** means Play offers **vc10** only to Android **17** (API 37) or
newer devices; the internal tester's own phone must be on API 37 to receive it
([#1744](https://github.com/mgagp/ezkey/issues/1744),
[#1756](https://github.com/mgagp/ezkey/pull/1756)).

### Version bump recipe

Before each Play upload:

1. Open Play Console → the Ezkey app → **App bundle explorer**. Note the highest published `versionCode`.
2. Run `./scripts/sync-version.sh` so `package.json` / `versionName` match the parent POM product SemVer.
3. If the workspace `versionCode` is **not** greater than the Console high-water mark, bump it in `android/app/build.gradle` (must stay strictly greater than the highest code already on Play; as of 2026-12-14 that means **≥ 12** for the next upload. The workspace still carries 11; this docs record does not bump it).
4. If dependencies changed, run `yarn license:app-data` and commit the JSON snapshot.
5. Build the signed AAB with `yarn android:bundle:release` (JDK 17) after a [Cold build](#cold-build). Do **not** use `build-install-release-clean.sh` for a Play upload (it uninstalls `org.ezkey.mobile` and wipes enrollments).
6. Draft EN/FR Play release notes from the inventory (see [Release notes](#release-notes)), archive them under
   `docs/play-release-notes/vc<code>-<name>.md`, and pass the archive to the upload with `--release-notes-file`.

A never-published draft is **burnt** by leaving it as is on Play; the next build takes a strictly
greater `versionCode`, and its notes carry the user-visible items of the burnt draft (#1773).

**Upload history (pre–ADR-0017):** vc4 = `0.1.0-alpha` (internal; same name as vc3 — why the
`versionCode` in the release name exists). vc5 = `0.1.1-alpha`. **vc6 = `0.1.2-alpha`** is
PR [#1083](https://github.com/mgagp/ezkey/pull/1083) (issue [#1082](https://github.com/mgagp/ezkey/issues/1082),
RN 0.88.1); the Play binary also included [#1110](https://github.com/mgagp/ezkey/pull/1110)
(`fadea529b63bb10ec8b941e86714397a49814dd3`). Product line `0.2.0` starts at **vc7** (shipped
2026-12-02 on internal). **vc8** = `0.2.0` uploaded as internal **draft** on 2026-12-08
(`ef3bff1571a46ea8bbff412320d05a10e1dfaf9a`; archive [`play-release-notes/vc8-0.2.0.md`](play-release-notes/vc8-0.2.0.md)) — never published. **vc9** = `0.2.0` uploaded as internal **draft** on 2026-12-09
(`9f46e2761cf6cbb8b78b42e4e6c5c44ba1c7da6d`; AAB SHA-256
`6907B1A452EAB9C6BD42BC0278B7505DF8BEA1099E22B230446F167E1621DE9E`; archive
[`play-release-notes/vc9-0.2.0.md`](play-release-notes/vc9-0.2.0.md)) — never published; burnt /
superseded by vc10 (owner, 2026-12-09: leave vc9 as it is, because of the API 37 floor). **vc10** =
`0.2.0` built at `735c8171ecd25e7370369e0bb91aeac88a8f2042` (AAB SHA-256
`2c1d97a34a59110fa362c6fa0388bb75d6c2532b958c69e618937866db0c1e10`); uploaded as internal
**draft** on 2026-12-09 ~15:48 ET (Play edit `16313061484625883870`; release name `'10 (0.2.0)'`);
**published** on internal 2026-12-10 08:27 ET (archive
[`play-release-notes/vc10-0.2.0.md`](play-release-notes/vc10-0.2.0.md)). **vc11** = `0.2.0`
built at `0e4a8d46924538b27f0c4724b83abf6caf1f2c6e` (worktree `C:\w\r`, `android-release-build`,
clean tree; AAB SHA-256 `e876f5b03cab850d3e708e6ec65995a35f9a516ee8324a0bd2cea08be98f5213`,
identical before and after the upload). Uploaded as internal **draft** on 2026-12-11 at 16:57 EST
(exit 0; `./scripts/play-upload-internal.sh --release-notes-file docs/play-release-notes/vc11-0.2.0.md android/app/build/outputs/bundle/release/app-release.aab`;
Play edit `12441658365332484698`; release name `11 (0.2.0)`; notes en-CA 95 chars, fr-CA 114 chars).
Post-upload dry-run exit 1, as expected (`AAB versionCode 11 is not strictly greater than highest on Play (11)`);
internal track showed draft `11 (0.2.0)` and completed `10 (0.2.0)`; dry-run edit
`15527106789854023090` was deleted. **Released** to internal testers on 2026-12-11 at 19:53 ET
(Play Console: 1 version code, 336 compatible devices; archive
[`play-release-notes/vc11-0.2.0.md`](play-release-notes/vc11-0.2.0.md)). AAB size and cold-build
level: not recorded. Do not reuse a `versionCode`. Next Android upload: **versionCode 12**
(inventory baseline `0e4a8d46924538b27f0c4724b83abf6caf1f2c6e`).
**vc8** is the first build for the code-selected pull (#1651): it works only with a server that has
it, and vc7 stops working against that server. **vc9**, **vc10**, and **vc11** keep that same
server gate.
Deploy the server and the edge schemas first (community:
[`UPGRADE-PLAYBOOK.md`](../../docs/lightsail/community/UPGRADE-PLAYBOOK.md)), then **publish** the
chosen internal cut. Draft upload before that deploy is safe.

## Release notes

Play “What’s new” / track release notes are the **delta since the previous published `versionCode`**,
not a generic product blurb. Never use Play Console’s **Copy from a previous release** for a new cut.

### Inventory

1. Commits touching mobile:
   `git log <previous-upload-sha>..<candidate-sha> -- ezkey_mobile`
   (helper: [`scripts/list-mobile-changes.sh`](../scripts/list-mobile-changes.sh)).
2. Merged PR titles and bodies in that range.
3. Mobile guides changed in range:
   `MOBILE_SCREENS_AND_WIREFLOWS.md`, `MOBILE_FUNCTIONAL_FLOWS.md`, `MOBILE_PLAY_DATA_SAFETY.md`.

Keep **user-visible** items separate from **internal** ones (dependency bumps, CI, tooling). Exclude
iOS-only and debug-only changes. Invent nothing. No URL, IP, or hostname in the notes (say
“community instance” if a lab deploy must be named).

### Not the same as listing / in-app copy

- In-app `releaseNotes.*` and the store listing **What’s new** are a **product snapshot** kept in
  lockstep. They are **not** per-`versionCode` Play track notes.
- [`product-docs/methodology/release-notes/`](../../product-docs/methodology/release-notes/) is the
  Methodology site, not Play.
- As of vc7, the What’s new and in-app Release Notes screen still describe the 1.0 / public alpha
  text and **must be refreshed before production**. Do not change them as part of a notes-upload
  tooling PR.

### Format

| Rule | Detail |
|------|--------|
| Locales | `en-CA` (source) and `fr-CA` (always shipped) |
| Limit | **500 characters** per language (text inside each tag) |
| Tone | Honest lab / public-alpha posture |

Archive each cut at
`ezkey_mobile/docs/play-release-notes/vc<versionCode>-<versionName>.md` with the exact EN/FR text
(in a fenced block using `<en-CA>…</en-CA>` / `<fr-CA>…</fr-CA>` tags), the inventory with PR
numbers, both SHAs, the upload SHA, and character counts. Reuse that archive on promotion to alpha
or production; do **not** silently rewrite it.

Extraction rule for `--release-notes-file`: read the archive markdown; take the **first** fenced
code block that contains both `<en-CA>` and `<fr-CA>` tags; use the text inside each tag (one
leading and one trailing newline stripped if present). Both languages required, non-empty, each
≤ 500 characters — validated **before** any Play API call.

### Missing `--release-notes-file`

The upload scripts **warn loudly** and continue when the flag is omitted (vc7 was published with
hand-pasted notes; forcing the flag would break existing operator muscle memory overnight). A hard
requirement can land once the archive habit is routine. Prefer passing the flag from vc8 on.

## Upload signed AAB to internal testing (CLI)

Service account (created by Marc, GCP project `ezkey-play`):

| Item | Value |
|------|--------|
| Account | `ezkey-play-publisher@ezkey-play.iam.gserviceaccount.com` |
| Play Console access | `org.ezkey.mobile` only — view app information + **release to testing tracks** (no production) |
| JSON key | Conventionally under the operator `~/.gradle/` tree on the build host (outside the repo); **never** commit the key |

Scripts live under `ezkey_mobile/` — run them from that directory. Host prerequisite (not part of the app Gradle build):

```bash
cd ezkey_mobile
pip install -r scripts/requirements-play-upload.txt
```

Build the signed AAB, then upload to the **internal** track as a **draft** by default (review in Play Console before rolling out to testers):

```bash
cd ezkey_mobile
export EZKEY_PLAY_SERVICE_ACCOUNT_JSON="<path-outside-repo>/ezkey-play-publisher.json"
./scripts/bundle-release.sh
./scripts/play-upload-internal.sh --dry-run \
  --release-notes-file docs/play-release-notes/vc<code>-<name>.md \
  android/app/build/outputs/bundle/release/app-release.aab
./scripts/play-upload-internal.sh \
  --release-notes-file docs/play-release-notes/vc<code>-<name>.md \
  android/app/build/outputs/bundle/release/app-release.aab
```

Replace `vc<code>-<name>.md` with the archive for this cut (example for the 2026-12-08 draft:
`docs/play-release-notes/vc8-0.2.0.md`). Offline AAB version check (no API):

```bash
python scripts/lib/play_upload_internal.py --print-version-info \
  android/app/build/outputs/bundle/release/app-release.aab
```

**One edit at a time:** the Play Developer API allows only one open edit per app. On 2026-10-19 a parallel `--dry-run` deleted the edit under a concurrent vc5 upload (`HttpError 400 This Edit has been deleted.`); the retry succeeded alone — never run `play-upload-internal.sh` (dry-run or real) concurrently; dry-run first, then upload only after it has exited.

Optional flags: `--dry-run` (parse/validate release notes when given, then auth + list tracks/versionCodes, delete edit, no commit), `--status draft|completed` (default `draft`; use `completed` only on Marc's explicit order), `--release-name` (override the default `'<versionCode> (<versionName>)'`), `--release-notes-file PATH` (archive markdown with `<en-CA>` / `<fr-CA>` tags; sent as Play `releaseNotes`), `--allow-same-version-name` (accepted, no longer required: the same `versionName` warns and continues). Omitting `--release-notes-file` prints a loud warning and continues (see [Release notes](#release-notes)). The script refuses any track other than `internal` and refuses an AAB whose `versionCode` is not strictly greater than the highest `versionCode` already on any track. On Windows Git Bash set `EZKEY_PYTHON` if `python3` is the Microsoft Store stub. Optional `BUNDLETOOL_JAR` is a fallback for reading `versionCode` from an AAB; when unset, the Python protobuf/AXML reader is used and `assert-release-identity.sh` warns that the AAB label is not checked — whether to require the jar is still open (Marc has not decided). (Why the proto-manifest fix: AAB `base/manifest/AndroidManifest.xml` is aapt2 protobuf `XmlNode`, not binary AXML — the first upload dry-run failed until the reader handled that format.)

Expected landmark lines: [Expected CLI output (landmarks)](#expected-cli-output-landmarks).

**Trace:** Android device build — notes generated EN/FR and uploaded with the build from vc8 on (vc7 notes were pasted manually in Console because the script had no notes support yet; archive: [`play-release-notes/vc7-0.2.0.md`](play-release-notes/vc7-0.2.0.md)). vc8 draft upload 2026-12-08: [`play-release-notes/vc8-0.2.0.md`](play-release-notes/vc8-0.2.0.md). vc9 draft upload 2026-12-09 (burnt): [`play-release-notes/vc9-0.2.0.md`](play-release-notes/vc9-0.2.0.md). vc10 draft upload 2026-12-09 / published internal 2026-12-10: [`play-release-notes/vc10-0.2.0.md`](play-release-notes/vc10-0.2.0.md). vc11 draft upload 2026-12-11 / released to internal testers 2026-12-11: [`play-release-notes/vc11-0.2.0.md`](play-release-notes/vc11-0.2.0.md).

**Automation direction:** moving this build-and-upload sequence to a GitHub Actions workflow
(internal track only, promotion stays human) is captured in
[`I-2026-11-24-mobile-android-release-pipeline`](../../product-docs/global/backlog/ideas/I-2026-11-24-mobile-android-release-pipeline.md).
Until it lands, the commands above on Rootbeer are the release path.

### Track hygiene

Each track has one active release; a new upload on that track replaces the previous active release. Older bundles remain in Console history and cannot be deleted — that is normal. **As of 2026-12-10** (dry-run, evening ET): **internal** **completed** **10** `'10 (0.2.0)'` (no internal draft; **7** no longer listed); **alpha** has draft and completed **5** `'5 (0.1.1-alpha)'`; **production** and **beta** empty; highest `versionCode` on any track = **10**. Keep tracks tidy on purpose — either promote the current internal build to alpha or pause/stop alpha when it is unused (owner’s call). Promotion is **not** automated by `play-upload-internal.sh` (internal-only by design).

## In-app third-party licenses snapshot

The Licenses screen reads the committed snapshot
[`app/data/thirdPartyLicenses.json`](../app/data/thirdPartyLicenses.json). Each row opens the
full license text, bundled in the app (works offline); vendor components (Google ML Kit, Play
services, Play Core) sit in their own section with a link to their terms (#1109). Sources:

| Section | Source | Refresh |
|---------|--------|---------|
| App libraries (JS) | Packages Metro actually puts in a release bundle, per platform (sourcemaps of `react-native bundle --dev false`), not `package.json` alone | `yarn license:app-data` |
| Android libraries + vendor components | [`licenses/android-libraries.json`](../licenses/android-libraries.json), AboutLibraries export of the release runtime classpath; `react-android` and Hermes are added from their npm packages (RN injects their version, so the export omits them) | `yarn license:android` (JDK 17), then `yarn license:app-data` |
| iOS libraries (#1148) | [`ios/Podfile.lock`](../ios/Podfile.lock): React Native (`React-Core`) and Hermes (`hermes-engine`), described from their npm packages. Pods from npm libraries (VisionCamera, Nitro, Keychain…) are already covered by their JS entry. The CocoaPods acknowledgements are **not** used: they cover 10 of 99 pods | `bundle exec pod install` on the Mac, then `yarn license:app-data` |
| C/C++ libraries inside React Native (both platforms) | Folly, glog, {fmt}, double-conversion, fast_float, Boost (+ SocketRocket on iOS), compiled into `react-android` / `ReactNativeDependencies.xcframework`, which ship no license file. Upstream texts committed under [`licenses/texts/`](../licenses/texts/) (fetched at the pinned tag); versions read from `react-native/gradle/libs.versions.toml` (Android) and `ios/Podfile.lock` (iOS) | automatic on an RN bump; re-check the texts on a major version change (`RN_BUNDLED_NATIVE` in the generator) |

License text comes from the package's own `LICENSE` file, else the file of a sibling package from
the same repository (monorepos such as `@react-native/*`), else the standard MIT text with the
`author` from `package.json`.

```bash
cd ezkey_mobile
yarn install --immutable
yarn license:android   # only when native Android deps changed (Gradle, or an RN bump)
yarn license:app-data
```

CI runs:

1. `yarn license:check` (`js-validate`) — direct dependency license allowlist.
2. Snapshot freshness (`js-validate`) — regenerates the JSON and fails if a component,
   a license or a license text changed. Version-only drift passes on a pull request;
   `bundle-release.sh` and `ios-testflight-upload.sh` refuse it, so a shipped app lists exact versions. On failure it prints a
   concise package-level diff (added / removed / version or license changes).
3. Android export freshness (`android-jvm-unit-tests`) — re-runs the AboutLibraries export and
   fails if `licenses/android-libraries.json` changed.
4. `Podfile.lock` freshness (`mobile-ios`, macOS) — runs `pod install` and fails if
   `ios/Podfile.lock` changed, so the iOS section cannot lag behind a native dependency change
   made without the Mac.

When the freshness check fails (including on Dependabot PRs): run `yarn install --immutable` then
`yarn license:app-data` from `ezkey_mobile/` and commit `app/data/thirdPartyLicenses.json` on the
same branch. GitHub Actions tests the **PR merge commit** with `main` — if `main` changed
`package.json` / `yarn.lock` after your branch point, merge or rebase onto the current base first,
then regenerate. No bot write token is required; the CI failure message spells out the same fix.

`yarn license:app-data` keeps the previous `generatedAt` when nothing else changed, so a no-op
regeneration leaves the file byte-identical. The `dependabot-mobile-licenses` workflow relies on
this, and commits only when a component or a license changed (no extra CI approval otherwise).

Local equivalent: `yarn license:ci` (or `./scripts/check-third-party-licenses-ci.sh`).

## Client updates after the first official listing

Release builds include a **fail-open** Google Play **flexible** in-app update check (`EzkeyPlayUpdateModule`). It does nothing on debug, sideload, or Play errors. The prompt can only appear after a **later** Play upload is available. This is not a hard minimum-version gate and does not use Auth API `instance-info`.

## Notes

- This app follows a **pull-based** model for pending authentication; do not imply background tracking in the listing unless you add it and disclose it.
- Listing copy must say **Android 17+**. Do not claim older OS support.
