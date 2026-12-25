# Ezkey

[![CI](https://github.com/mgagp/ezkey/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/mgagp/ezkey/actions/workflows/ci.yml)
[![CodeQL](https://github.com/mgagp/ezkey/actions/workflows/codeql.yml/badge.svg?branch=main)](https://github.com/mgagp/ezkey/actions/workflows/codeql.yml)
[![License: MIT](https://img.shields.io/github/license/mgagp/ezkey)](LICENSE)
[![Security Policy](https://img.shields.io/badge/security-policy-blue)](SECURITY.md)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/mgagp/ezkey/badge)](https://scorecard.dev/viewer/?uri=github.com/mgagp/ezkey)
[![OpenSSF Best Practices](https://www.bestpractices.dev/projects/16614/badge)](https://www.bestpractices.dev/projects/16614)
[![Java](https://img.shields.io/badge/Java-25-orange?logo=openjdk)](pom.xml)
[![Dependabot](https://img.shields.io/badge/dependabot-enabled-brightgreen?logo=dependabot)](.github/dependabot.yml)

<img src="logo.svg" alt="Ezkey Logo" width="200">

Ezkey is an open-source cryptographic MFA platform built as a distinct alternative to browser-centric authentication models.

> **What kind of project this is.** A lab project, built solo and AI-first: requested by no one,
> promised to no one, done seriously. No formal audit or penetration test yet, for lack of a sponsor;
> welcome, not chased. The ambition is data sovereignty: strong MFA you run wherever you choose and
> control end to end. Ezkey therefore carries responsibilities a cloud would otherwise take on, which
> is why it stays a discreet public alpha. A third path in security, deliberately simple and
> deliberately capped (for your own applications, aim higher than TOTP, today's common baseline;
> stay below passkeys), and strict wherever it counts. More in
> [Nature and ambition](product-docs/global/product-intent.md#nature-and-ambition).

It does not implement FIDO2 or WebAuthn, and it should not be understood as a simplified passkey variant. Ezkey follows its own protocol and trust model, built around a direct cryptographic relationship between a trusted backend and a mobile application.

Ezkey is designed for developers, especially backend developers, who want a self-hosted MFA system with strong cryptographic guarantees, explicit trust boundaries, and APIs that stay practical to integrate.

It also includes an Admin UI for human administration, giving operators a direct surface for platform and tenant workflows without changing Ezkey's backend-first trust model.

## Status

Ezkey is in **public alpha**. This repository is the product source. Product SemVer is **one version for the whole monorepo** (starts at `0.2.0`) — live deploy identity remains the **git SHA**. See [`docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md`](docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md) and [ADR-0017](product-docs/global/architecture-decisions.md#adr-0017--product-versioning--one-semver-for-the-monorepo) ([#1211](https://github.com/mgagp/ezkey/issues/1211)). Pull-request and `main` feedback from GitHub Actions is described in [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md) § Continuous Integration (required check: `ci-gate`).

Releases with JARs, SBOMs, `SHA256SUMS` and attestations are published on [GitHub Releases](https://github.com/mgagp/ezkey/releases). [v0.2.0](https://github.com/mgagp/ezkey/releases/tag/v0.2.0) (2026-12-14) is a pre-release, and the Admin UI is not included yet. **Releases** are annotated `v*` tags; each gets a GitHub Release with the four backend JARs (migration, Admin API, Auth API, Integration API) built by CI, one SBOM per JAR, `SHA256SUMS`, a build provenance attestation on every file, and notes from [`CHANGELOG.md`](CHANGELOG.md). Run them with [`docs/RUN_RELEASE_JARS.md`](docs/RUN_RELEASE_JARS.md); how a release is cut: [`RELEASING.md`](RELEASING.md). **Admin UI:** the JAR assets contain no Admin UI. From `0.3.0` a release also publishes container images on GHCR, the Admin UI included, with provenance and SBOM attestations: evaluate them with [`docs/EVALUATION_WITH_IMAGES.md`](docs/EVALUATION_WITH_IMAGES.md). No demo image is published; the evaluation device is the mobile app or the Demo Device built from a clone. To build everything from source, use the source stack below.

**Try the live stack** via the community path on [ezkey.org](https://ezkey.org/) — [community instance](https://ezkey.org/community-instance.html) and [community guided tour](https://ezkey.org/community-guided-tour.html) (French under `/fr/`).

**Mobile app:** the Android and iOS 0.2.0 apps are in **closed beta** via the Play internal test track and TestFlight, and are not publicly listed. For the community walkthrough, build and sideload the Android app from this monorepo in developer mode, or run the [Ezkey Demo Device](ezkey-demo-device/README.md) from this monorepo (simulated phone for evaluation and tests; not a store client).

## What Exists Today

- `Admin UI` for day-to-day human administration across Global Admin and Tenant Admin workflows.
- `Admin API` for administration, onboarding, and authentication management.
- `Auth API` for mobile enrollment and authentication flows.
- `Integration API` for machine-to-machine auth attempt lifecycle operations.
- `Mobile app` for device enrollment and user approval flows.
- `CLI and test tooling` for local stack usage, validation, and fallback workflows.
- `Self-hosted stack` for local development, demonstrations, and integration work.

The Admin UI is the primary operator surface. Global Admins manage tenants, platform operations, and sensitive platform actions such as cryptographic key operations. Tenant Admins manage integrations, enrollments, API keys, and day-to-day tenant administration.

## QR sign-in in the development branch

The [QR sign-in guide](docs/QR_SIGN_IN.md) explains how to keep the short code, recognize
a browser and revoke access. A scan can approve immediately when the service and the person
allow it. Scan only a request you just started. Relayed QR codes remain a phishing risk.

## Security Design

Ezkey is built around cryptographic continuity across the full flow, not around a single isolated proof.

- During enrollment, `bind` and `verify` are cryptographically linked.
- During authentication, `pending` and `respond` are cryptographically linked.
- One-time proof tokens and signature validation protect the flow against replay and tampering.
- When secure private-key storage is available on the device, Ezkey uses it as an implementation building block, not as the foundation of its identity.
- In the current Android reference app, per-enrollment private keys live in `Android Keystore` with `StrongBox` requested when available, while long-lived application secrets such as `enrollmentProofToken` and `integrationPublicKey` are sealed separately at rest through an app-level `Android Keystore` AES key. These are related hardening layers, not a single "StrongBox unlocks all app secrets" model.

This is what makes Ezkey a distinct backend-to-mobile security model rather than a passkey-derived approach.

## Quick Start

The supported local **stack** path is the Bash clean start from `ezkey-tests`:

```bash
./ezkey-tests/clean-start.sh
```

Default product **runtime profile** is **integrity** (audit-chain + heartbeat on). For an opt-in
**base** stack (MFA crypto on; audit-integrity monitoring off — limited claims, not “eval-only lab”):

```bash
./ezkey-tests/clean-start.sh --runtime=base
```

See [`docker/README.md`](docker/README.md) § Runtime profiles.

On Windows, use Bash as well, for example through Git Bash.

For stack details, modes, and test-oriented workflow:

- [`ezkey-tests/README.md`](ezkey-tests/README.md)
- [`docker/README.md`](docker/README.md)
- [`docs/LOCAL_STACK_PORTS.md`](docs/LOCAL_STACK_PORTS.md)

### Host Java reactor (fresh clone)

To compile and unit-test the Java modules on the host (Windows, macOS, or Linux), install **JDK 25** and **Maven 3.9+**, then from the repository root:

```bash
./scripts/build.sh --diagnose-only
./scripts/build.sh
```

Use Git Bash on Windows. Do not start with a bare `mvn checkstyle:check` on an empty `~/.m2`: Checkstyle depends on an unpublished in-repo module, and `build.sh` installs it first. Full notes: [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md) § *First clone on a new workstation*.

## Documentation

- [`product-docs/global/product-intent.md`](product-docs/global/product-intent.md) — Product intent (canonical). Root [`PRD.md`](PRD.md) is a stub that points here.
- [`product-docs/global/design-principles.md`](product-docs/global/design-principles.md) — How a trade-off is settled, for people and agents.
- [`docs/PROJECT_POSITIONING.md`](docs/PROJECT_POSITIONING.md) - Strategic positioning and project philosophy.
- [`docs/README.md`](docs/README.md) - Documentation index.
- [`docs/ECOSYSTEM_REPOSITORIES.md`](docs/ECOSYSTEM_REPOSITORIES.md) - Planned integration repos (SMS, directory sync shells) beside the core monorepo.
- [`docs/ADMIN_UI.md`](docs/ADMIN_UI.md) - Admin UI purpose, operator roles, capabilities, and documentation boundaries.
- [`docs/ENDPOINT.md`](docs/ENDPOINT.md) - API reference (section-scoped; not a cold-start dump).
- [`docs/CRYPTO.md`](docs/CRYPTO.md) - Device vs integration signing algorithms.
- [`docs/RECOVERY_CODES_LIFECYCLE_ANALYSIS.md`](docs/RECOVERY_CODES_LIFECYCLE_ANALYSIS.md) - Recovery-code lifecycle analysis and recommended regeneration model.
- [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md) - Development workflow.
- [`docs/OPERATIONAL.md`](docs/OPERATIONAL.md) - Operational and deployment guidance.
- [`docs/cloudflare/`](docs/cloudflare/) - Public static site (`sites/ezkey-org`) and Cloudflare workflow notes.
- [`sites/ezkey-org/`](sites/ezkey-org/) - Source for the ezkey.org static public site (landing, trust/diligence, updates, articles index).
- [`ezkey-admin-ui/README.md`](ezkey-admin-ui/README.md) - Admin UI overview and local usage.
- [`ezkey_mobile/README.md`](ezkey_mobile/README.md) - Mobile application notes.
- [`ezkey-cli-python/README.md`](ezkey-cli-python/README.md) - CLI usage.
- [`AGENTS.md`](AGENTS.md) - Cold-start compass and agent operating notes.

## Security and Compliance

Ezkey is developed with strong cryptographic validation and self-hosted operational control in mind. The project also aims to move in a direction that is favorable to operator-visible operational discipline, without claiming certification or standards equivalence. See [`product-docs/global/normative-posture.md`](product-docs/global/normative-posture.md).

## Feedback and Contributing

- **Bugs and requests:** open a [GitHub issue](https://github.com/mgagp/ezkey/issues).
- **Vulnerabilities:** report them privately, as described in [`SECURITY.md`](SECURITY.md). Do not open a public issue.
- **Contributions:** see [`CONTRIBUTING.md`](CONTRIBUTING.md) for the workflow and what a change must include.

## License

This project is licensed under the MIT License. See [`LICENSE`](LICENSE) for details.
