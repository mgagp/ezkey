# Releasing Ezkey

How the maintainer cuts a product release. Versioning rules (one SemVer for the monorepo, tag
grammar, mobile numbers): [`docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md`](docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md).
Release notes: [`CHANGELOG.md`](CHANGELOG.md). Issue: [#1211](https://github.com/mgagp/ezkey/issues/1211).

A release is a tag, not a commit: the tree stays on `X.Y.Z-SNAPSHOT`, and CI builds the release
coordinate `X.Y.Z` from the tag (`-Dchangelist=`). The JARs stay in a draft until the maintainer
publishes it. **The container images do not wait:** the five GHCR packages are public, so pushing the
tag makes the `X.Y.Z` images available to everyone, while the release is still a draft.

## Checklist

1. **Release-prep PR.** In `CHANGELOG.md`, rename `## [Unreleased]` to `## [X.Y.Z] - YYYY-MM-DD`,
   complete it from the PRs merged since the last release, and add a new empty `## [Unreleased]`
   above it. The `### Security fixes` section lists every fixed vulnerability by issue or
   advisory, or says `None`; the **security review** function confirms it in the PR. Preview the
   notes with `./scripts/release/release-notes.sh X.Y.Z`. Refresh the license list shipped in the
   JARs, because dependency PRs may leave versions behind:
   `mvn -B -Pno-checkstyle -DskipTests install && mvn -B -Plicenses -DskipTests generate-resources`,
   then commit `THIRD-PARTY.txt` if it changed (the release workflow refuses a stale one). If the
   release adds or retires a mobile protocol generation, the changelog says so and
   [`MOBILE_PROTOCOL_TRANSITIONS.md`](docs/MOBILE_PROTOCOL_TRANSITIONS.md) is up to date. Merge on the maintainer's go.
2. **Wait for `ci-gate`** to succeed on that merge commit on `main`. It must print `success`:

   ```bash
   gh api "repos/mgagp/ezkey/commits/<SHA>/check-runs?check_name=ci-gate" --jq '.check_runs[].conclusion'
   ```

3. **Tag** (maintainer). `<SHA>` is the release-prep merge commit. Tag that commit, not
   `origin/main`: `main` can move between the `ci-gate` check and the tag.

   ```bash
   git fetch origin main
   git merge-base --is-ancestor <SHA> origin/main
   git tag -a vX.Y.Z -m "Ezkey X.Y.Z" <SHA>
   git push origin vX.Y.Z
   ```

   `git merge-base --is-ancestor` exits 0 when `<SHA>` is contained in `origin/main`, and
   non-zero otherwise. Do not tag if it fails.

4. **Draft.** The `Release` workflow (`.github/workflows/release.yml`) checks the tag, builds the
   four JARs and one CycloneDX SBOM per JAR from it, writes `SHA256SUMS`, signs every file with a
   GitHub artifact attestation (SLSA build provenance, Sigstore keyless) and opens a **draft
   pre-release** with the notes and the attestation bundle `ezkey-X.Y.Z.sigstore.json`. Once the
   draft exists, the `images` job pushes the five GHCR images (the four services from those same
   JARs, and the Admin UI; three tries each) and `images-attest` signs and verifies each digest. If it stops on
   `ci-gate`, re-run it once the gate is green. Do not publish the draft before every job of the run
   is green.
5. **Check, then publish.** Download the assets and follow
   [`docs/RUN_RELEASE_JARS.md`](docs/RUN_RELEASE_JARS.md) from § 0 (checksums and
   `gh attestation verify` on every file) on an empty database: the migration passes and the
   three APIs report `UP`. A draft release has no "Source code (tar.gz)" asset. The source
   archive is `https://github.com/mgagp/ezkey/archive/refs/tags/vX.Y.Z.tar.gz`.
   `gh attestation verify` prints nothing when stdout is not a terminal and still exits 0 on
   success; read the exit code, or pass `--format json` (see the run guide). Record the result
   in a comment on the release issue (and `gh attestation verify oci://…@sha256:…` on each image,
   § Verify the images of the run guide), then publish the draft. The first push of a new GHCR
   package is private: set each of the five packages to **public** in its package settings once.
   On the publish form, **Release label** is **None** or **Pre-release**. Choose
   **Pre-release**. A pre-release is never shown as **Latest** in the repository sidebar.
   `v0.2.0` (2026-12-14) was published as a pre-release, and that label stays until a release
   includes the Admin UI (product decision on
   [#1211](https://github.com/mgagp/ezkey/issues/1211), 2026-12-14).
6. **Open the next train.** A PR sets the next version in `EZKEY_PRODUCT_REVISION`
   (`scripts/lib/product-version.sh`) and the parent POM `<revision>`, then runs
   `./scripts/sync-version.sh`. Android `versionCode` only ever goes up.

## Watch the release run

A run takes about 5 minutes. A draft on the Releases page does **not** mean the run succeeded: the
draft comes second, the images after it.

| Job | Proves | Public at once |
|-----|--------|----------------|
| `build` | Tag, `ci-gate` and version are right; JARs and SBOMs built | No |
| `licenses` | `THIRD-PARTY.txt` lists the exact versions in the JARs | No |
| `draft` | JARs signed, draft created | No |
| `images` | Five images pushed | **Yes** |
| `images-attest` (five of them) | Each image signed and verified | **Yes** |

When a job is red, open it and read the first `ERROR` line:

- **`ci-gate has not succeeded`:** the tag was pushed too early. Wait for the gate, then re-run the
  failed jobs. Keep the tag.
- **`THIRD-PARTY.txt drifted`:** step 1 was missed. Refresh the file in a PR, then redo the tag
  (§ Rules, unpublished draft).
- **Registry or network error** (for example `unknown blob`): re-run the failed jobs. Images already
  pushed are reused. If two re-runs in a row add no image, stop and look for the cause.
- **Version, checksum, content or signature error:** do not re-run. Find the cause first.

```bash
gh run rerun <run-id> --repo mgagp/ezkey --failed
```

## Patch release

A fix for the last release also ships from `main`: the release workflow refuses a tag that is not
on `main`, and there is no maintenance branch. When the next train is already open (step 6):

1. Check that `main` holds only patch-level changes since the last tag
   (`git log vX.Y.Z..origin/main`). If it holds a feature or a contract change, stop: that is a
   minor release, or a maintenance branch to decide first.
2. In the release-prep PR, also set the version back to the patch `X.Y.Z+1`
   (`EZKEY_PRODUCT_REVISION`, parent POM `<revision>`, `./scripts/sync-version.sh`). Android
   `versionCode` does not move back.
3. Follow steps 2 to 5, then reopen the next train (step 6). Merge nothing else on `main` between
   the release-prep merge and the tag.

First used for `0.3.1`: a security fix had to ship while `0.4.0` was open, and `main` held no
feature. One release line keeps the signing workflow unchanged.

## Rules

- **Who may release.** Repository ruleset "Protect release tags (v*)" is active on
  `refs/tags/v*` (creation, update, deletion and non-fast-forward restricted; repository admins
  can bypass). Verified via the rulesets API on 2026-12-14. The workflow's checks (annotated tag
  on `main`, green `ci-gate`, version, Security fixes) catch mistakes, they do not stop a writer
  who edits the workflow on another commit.
- **A published release is never changed.** Its tag never moves and its assets are never
  replaced; a fix ships as the next patch version.
- **An unpublished draft can be redone.** If the workflow failed or the draft is wrong, delete
  the draft and the tag (`git push origin :refs/tags/vX.Y.Z`), fix `main`, and tag again.
- **SemVer pre-release tags** use `vX.Y.Z-alpha.N`; their CHANGELOG section is `## [X.Y.Z-alpha.N]`.
  The GitHub **Release label** Pre-release (step 5) is separate: a tag such as `v0.2.0` can
  still be published with that label, and then it is not shown as Latest.
- **Mobile apps** ship through the store tracks under the same `versionName`, not as release
  assets: [`MOBILE_PLAY_PUBLISHING.md`](ezkey_mobile/docs/MOBILE_PLAY_PUBLISHING.md),
  [`IOS_TESTFLIGHT.md`](ezkey_mobile/docs/IOS_TESTFLIGHT.md).
- **Deploys** keep the git SHA ledger ([`DEPLOYED.md`](docs/lightsail/community/DEPLOYED.md)); a
  tag names a release cut, it does not replace the ledger. After the release is published (or
  when Marc authorizes deploy from the annotated tag while the GitHub release is still a
  draft), upgrading the community instance follows
  [`docs/lightsail/community/UPGRADE-PLAYBOOK.md`](docs/lightsail/community/UPGRADE-PLAYBOOK.md).
- **Signing and SBOM** (#1220): GitHub artifact attestations, no project key to hold. The
  workflow keeps the OIDC token (`id-token: write`) in the draft job, which runs no build code.
  The SBOM goal (`cyclonedx-maven-plugin`, parent POM `pluginManagement`) is bound to no phase:
  only the release calls it. Verification is owned by
  [`docs/RUN_RELEASE_JARS.md`](docs/RUN_RELEASE_JARS.md) § 0.
- **Container images** (#1853): `ghcr.io/mgagp/ezkey-{migration,admin-api,auth-api,integration-api,admin-ui}:X.Y.Z`,
  never overwritten, no `latest`: an existing tag built from the same commit is reused (so a failed
  `images` job can be re-run), any other existing tag or an unreadable registry fails the job
  (`scripts/release/image-state.sh`). If a draft is redone with a new tag commit (rule above),
  delete that version's five GHCR package versions first, by hand. Do the same when a draft is
  abandoned, for example because a fix replaced it: its images are public even though the release
  is not. Images are `linux/amd64` only. Service images are built
  from the attested JARs (`scripts/release/image-context.sh`, `docker/Dockerfile` with
  `JAR_SOURCE=release-jars`): no second Maven build. Signing: `actions/attest` provenance and
  SBOM attestations with `push-to-registry`, in the `images-attest` job (`id-token: write`, no build
  code). The SBOM of a service image is its JAR's CycloneDX file; the Admin UI's comes from its
  lockfile (`npm sbom`, production dependencies). Neither lists the base-image layers (pinned by
  digest in the Dockerfiles). `crypto-api` and the demo images are not published.
- **Not yet:** PyPI Trusted Publishing ([#1220](https://github.com/mgagp/ezkey/issues/1220)
  milestone 4).
