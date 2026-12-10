# Changelog

Notable changes to Ezkey, one entry per product release. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versions follow
[Semantic Versioning](https://semver.org/) with one version for the whole monorepo
([ADR-0017](product-docs/global/architecture-decisions.md#adr-0017-product-versioning-one-semver-for-the-monorepo)).
`0.x` makes no stability promise: Ezkey is a laboratory project in public alpha.

This file is the one canonical place for release notes. The GitHub Release notes are generated
from it (`scripts/release/release-notes.sh`), and other pages link here. Every release has a
`### Security fixes` section: it lists the vulnerabilities fixed in that release, by issue or
advisory, or says `None`. The release workflow refuses a release without it. How to cut a
release: [`RELEASING.md`](RELEASING.md).

## [Unreleased]

First product release, planned as `0.2.0` (the mobile apps already shipped `0.1.2-alpha`, so the
line starts at `0.2.0`).

### Added

- Product releases: one annotated `vX.Y.Z` tag names everything that ships together, and CI builds
  the release JARs from the tag with `SHA256SUMS` ([#1211](https://github.com/mgagp/ezkey/issues/1211)).
- Runnable JARs for the database migration, the Admin API, the Auth API and the Integration API,
  with a guide to run them on an empty PostgreSQL database
  ([`docs/RUN_RELEASE_JARS.md`](docs/RUN_RELEASE_JARS.md)).
- Signed release files: every JAR, SBOM and `SHA256SUMS` carries a GitHub build provenance
  attestation (Sigstore keyless), checked with `gh attestation verify`; each JAR ships with a
  CycloneDX SBOM ([#1220](https://github.com/mgagp/ezkey/issues/1220)).
- Public build identity: `GET /api/v1/public/instance-info` returns `productVersion` and
  `gitShortSha` ([#1477](https://github.com/mgagp/ezkey/issues/1477)).
- Every authentication attempt carries a challenge code, and the code typed on the phone selects
  the attempt ([#1646](https://github.com/mgagp/ezkey/issues/1646)).

### Not in this release

- No Admin UI: operate Ezkey through the APIs (then the CLI). The Admin UI arrives with the
  container images.
- No container images and no packages on public registries yet.

### Security fixes

- None with a CVE or a published security advisory. This is the first release, so no earlier
  release carried a vulnerability to fix. Hardening done during development is tracked in the
  closed [`type:security` issues](https://github.com/mgagp/ezkey/issues?q=is%3Aissue+label%3Atype%3Asecurity+is%3Aclosed).
