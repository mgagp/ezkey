# Releasing Ezkey

How the maintainer cuts a product release. Versioning rules (one SemVer for the monorepo, tag
grammar, mobile numbers): [`docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md`](docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md).
Release notes: [`CHANGELOG.md`](CHANGELOG.md). Issue: [#1211](https://github.com/mgagp/ezkey/issues/1211).

A release is a tag, not a commit: the tree stays on `X.Y.Z-SNAPSHOT`, and CI builds the release
coordinate `X.Y.Z` from the tag (`-Dchangelist=`). Nothing is published until the maintainer
publishes the draft.

## Checklist

1. **Release-prep PR.** In `CHANGELOG.md`, rename `## [Unreleased]` to `## [X.Y.Z] - YYYY-MM-DD`,
   complete it from the PRs merged since the last release, and add a new empty `## [Unreleased]`
   above it. The `### Security fixes` section lists every fixed vulnerability by issue or
   advisory, or says `None`; the **security review** function confirms it in the PR. Preview the
   notes with `./scripts/release/release-notes.sh X.Y.Z`. Merge on the maintainer's go.
2. **Wait for `ci-gate`** to succeed on that merge commit on `main`.
3. **Tag** (maintainer):

   ```bash
   git fetch origin main
   git tag -a vX.Y.Z -m "Ezkey X.Y.Z" origin/main   # the release-prep merge commit
   git push origin vX.Y.Z
   ```

4. **Draft.** The `Release` workflow (`.github/workflows/release.yml`) checks the tag, builds the
   four JARs and one CycloneDX SBOM per JAR from it, writes `SHA256SUMS`, signs every file with a
   GitHub artifact attestation (SLSA build provenance, Sigstore keyless) and opens a **draft
   pre-release** with the notes and the attestation bundle `ezkey-X.Y.Z.sigstore.json`. If it
   stops on `ci-gate`, re-run it once the gate is green.
5. **Check, then publish.** Download the assets and follow
   [`docs/RUN_RELEASE_JARS.md`](docs/RUN_RELEASE_JARS.md) from § 0 (checksums and
   `gh attestation verify` on every file) on an empty database: the migration passes and the
   three APIs report `UP`. Record the result in a comment on the release issue,
   then publish the draft.
6. **Open the next train.** A PR sets the next version in `EZKEY_PRODUCT_REVISION`
   (`scripts/lib/product-version.sh`) and the parent POM `<revision>`, then runs
   `./scripts/sync-version.sh`. Android `versionCode` only ever goes up.
   **First release only:** the same PR updates the statements that say no release exists yet
   (`git grep -n "no published release packages"`: `README.md`, `SECURITY.md`, ezkey.org pages), and the
   ezkey.org changelog page links to `CHANGELOG.md` instead of restating it.

## Rules

- **Who may release.** A repository tag ruleset on `refs/tags/v*` (creation, update and deletion
  restricted, maintainer bypass) is the access control; set it up before the first tag (Settings ›
  Rules › Rulesets). Not in place on 2026-12-10. The workflow's checks (annotated tag on
  `main`, green `ci-gate`, version, Security fixes) catch mistakes, they do not stop a writer who
  edits the workflow on another commit.
- **A published release is never changed.** Its tag never moves and its assets are never
  replaced; a fix ships as the next patch version.
- **An unpublished draft can be redone.** If the workflow failed or the draft is wrong, delete
  the draft and the tag (`git push origin :refs/tags/vX.Y.Z`), fix `main`, and tag again.
- **Pre-releases** use `vX.Y.Z-alpha.N`; their CHANGELOG section is `## [X.Y.Z-alpha.N]`.
- **Mobile apps** ship through the store tracks under the same `versionName`, not as release
  assets: [`MOBILE_PLAY_PUBLISHING.md`](ezkey_mobile/docs/MOBILE_PLAY_PUBLISHING.md),
  [`IOS_TESTFLIGHT.md`](ezkey_mobile/docs/IOS_TESTFLIGHT.md).
- **Deploys** keep the git SHA ledger ([`DEPLOYED.md`](docs/lightsail/community/DEPLOYED.md)); a
  tag names a release cut, it does not replace the ledger.
- **Signing and SBOM** (#1220): GitHub artifact attestations, no project key to hold. The
  workflow keeps the OIDC token (`id-token: write`) in the draft job, which runs no build code.
  The SBOM goal (`cyclonedx-maven-plugin`, parent POM `pluginManagement`) is bound to no phase:
  only the release calls it. Verification is owned by
  [`docs/RUN_RELEASE_JARS.md`](docs/RUN_RELEASE_JARS.md) § 0.
- **Not yet:** container images and public registries; their signing (`push-to-registry`
  attestations, PyPI Trusted Publishing) comes with them
  ([#1220](https://github.com/mgagp/ezkey/issues/1220) milestone 4).
