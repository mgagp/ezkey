# Ezkey Scripts

## Overview

This directory contains utility scripts for Ezkey project management, including OpenAPI specification management and database migration tools.

**Portable Bash only:** use `./scripts/*.sh` from Git Bash on Windows, Linux, or macOS. Do not add `.bat` / `.ps1` / `.cmd` wrappers for repo tooling.

## Maven build (Java reactor)

Single entrypoint for the full validation baseline (Spotless, Checkstyle, clean, install, unit tests):

```bash
./scripts/build.sh
```

Diagnostics only: `./scripts/build.sh --diagnose-only`

On a fresh clone with an empty `~/.m2`, use this script rather than a bare `mvn checkstyle:check`.
The plugin depends on unpublished `org.ezkey:checkstyle-config`; `build.sh` installs that module first.
See [`docs/DEVELOPMENT.md`](../docs/DEVELOPMENT.md) § *First clone on a new workstation*.

Docker-only alternative (no host JDK/Maven): `./scripts/build-docker.sh`. Same DEVELOPMENT.md section.

## Product version sync (ADR-0017 / #1211)

Parent POM `${revision}${changelist}` is the product SemVer source of truth. Align npm / Python /
Android `versionName` / iOS `MARKETING_VERSION` / Jenkins SDK pins, then gate divergence in CI.
Android `versionCode` and iOS `CURRENT_PROJECT_VERSION` stay store-local. .NET stays out until a
client exists (#1219; empty shell removed in #1232):

```bash
./scripts/sync-version.sh
./scripts/check-version-alignment.sh
./scripts/check-version-alignment.test.sh
./scripts/check-doc-version-anchors.sh
./scripts/check-doc-version-anchors.test.sh
```

`check-version-alignment.sh` also runs `check-doc-version-anchors.sh`, so the existing
`version-alignment` CI job fails when the posture Version anchors table drifts from its manifests.
Each table row is compared only with its own manifest value. The checker reads `pom.xml` and
`ezkey-admin-ui/package.json`. It rejects pre-release values, ignores XML comments in Maven
properties, and fails on duplicate properties. It does not read lockfiles and does not check
major-upgrades registry `current`.

Mapping rules (Android strips `-SNAPSHOT`; Python maps it to `.dev0`): see
[`docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md`](../docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md)
§ Alignment mechanisms.

## Git fast-forward helper

Deterministic helper to update the current branch from an upstream branch using fetch + ff-only.
It refuses dirty working trees and stops on divergence. It also refuses a detached HEAD: run
`git switch -c <local-branch>` first, then re-run (no reset).

```bash
./scripts/git-ff-only.sh
```

Optional upstream argument:

```bash
./scripts/git-ff-only.sh origin/release/x.y
```

## Java doctor-curated (punctual hygiene)

Keyword: **`java-doctor-curated`**. Report-only shortlist (SpotBugs + Semgrep + narrow PMD); not a
build gate. See root [`AGENTS.md`](../AGENTS.md) § Java doctor-curated.

```bash
./scripts/java-doctor-curated.sh
```

Config: [`config/java-doctor/`](../config/java-doctor/). Outputs: `logs/java-doctor/` (gitignored).

## PAM doctor-curated (punctual hygiene)

Keyword: **`pam-doctor-curated`**. Report-only shortlist for `ezkey-pam/src` (clang-format Google
preset, clang-tidy, narrow cppcheck). Not a CI gate. Linux reference; macOS install track excluded.
See root [`AGENTS.md`](../AGENTS.md) § PAM doctor-curated.

```bash
./scripts/pam-doctor-curated.sh
```

Config: [`config/pam-doctor/`](../config/pam-doctor/) plus `ezkey-pam/.clang-format` and
`ezkey-pam/.clang-tidy`. Outputs: `logs/pam-doctor/` (gitignored).

Runtime axis, same lane, not a CI gate: rebuild the existing `make test` harnesses with
ASan and UBSan, then Valgrind. `--skip-valgrind` skips Memcheck.

```bash
./scripts/pam-doctor-sanitizers.sh
```

Outputs: `logs/pam-doctor/sanitizers/` (gitignored).

## End-of-life check (major-upgrades register)

Monthly non-blocking check of
[`product-docs/global/hygiene/major-upgrades/registry.yaml`](../product-docs/global/hygiene/major-upgrades/registry.yaml)
against [endoflife.date](https://endoflife.date). Driven by
[`.github/workflows/endoflife-check.yml`](../.github/workflows/endoflife-check.yml).

```bash
pip install --require-hashes -r scripts/requirements-endoflife.txt   # once, if needed
python3 scripts/endoflife-check.py
python3 scripts/endoflife-check.py --json
# GITHUB_TOKEN + GITHUB_REPOSITORY required for issue sync:
python3 scripts/endoflife-check.py --update-issue
```

Exit **0** when the check completes (findings open/update a standing `hygiene` issue — not a CI
failure). See [`product-docs/global/hygiene/README.md`](../product-docs/global/hygiene/README.md)
§ *Cadence & automation*.

## Vulnerability recheck

Weekday check of
[`product-docs/global/hygiene/vulnerability-register.yaml`](../product-docs/global/hygiene/vulnerability-register.yaml).
Stdlib only. Driven by
[`.github/workflows/vuln-recheck.yml`](../.github/workflows/vuln-recheck.yml)
(17:14 UTC, Monday–Friday, plus `workflow_dispatch`). Not part of `ci-gate`.
The job permission is `contents: read`.

```bash
python3 scripts/vuln-recheck.py --self-test
python3 scripts/vuln-recheck.py
# Optional. Fine-grained token with Dependabot alerts: read. Never print it.
# GITHUB_TOKEN cannot read those alerts.
VULN_RECHECK_TOKEN=... python3 scripts/vuln-recheck.py
```

Exit **0** when nothing is actionable, **1** when a `wait_upstream`, `dismissed` or `not_used`
trigger is realized or a `next_recheck` date is due, **2** when the register cannot be read.
A realized `fix_underway` trigger is a note and does not fail the run. `BLOCKING GHSA: n / total` is printed
for Scorecard alert 218 and does not fail the run by itself. Without
`VULN_RECHECK_TOKEN` the alert half is skipped. The owner creates that secret to enable it.

## Security pentest curated (runtime hygiene)

Keyword: **`security-pentest-curated`**. Local-first bounded runtime campaign runner for
Schemathesis + OpenAPI-aware ZAP (`zap-api-scan.py`; `--zap-baseline` is opt-in) + first-party
Nuclei templates. Report-oriented, not a CI gate.
Nuclei prefers a local binary, then Docker (`NUCLEI_IMAGE` in `config/security-pentest/targets.env`).

```bash
./scripts/security-pentest-curated-preflight.sh
./scripts/security-pentest-curated.sh --dry-run
./scripts/security-pentest-curated.sh
# Deeper, more intrusive pass (pass-05+): all Schemathesis checks/phases, ZAP active scan,
# X-Forwarded-For rate-limit probe. Attack one API at a time with --only.
./scripts/security-pentest-curated.sh --deep --zap-active --probe-forwarded-ip
./scripts/security-pentest-curated.sh --deep --only admin
```

Profiles and flags: `--profile default|deep` (`--deep`), `--only admin|auth|integration`
(repeatable), `--zap-active` (drops `-S`), `--probe-forwarded-ip`. Deep knobs live in
`config/security-pentest/targets.env` (`SCHEMATHESIS_DEEP_*`, `SCHEMATHESIS_HEADERS` for a
bearer-authenticated tier, `FORWARDED_IP_PROBE_*`). Docker-run tools reach host ports through
`host.docker.internal` (`host-gateway`), and ZAP / Nuclei runs are wrapped in `timeout`.

Configuration: [`config/security-pentest/`](../config/security-pentest/)

Output (gitignored): `logs/security-pentest/` — `security-pentest.curated.{md,json,html}` plus
`raw/`. Schemathesis findings are one row per operation x check (Server error P1; auth ignored /
negative data accepted with a 2xx P2; contract drift P3).

Current health probe behavior:

- probes multiple health candidates in order (`/api/actuator/health`, `/actuator/health`, `/health`, `/`)
- classifies `200`, `401`, `403` as reachable/observable
- checks both proxy and direct URLs to surface Caddy vs Actuator routing drift

## JavaMelody curated (live-stack performance)

Keyword: **`javamelody-curated`**. Report-only extract from the opt-in JavaMelody collector after a
known workload (typically operational churn). Ranks HTTP/SQL/Spring by total time, drops Actuator
scrape noise, and proposes a small HITL lot. Not a CI gate. See root [`AGENTS.md`](../AGENTS.md)
§ JavaMelody curated.

```bash
./scripts/javamelody-curated.sh
./scripts/javamelody-curated.sh --offline
```

Config: [`config/javamelody/`](../config/javamelody/). Outputs: `logs/javamelody/` (gitignored).
Campaign notes: [`product-docs/global/hygiene/javamelody/`](../product-docs/global/hygiene/javamelody/).

## Quality gate (full-suite + stack health)

Keyword: **`quality-gate`**. On-demand cloud-agent orchestrator for tip health between merge
batches. Runs clean-start HA + JavaMelody, unit/functional/elective/Playwright, operational churn,
then [`stack-health-check.sh`](stack-health-check.sh). Not a CI gate. See root
[`AGENTS.md`](../AGENTS.md) § Quality gate. Requires **Bash >= 4** (associative arrays);
on macOS use Homebrew bash (`brew install bash`) via `#!/usr/bin/env bash` or `bash` from
PATH — not `/bin/bash` (system 3.2). A failed HA clean start is plain RED (the `#747`
Compose retry was removed once the keyset race was fixed); docker-log matching uses
`grep -F` without `-q` under `pipefail`; `now_ms`
validates GNU `date +%s%3N` digits before falling back to `python3` / `node` / whole
seconds (BSD `date` on macOS). `#915` lot 1: portable `sed '$d'` for phase rewrite,
Surefire summary excludes `Time elapsed` class lines. `#915` defect 3: `--no-clean-start` does not
`docker compose down -v` (reuses stack) and skips `unit-tests` for stack-up RAM.
`#915` defect 6: Playwright regenerates the Orval client (`generate:api`) first so a
stale gitignored client cannot false-RED the suite.
CI job `quality-gate` runs the HA helper tests.

```bash
./scripts/quality-gate.sh
./scripts/quality-gate.sh --churn-minutes 5
./scripts/quality-gate-ha.test.sh   # fake-docker HA helpers (ShedLock proof, now_ms, verdicts)
./scripts/stack-health-check.sh
```

Config: [`config/quality-gate/`](../config/quality-gate/). Outputs: `logs/quality-gate/` (gitignored).
Campaign notes: [`product-docs/global/hygiene/quality-gate/`](../product-docs/global/hygiene/quality-gate/).

## Cloudflare (ezkey.org static site)

Pages credentials: prefer `~/.config/ezkey/cloudflare-pages.env` (`CLOUDFLARE_API_TOKEN`,
`CLOUDFLARE_ACCOUNT_ID` only). Shared loader: [`cloudflare/load-pages-env.sh`](cloudflare/load-pages-env.sh).
Canon: [`docs/cloudflare/README.md`](../docs/cloudflare/README.md).

- [`cloudflare/deploy-ezkey-org-preview.sh`](cloudflare/deploy-ezkey-org-preview.sh) — deploy [`sites/ezkey-org/`](../sites/ezkey-org/) to Cloudflare Pages as a **preview**. See [`docs/cloudflare/ezkey-org-site.md`](../docs/cloudflare/ezkey-org-site.md).
- [`cloudflare/deploy-ezkey-org-production.sh`](cloudflare/deploy-ezkey-org-production.sh) — deploy the same folder to the Pages **production** branch (serves the custom domain, e.g. `ezkey.org`, when configured in Cloudflare). Same credentials loader.
- [`cloudflare/upload-auth-api-schema.sh`](cloudflare/upload-auth-api-schema.sh) / [`cloudflare/upload-integration-api-schema.sh`](cloudflare/upload-integration-api-schema.sh) — API Shield schema list/upload/delete for community (`CLOUDFLARE_API_SHIELD_TOKEN`, not the Pages token). Thin aliases: `upload-*-schema-community.sh`.

## Lightsail (community / ezkey.online host)

AWS CLI helpers under [`lightsail/`](lightsail/) to create and bootstrap a **NEW** all-in-one Lightsail VM for the community host (`ezkey-online` / `*.ezkey.online`). **VM lifecycle only** (create / ports / bootstrap / status / delete). Dry-run by default for create / delete / ports. Does **not** change DNS or certificates. Bootstrap also installs `/etc/ssh/sshd_config.d/40-pq-kex.conf` (#1177): hybrid PQ key exchange on the operator SSH channel; authentication still classical. Self-contained tree — may later extract to a private ops repo after e2e validation (see runbook). Runbook: [`docs/lightsail/community-host.md`](../docs/lightsail/community-host.md).

```bash
export AWS_PROFILE=ezkey-lightsail
./scripts/lightsail/create-instance.sh --target community
./scripts/lightsail/open-ports.sh
./scripts/lightsail/bootstrap-host.sh --target community --dry-run
./scripts/lightsail/os-patch-check.sh --target community --dry-run
./scripts/lightsail/status.sh --help
./scripts/lightsail/delete-instance.sh --help
```

[`lightsail/os-patch-check.sh`](lightsail/os-patch-check.sh) — **read-only** Host OS signal over SSH
(`--target community` required; #812): system-release, installed vs latest AL2023 release,
cumulative Critical/Important advisories on that latest dated release (`RELEASE_UPDATE=…`),
`needs-restarting -r`, kernel, `docker ps`. Never updates packages or reboots. Canon:
[`product-docs/global/hygiene/host-os/README.md`](../product-docs/global/hygiene/host-os/README.md)

[`lightsail/tls-pq-probe.sh`](lightsail/tls-pq-probe.sh) — **read-only** hybrid post-quantum TLS
key-exchange probe (#1174): X25519MLKEM768 vs X25519 negative control per hostname, at the edge
(default) or on the host (`--origin --target community`, plus Caddy version/digest). Results:
[`docs/lightsail/community/DEPLOYED.md`](../docs/lightsail/community/DEPLOYED.md) § Transport TLS.
(#909). Rootbeer-local agents only (cloud agents have no SSH route).

App layer remains [`experimental-hybrid/lightsail/`](../experimental-hybrid/lightsail/); image push reuses [`experimental-hybrid/scripts/export-backend-images-to-lightsail.sh`](../experimental-hybrid/scripts/export-backend-images-to-lightsail.sh) with **`--target community`** — no silent SSH host default (#812). Community `--sync-operator-files` installs `Caddyfile.ezkey-online` under that same remote basename (compose bind mount — #863). Do not put community-only secrets or ezkey.online-only DNS checklists into the public compose tree.

## Ops — ezkey.online hostname allowlist (CI)

[`ops/check-ezkey-online-hosts.sh`](ops/check-ezkey-online-hosts.sh) — greps tracked files for
`*.ezkey.online` and fails on any label outside `{auth-api, admin-api, integration-api,
demo-login, admin-ui}`. Bare zone `ezkey.online` is allowed only when it is **not** written as
an `http(s)` URL to the apex (that form fails). Not-served names (`n`, `auth`, `www`, …) may
appear only in [`docs/lightsail/community-host.md`](../docs/lightsail/community-host.md) §
*Product hostnames*. Wired into the `lightsail` job in
[`.github/workflows/ci.yml`](../.github/workflows/ci.yml). Unit tests:
[`ops/check-ezkey-online-hosts.test.sh`](ops/check-ezkey-online-hosts.test.sh).

```bash
./scripts/ops/check-ezkey-online-hosts.sh
./scripts/ops/check-ezkey-online-hosts.test.sh
```

## Ops — Docker log hygiene (host-local)

[`ops/docker-log-hygiene.sh`](ops/docker-log-hygiene.sh) — check json-file rotation / sizes (default), optional `--scan` (pattern **counts** only; stdout+stderr; `--since`; streamed), `--project`, `--purge` dry-run / `--purge --apply --yes` (project container IDs only; rotated-file search often needs **sudo**). No remote/SSH. Canon: [`docs/OPERATIONAL.md`](../docs/OPERATIONAL.md) § Log rotation and hygiene.

```bash
bash scripts/ops/docker-log-hygiene.sh --project ezkey-experimental-lightsail
bash scripts/ops/docker-log-hygiene.sh --project ezkey-experimental-lightsail --scan
bash scripts/ops/docker-log-hygiene.sh --project ezkey-experimental-lightsail --purge
bash scripts/ops/docker-log-hygiene.sh --project ezkey-experimental-lightsail --purge --apply --yes
```

`--purge --apply` requires `--project` (or `COMPOSE_PROJECT_NAME`); host-wide apply is refused.
Pre-upgrade scan: sync `scripts/ops/` with `--target community --sync-operator-files` **without** `--remote-up` (or `scp` the script), run `--scan`, then `--target community --remote-up`.

## Initial Problem

Demo projects were using two different approaches for OpenAPI specifications:

- **ezkey-demo-device** : Live URL (`http://localhost:8080/v3/api-docs`)

## Adopted Solution: Standardized Local File

### Why This Approach?

**Advantages:**
- ✅ **Build stability** : No network dependency
- ✅ **Version control** : Controlled management of API changes
- ✅ **Simple CI/CD** : No need to start services
- ✅ **Reproducibility** : Identical builds every time
- ✅ **Independence** : Development possible without running APIs

**Disadvantages:**
- ❌ **Manual maintenance** : Requires updating the file
- ❌ **Desynchronization risk** : Possibility of having obsolete DTOs

## Database Migration Scripts

### Role-separated migration contract

The migration tool is aligned with the PostgreSQL role split documented in
[`docs/DATABASE_ROLE_PERMISSIONS_MATRIX.md`](../docs/DATABASE_ROLE_PERMISSIONS_MATRIX.md):

- Flyway connects as `ezkey_migrate`; it does not use an application role or the `postgres`
  superuser.
- `ezkey_migrate` owns schema objects and performs DDL.
- Runtime DML grants are deliberately outside Flyway and are applied after a successful migration
  by [`db/apply-grants.sh`](db/apply-grants.sh).
- Docker Compose enforces this sequence automatically:
  `postgres init → migration → db-grants → APIs`.
- For a new local non-Docker database, run:

  ```bash
  ./scripts/db/create-roles.sh
  ./scripts/ezkey-flyway.sh
  ./scripts/db/apply-grants.sh
  ./scripts/db/verify-grants.sh  # optional privilege smoke check
  ```

Forced Auth-first keyset readiness (ADR-0012 / TB-2026-08-28), not a lucky clean-start:

```bash
./scripts/repro-auth-keyset-readiness.sh
./scripts/repro-auth-keyset-readiness.sh negative
./scripts/repro-auth-keyset-readiness.sh positive
```

`ezkey-flyway.sh` and `ezkey-flyway-jar.sh` run Flyway only. They intentionally do not create
LOGIN roles or apply runtime grants. This keeps schema evolution separate from credential
provisioning and authorization policy.

### Spring Boot Mode Scripts (Recommended)

These scripts use the modern Spring Boot Maven plugin approach with `mvn spring-boot:run`.

#### Bash (Linux/macOS/Git Bash)
```bash
./scripts/ezkey-flyway.sh [COMMAND]
```

#### Available Commands
- No argument : Run default migration
- `--info` : Show migration info
- `--repair` : Repair migration history
- `--migrate` : Run migrations explicitly

### JAR Mode Scripts (Production-Ready)

These scripts build and run the executable JAR directly, suitable for production deployments.

#### Bash (Linux/macOS/Git Bash)
```bash
./scripts/ezkey-flyway-jar.sh [COMMAND]
```

#### Available Commands
- No argument : Run default migration
- `--info` : Show migration info
- `--repair` : Repair migration history
- `--migrate` : Run migrations explicitly

### Migration Tool Features

Both script modes provide:
- **Automatic JAR building** : Builds migration JAR if not present
- **Spring Boot integration** : Uses the new `EzkeyCoreApp` application
- **Command-line interface** : Supports all Flyway commands
- **Cross-platform** : Works on Windows (Git Bash), Linux, and macOS
- **Error handling** : Proper error messages and exit codes

## OpenAPI Specification Management

### Centralized Specification System

Ezkey now uses a centralized approach for managing OpenAPI specifications. All specifications are stored in the `specs/` directory and automatically synchronized across all projects.

### Synchronization Scripts

#### Bash script (Windows Git Bash, Linux, macOS)
```bash
./scripts/update-specs.sh [OPTIONS]
```

#### Available Options
- `--admin-only` : Update only admin-api specification
- `--admin-from-build` : Regenerate admin-api from code without a stack (Maven + Docker): runs
  `AdminOpenApiSpecDriftTest`, which CI uses to fail on drift (#698)
- `--auth-only` : Update only auth-api specification
- `--integration-only` : Update only integration-api specification
- `--all` : Update all specifications (default)
- `--help` : Display help

Auth API and Integration API canonical output is host-neutral: `update-specs.sh --auth-only`
and `--integration-only` strip top-level `servers` after fetch. Do not put community or localhost
hosts back into Java `@Server` annotations. To build Cloudflare upload artifacts:

```bash
# Community (ezkey.online) — default
./scripts/package-auth-api-cloudflare-schema.sh
./scripts/cloudflare/upload-auth-api-schema.sh --list
./scripts/package-integration-api-cloudflare-schema.sh
./scripts/cloudflare/upload-integration-api-schema.sh --list
```

See [`docs/cloudflare/auth-api-schema-validation.md`](../docs/cloudflare/auth-api-schema-validation.md)
and [`docs/cloudflare/integration-api-schema-validation.md`](../docs/cloudflare/integration-api-schema-validation.md).

## Additional Scripts

- `format-specs.sh` - Format existing JSON specifications for better readability
- `package-auth-api-cloudflare-schema.sh` - Auth API Cloudflare schema (community default; `--server` to override)
- `cloudflare/upload-auth-api-schema.sh` - list or upload community Auth artifact (`CLOUDFLARE_API_SHIELD_TOKEN`)
- `cloudflare/upload-auth-api-schema-community.sh` - thin alias of `upload-auth-api-schema.sh`
- `package-integration-api-cloudflare-schema.sh` - Integration API Cloudflare schema (community default; `--server`)
- `cloudflare/upload-integration-api-schema.sh` - list or upload community Integration artifact (same shield token; does not delete Auth)
- `cloudflare/upload-integration-api-schema-community.sh` - thin alias of `upload-integration-api-schema.sh`
- `dependabot-merge-lane.sh` / `dependabot-merge-lane.test.sh` - Dependabot fast-lane classifier
- `agent-merge-lane.sh` / `agent-merge-lane.test.sh` - agent-authored lane classifier (light docs, patch bumps). Standalone tests: `bash scripts/agent-merge-lane.test.sh`. Policy: [`product-docs/global/hygiene/dependabot/README.md`](../product-docs/global/hygiene/dependabot/README.md) § Agent-authored lane (#2042)

## Recommended Workflow

### 1. Daily Development
```bash
# Run database migrations as ezkey_migrate
./scripts/ezkey-flyway.sh

# Re-apply runtime DML grants after schema changes (not needed for --info/--validate)
./scripts/db/apply-grants.sh

# Start the APIs
mvn spring-boot:run -pl ezkey-auth-api &
mvn spring-boot:run -pl ezkey-admin-api &

# Update specs when API changes
./scripts/update-specs.sh

# Recompile demo projects
mvn clean compile -pl ezkey-demo-device
```

### 2. Before Commit
```bash
# Check migration status
./scripts/ezkey-flyway.sh --info

# Check that specs are up to date
./scripts/update-specs.sh --all

# Test that everything compiles
mvn clean compile -pl ezkey-demo-device
```

### 3. Production Deployment
```bash
# Build the dedicated migration JAR
cd ezkey-migration
mvn package -Pmigration-jar

# Supply the ezkey_migrate datasource credentials through the environment,
# then inspect and run migrations.
java -jar target/ezkey-migration.jar --info
java -jar target/ezkey-migration.jar

# Apply the reviewed runtime role matrix after Flyway succeeds.
cd ..
./scripts/db/apply-grants.sh
```

### 4. CI/CD
CI/CD builds use local files directly, ensuring stability.

## File Structure

```
specs/                         # Centralized specifications
├── admin-api/
│   ├── openapi-spec.json      # Admin API specification
│   └── README.md              # API documentation
├── auth-api/
│   ├── openapi-spec.json      # Auth API specification
│   └── README.md              # API documentation
└── README.md                  # Centralized specs documentation

ezkey-demo-device/
├── openapi-spec.json          # Links to specs/auth-api/openapi-spec.json
└── pom.xml                    # Uses local file

ezkey-sdk/
├── admin-api-spec.json        # Links to specs/admin-api/openapi-spec.json
└── auth-api-spec.json         # Links to specs/auth-api/openapi-spec.json

scripts/
├── ezkey-flyway.sh            # Migration script (Spring Boot mode)
├── ezkey-flyway-jar.sh        # Migration script (JAR mode)
├── update-specs.sh            # OpenAPI sync from live APIs
└── README.md                  # This documentation
```

## Maven Configuration

Both projects now use the same configuration:

```xml
<inputSpec>${project.basedir}/openapi-spec.json</inputSpec>
```

## Error Handling

### If API is not available
The script displays an error message and does not modify existing files.

### If download fails
The script automatically restores the previous backup.

### JSON Validation
The script automatically validates downloaded JSON (if `jq` is installed).

## Prerequisites

- `curl` : For downloading specifications
- `jq` (optional) : For JSON validation
- APIs started : To be able to download specs

## Usage Examples

### Complete Update
```bash
./scripts/update-openapi-specs.sh
```

### Selective Update
```bash
./scripts/update-openapi-specs.sh --device
./scripts/update-openapi-specs.sh --app
```

### Help Verification
```bash
./scripts/update-openapi-specs.sh --help
```

## Integration with Development Workflow

1. **API Modification** : Develop in `ezkey-auth-api` or `ezkey-admin-api`
2. **Local Testing** : Start the API and test
3. **Synchronization** : Execute the update script
4. **Validation** : Recompile demo projects
5. **Commit** : Include updated `openapi-spec.json` files

## Advantages of This Approach

- **Consistency** : Both projects use the same approach
- **Reliability** : No broken builds due to network issues
- **Traceability** : API changes are visible in Git
- **Flexibility** : Ability to revert to a previous version
- **Performance** : Faster generation (no download at each build)

## Security Considerations

### API Access
- Scripts only access local development APIs
- No production API access through these scripts
- Secure error handling prevents information leakage

### File Management
- Automatic backup before updates
- Validation of downloaded specifications
- Safe fallback to previous versions

## Troubleshooting

### Common Issues

**API not responding:**
```bash
# Check if APIs are running
curl http://localhost:8080/v3/api-docs
curl http://localhost:9080/v3/api-docs
```

**Permission denied:**
```bash
# Make script executable (Linux/Mac)
chmod +x scripts/update-openapi-specs.sh
```

**JSON validation failed:**
```bash
# Install jq for JSON validation
# Ubuntu/Debian
sudo apt-get install jq

# macOS
brew install jq

# Windows
# Download from https://stedolan.github.io/jq/download/
```

### Script Debugging

Enable verbose output:
```bash
./scripts/update-openapi-specs.sh --verbose
```

Check script syntax:
```bash
# Bash
bash -n scripts/update-openapi-specs.sh

# Windows
# Check batch file syntax manually
```

## Best Practices

### Development
- Always update specs after API changes
- Test compilation before committing
- Keep backup files for safety

### CI/CD Integration
- Use local files in build pipelines
- Validate specs during build process
- Include spec updates in version control

### Maintenance
- Regular validation of spec files
- Monitor for API changes
- Update documentation when needed

## Connector scenarios

`ci-connector-scenarios.sh` replays the delivery connector scenarios and the log canary on a real stack, with no human. It wipes the volumes of the Compose project in use. See [`ezkey-connectors/README.md`](../ezkey-connectors/README.md).
