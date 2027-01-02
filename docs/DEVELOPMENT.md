# Ezkey Development Guide

## Table of Contents
1. [OpenAPI Documentation](#openapi-documentation)
2. [Development Workflow](#development-workflow) — [first clone](#first-clone-on-a-new-workstation) · [Codex Cloud](#codex-cloud)
3. [Quality Assurance](#quality-assurance) — [CI checks](#continuous-integration)

---

## OpenAPI Documentation

### Overview
This document covers the development workflow and documentation practices for Ezkey's backend-first cryptographic MFA platform.

### Current State
- **OpenAPI support**: SpringDoc-based API documentation is part of the development workflow.
- **Scope**: Admin, mobile, and integration-facing API surfaces evolve over time and should be documented from the codebase rather than maintained as fixed counts here.
- **Status**: Treat this guide as workflow guidance, not as an authoritative inventory of current endpoints.

### Controllers and Endpoints

#### IntegrationController (`/api/v1/integrations`) - 6 endpoints
- `GET /api/v1/integrations` - List all integrations
- `GET /api/v1/integrations/{id}` - Get integration by ID
- `POST /api/v1/integrations` - Create new integration
- `PUT /api/v1/integrations/{id}` - Update integration
- `DELETE /api/v1/integrations/{id}` - Delete integration
- `GET /api/v1/integrations/{id}/enrollments` - Get integration enrollments

#### EnrollmentController (`/api/v1/enrollments`) - key operations
- `GET /api/v1/enrollments` - List all enrollments (admin scope)
- `POST /api/v1/enrollments` - Create new enrollment (admin scope)
- `GET /api/v1/enrollments/{id}` - Get enrollment by ID (admin scope)
- `PUT /api/v1/enrollments/{id}` - Update enrollment (admin scope)
- `DELETE /api/v1/enrollments/{id}` - Delete enrollment (admin scope)
- `POST /api/v1/enrollments/bind` - Bind enrollment to device using proof token payload (auth scope)
- `POST /api/v1/enrollments/verify` - Complete enrollment verification (auth scope)
- `GET /api/v1/enrollments/{id}/auth-attempts` - Get enrollment auth attempts (admin scope)

#### AuthAttemptController (`/api/v1/auth-attempts`) - key operations
- `GET /api/v1/auth-attempts` - List all auth attempts (admin scope)
- `POST /api/v1/auth-attempts` - Create auth attempt (admin scope)
- `GET /api/v1/auth-attempts/{id}` - Get auth attempt by ID (admin scope)
- `GET /api/v1/auth-attempts/{id}/wait` - Wait for authentication completion (admin scope)
- `POST /api/v1/auth-attempts/pending` - Retrieve pending request using proof payload (auth scope)
- `POST /api/v1/auth-attempts/respond` - Submit decision for pending request (auth scope)

### OpenAPI Configuration

#### Global Configuration
```java
@Configuration
@OpenAPIDefinition(
    info = @Info(
        title = "Ezkey API",
        version = "1.0.0",
        description = "REST API for Ezkey - Open Source Cryptographic MFA Platform",
        contact = @Contact(
            name = "Ezkey Team",
            email = "info@ezkey.org",
            url = "https://ezkey.org"
        ),
        license = @License(
            name = "MIT License",
            url = "https://opensource.org/licenses/MIT"
        )
    ),
    servers = {
        @Server(url = "http://localhost:8080", description = "Development server"),
        @Server(url = "https://api.ezkey.org", description = "Production server")
    }
)
public class OpenApiConfig {

    @Bean
    public OpenAPI customOpenAPI() {
        return new OpenAPI()
            .components(new Components()
                .addSecuritySchemes("bearerAuth",
                    new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("JWT Authentication Token")
                )
            )
            .addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
    }
}
```

#### Application Properties
```properties
# OpenAPI/Swagger Configuration
springdoc.api-docs.path=/api-docs
springdoc.swagger-ui.path=/swagger-ui/index.html
springdoc.swagger-ui.operationsSorter=method
# Do not set tagsSorter=alpha — curated OpenAPI tags[] order must remain visible
springdoc.swagger-ui.doc-expansion=none
springdoc.swagger-ui.disable-swagger-default-url=true
springdoc.swagger-ui.custom-site-title=Ezkey API Documentation
```


### Controller Documentation Examples

#### IntegrationController Documentation
```java
@RestController
@RequestMapping("/api/v1/integrations")
@Tag(name = "Integrations", description = "Integration management API")
public class IntegrationController {

    @Operation(summary = "Get all integrations")
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "List retrieved successfully"),
        @ApiResponse(responseCode = "500", description = "Internal server error")
    })
    @GetMapping
    public ResponseEntity<List<IntegrationResponse>> getAll() { ... }

    @Operation(summary = "Get integration by ID")
    @ApiResponses(value = {
        @ApiResponse(responseCode = "200", description = "Integration found"),
        @ApiResponse(responseCode = "404", description = "Integration not found")
    })
    @GetMapping("/{id}")
    public ResponseEntity<IntegrationResponse> getById(
        @Parameter(description = "Integration ID", example = "1")
        @PathVariable Integer id) { ... }

    @Operation(summary = "Create new integration")
    @ApiResponses(value = {
        @ApiResponse(responseCode = "201", description = "Integration created successfully"),
        @ApiResponse(responseCode = "400", description = "Invalid data")
    })
    @PostMapping
    public ResponseEntity<IntegrationResponse> create(
        @Parameter(description = "Integration data", required = true)
        @Valid @RequestBody IntegrationCreateRequest request) { ... }
}
```

### DTO Documentation

#### Required fields: Bean Validation + `@Schema(required = true)`

Ezkey intentionally uses **both** Bean Validation annotations (e.g., `@NotNull`, `@NotBlank`) and
`@Schema(required = true)` on required DTO fields:

- Springdoc infers “required” from Bean Validation automatically.
- `@Schema(required = true)` is kept for **explicitness and consistency** across the codebase.

#### Request DTOs
```java
@Schema(description = "Request to create a new integration")
public class IntegrationCreateRequest {

    @Schema(description = "Unique integration code", example = "GOOGLE_AUTH", required = true)
    @NotBlank(message = "Code is required")
    private String code;

    @Schema(description = "Integration logo URL", example = "https://example.com/logo.png")
    private String logo;
}
```

#### Response DTOs
```java
@Schema(description = "Response containing integration details")
public class IntegrationResponse {

    @Schema(description = "Unique integration ID", example = "1")
    private Integer id;

    @Schema(description = "Unique integration code", example = "GOOGLE_AUTH")
    private String code;

    @Schema(description = "Integration active status", example = "true")
    private Boolean active;

    @Schema(description = "Creation date", example = "2025-01-15T10:30:00")
    private LocalDateTime createdAt;
}
```

### Error Handling Documentation
```java
@Schema(description = "Standardized error response")
public class ErrorResponse {

    @Schema(description = "Error code", example = "RESOURCE_NOT_FOUND")
    private String code;

    @Schema(description = "Error message", example = "Integration with ID 123 not found")
    private String message;

    @Schema(description = "Error timestamp", example = "2025-01-15T10:30:00")
    private LocalDateTime timestamp;

    @Schema(description = "Request path", example = "/api/v1/integrations/123")
    private String path;
}
```

#### Validation and constraint violations (HTTP 400)

Validation failures must return **HTTP 400** (not 500). Apply defense in depth:

- **DTO layer**: Use Bean Validation annotations (`@NotNull`, `@NotBlank`, etc.).
- **Controller layer**: Use `@Valid` on `@RequestBody` (and nested DTOs) so validation happens before persistence.
- **Exception mapping**: Ensure `GlobalExceptionHandler` maps:
  - `MethodArgumentNotValidException` → 400 (field-level validation errors)
  - `DataIntegrityViolationException` → 400 (database constraint violations as a safety net)

### OpenAPI Testing
```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OpenApiIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void shouldGenerateOpenApiSpecification() {
        ResponseEntity<String> response = restTemplate.getForEntity("/api-docs", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("openapi");
        assertThat(response.getBody()).contains("Ezkey API");
    }

    @Test
    void shouldServeSwaggerUI() {
        ResponseEntity<String> response = restTemplate.getForEntity("/swagger-ui/index.html", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("Swagger UI");
    }
}
```

## Development Workflow

### First clone on a new workstation

A fresh git clone plus an empty `~/.m2` is the expected first-build situation on **Windows, macOS, or Linux**. It is not a Mac-only problem, and it does not require a custom Checkstyle remote repository.

**Prerequisites**

- JDK 25 (`JAVA_HOME` recommended; `java` and `mvn` must agree on that JDK)
- Maven 3.9+
- Bash — `./scripts/*.sh` from Git Bash on Windows, or the system Bash on macOS/Linux
- Docker Desktop (or Engine + Compose) for the local stack
- Node.js: root [`.nvmrc`](../.nvmrc) pins **24** (LTS) as the single source of truth for Admin UI, mobile JS CI (`node-version-file: '.nvmrc'`), and agent workstations. Orval and package `engines` must be satisfied by that runtime (`ezkey-admin-ui` and `ezkey_mobile` require `>=24`; Orval needs `>=22.18`). Bruno CLI follows the tool you install locally. **nvm-windows** does not read `.nvmrc` automatically — run `nvm install 24` then `nvm use 24`, then `corepack enable` for Yarn 4. After **every checkout** (and after `npm ci`) in `ezkey-admin-ui/`, run `npm run generate:api` — the Orval client under `src/generated/` is **gitignored**. Skipping it leaves a stale or missing client; the Integrity page (and other Orval-backed screens) can crash at runtime. Orval reads the committed `ezkey-admin-ui/openapi-spec.json` (no live API required).

**Do this**

```bash
./scripts/build.sh --diagnose-only
./scripts/build.sh
```

`build.sh` installs the unpublished `org.ezkey:checkstyle-config` module into the local Maven repository **before** `mvn checkstyle:check`. That artifact is not on Maven Central or Apache Snapshots. A first `checkstyle:check` on an empty `~/.m2` fails with a cached "not found in apache.snapshots" error that looks like a missing plugin repository.

On macOS, Temurin via SDKMAN is not registered with `/usr/libexec/java_home`. `build.sh` therefore also probes `~/.sdkman/candidates/java/current` when `JAVA_HOME` is unset. A login shell that already exports SDKMAN `JAVA_HOME` needs no extra step. System `/bin/bash` is 3.2: scripts with `set -u` must not expand empty arrays as `"${arr[@]}"` (that fails before Playwright even starts).

**Do not** treat `mvn checkstyle:check` or `mvn -pl some-module …` as the first command on a machine that has never built this reactor. Use the script, or see [Reliable Local Maven Validation](#reliable-local-maven-validation) for the expanded sequence.

**POSIX vs Windows in Tink tests:** `TinkKeyManager` requires master-key files at mode `600` on macOS/Linux and skips that check on Windows. Tests must write temp keys through `TestMasterKeys` (owner-only permissions). Copying `Files.writeString` without that helper fails on a POSIX first build even when Windows is green.

**Postgres first-boot roles:** `docker/postgres/init/01-create-roles.sh` is bind-mounted into `postgres:19-alpine` and must be executable (`git` mode `100755`). A `644` checkout plus Docker Desktop on macOS fails first init with `/bin/sh: bad interpreter: Permission denied`; Postgres can still become healthy while application roles are missing and the rest of the stack stays `Created`.

**Postgres major line change (18 → 19, #1421):** a data volume created by the previous major is not readable by the new one. After pulling a change that moves the `postgres` image to a new major, `./docker/start.sh` on the old `postgres-data` volume leaves Postgres failing to start (`database files are incompatible with server`). Run clean-start (wipes the volume), or dump and restore first if the local data matters (see `docker/README.md`).

Without a host JDK, use [`./scripts/build-docker.sh`](../scripts/build-docker.sh) instead ([Docker-only Java validation](#docker-only-java-validation-no-host-jdkmaven)).

### Codex Cloud

For a task in the [implementation queue](../product-docs/global/backlog/issue-priority.md#hosts-and-waves),
check the host labels, open PRs and ordering constraints first. Work on one issue or slice at a
time so two tasks do not edit the same contract (#1879).

1. Select **Work in → Cloud → ezkey** for `mgagp/ezkey`. Start from the requested GitHub ref
   (normally `main`). Local edits and unpushed commits stay on the original machine.
2. Give the task the issue URL, the [goal frame](../product-docs/methodology/README.md#autonomy-within-a-frame),
   files to avoid and the expected handoff. For example, “Implement the agreed slice on a dedicated branch.
   Report the base SHA, decisions and reasons, checks and gaps in one draft PR. Leave the merge
   to the owner.” Include the relevant issue text if the task cannot read GitHub.
3. In the existing checkout, check `git status --short --branch` and `git rev-parse HEAD`.
   Follow [the evidence table](../AGENTS.md#evidence) for the files you change. A docs-only task
   can check links and search for stale wording without starting services.

The published environment supplies the install script and start instructions. In each new shell that runs
Maven, load the cache and proxy settings before using the [first-clone commands](#first-clone-on-a-new-workstation).

```bash
. /workspace/.ezkey-tools/maven-env
./scripts/build.sh --diagnose-only
```

If the helper is missing, check the selected environment and its installation report. For Java
changes, run `./scripts/build.sh` on the working tree including your edits. Check Docker availability,
Surefire skips and the [Admin OpenAPI check](#continuous-integration) before claiming PostgreSQL
coverage. Report the separate `ezkey-tests` suite only if it ran. Clean Start removes test volumes.

For Admin UI work, run `npm run generate:api` in `ezkey-admin-ui/` after each checkout. For mobile
JavaScript, use the pinned Yarn version and `yarn install --immutable` in `ezkey_mobile/`. The
environment's start instructions cover the proxy and Yarn fallback if Corepack cannot resolve DNS.
Hand off device and host checks with the commit and remaining steps.

Keep credentials and deployment access out of the environment. After changing the
[Cloud setup](https://learn.chatgpt.com/docs/environments/cloud-environments), republish it and
verify it in a new task.

### Codex on a workstation

Codex reads `AGENTS.md`, which sends it to the originals in `.claude/skills/` and `.claude/rules/`.
Its import from Claude Code can also copy them into `.agents/` and `.codex/` in each checkout. Those
copies go stale, so they are gitignored and nothing relies on them. Turn that sync off in the Codex
settings (`external-agent-import-sync-enabled` in `~/.codex/config.toml`), then delete the two folders.

### Code Quality Standards
- **Java 25+**: Use modern Java features
- **Spring Boot**: Follow Spring Boot best practices for the line in root `pom.xml` (`spring-boot.version`)
- **Maven**: Use Maven for dependency management
- **UTF-8**: All files in UTF-8 without BOM
- **Javadoc**: Complete and detailed documentation

### Windows Bash Selection (Git for Windows only)

For this repository on Windows, Bash commands must run with **Git Bash from Git for Windows**.

- Required binary: `C:\Program Files\Git\bin\bash.exe`
- Forbidden for repo scripts: `C:\Windows\System32\bash.exe` (WSL shim)

When running from PowerShell or another Windows-hosted shell, always use:

```powershell
& "C:\Program Files\Git\bin\bash.exe" -lc '<command>'
```

Quick verification command:

```powershell
& "C:\Program Files\Git\bin\bash.exe" -lc 'command -v bash; uname -a'
```

Expected identity is `MINGW`/`MSYS` (Git Bash), not WSL Linux.

### Rootbeer preflight

Run these three checks from the session that will do the work. An interactive terminal and Codex Desktop can run under the same Windows account with different access (#1789).

| Check | What it establishes |
| --- | --- |
| `& "C:\Program Files\Git\bin\bash.exe" -lc 'uname -s'` | Git for Windows starts in this session. `NtCreateDirectoryObject … 0xC0000022` before `uname` is the [MSYS2 AppContainer startup error](https://github.com/microsoft/mxc/issues/1061). The fix shipped in [Git for Windows 2.98.0-rc0](https://github.com/git-for-windows/git/releases/tag/v2.98.0-rc0.windows.1). |
| `docker ps` | The session can reach the Docker Desktop engine. A denial on `dockerDesktopLinuxEngine` can persist after Bash works. Use the desktop approval flow to approve the Docker command in the host context. |
| `gh api user --hostname github.com --jq .login` | The session has a valid GitHub identity. If the interactive terminal works and this call returns 401, check credential access from the approved host context. The command returns the login only. Keep PATs and local `.env` contents out of the chat. |

Run `./scripts/build.sh` at the repository root. For a disposable Rootbeer stack, use `./clean-start.sh` or `./clean-start.sh --ha` from `ezkey-tests/` on the checkout being verified. Clean Start removes the local test volumes. Wait for bootstrap before opening the Admin UI walk. See [stack ports](LOCAL_STACK_PORTS.md) and the [browser validation guide](testing/AGENT_UI_VALIDATION.md).

### Reliable Local Maven Validation

For autonomous local validation after substantive Java changes, use the repository-root Bash flow
below before any targeted module optimization:

```bash
mvn spotless:apply
mvn -pl checkstyle-config install -DskipTests
mvn checkstyle:check
mvn clean
mvn install -DskipTests
```

This is the most reliable path because Checkstyle depends on the internal `checkstyle-config`
module. That artifact is not published to a remote repository, so a fresh `~/.m2` must install it
locally before `checkstyle:check` can resolve the plugin dependency. **`./scripts/build.sh`** is the
single portable entrypoint (Git Bash on Windows, Linux, or macOS); it performs this bootstrap
automatically. It auto-detects the canonical JDK 25 path on the maintainer Windows
workstation when `JAVA_HOME` is unset, and SDKMAN's `~/.sdkman/candidates/java/current` on macOS/Linux.
From a Windows-hosted agent shell (PowerShell), invoke Git
Bash explicitly: `& "C:\Program Files\Git\bin\bash.exe" -lc './scripts/build.sh'`.

### Docker-only Java validation (no host JDK/Maven)

When you only have Docker (or want a reproducible path on QA machines), use:

```bash
./scripts/build-docker.sh
```

This mirrors `./scripts/build.sh`: it runs `spotless:apply` against the bind-mounted checkout, then
builds the Docker `build-validation` target in [`docker/Dockerfile`](../docker/Dockerfile) (Spotless
check, Checkstyle, clean, `install -DskipTests`, `test` excluding `ezkey-tests`). On **Git Bash for
Windows**, the script sets `MSYS_NO_PATHCONV` so `docker run -w /workspace` is not rewritten to a
host path.

Options:

- `--check-only` — skip `spotless:apply`; validation only (reports formatting drift without rewriting files).
- `--no-cache` — pass `--no-cache` to the validation `docker build`.
- `--diagnose-only` — print Docker/compose discovery and exit.

Maven cache notes:

- Image builds and the `build-validation` target use **BuildKit** cache mounts (`RUN --mount=type=cache` in the Dockerfile). That is not a Docker named volume.
- `spotless:apply` uses a **named volume** for container `/root/.m2` (default `ezkey-maven-spotless-cache`; override with `EZKEY_SPOTLESS_MAVEN_VOLUME`).

Only after that baseline succeeds should you run targeted follow-up commands, for example:

```bash
mvn test -pl '!ezkey-tests'
mvn test -pl 'ezkey-admin-api,!ezkey-tests'
mvn test -pl 'ezkey-auth-api,!ezkey-tests'
```

### Maven Version Management and Branch Isolation

Ezkey uses **CI-friendly Maven versions** with branch-specific qualifiers to prevent artifact collisions when working on multiple branches locally.

#### How It Works

- **Root POM version**: `${revision}${changelist}` (product SemVer, ADR-0017)
  - `revision`: Base version (default: `0.2.0`)
  - `changelist`: Suffix (default: `-SNAPSHOT`)
- **Flatten**: `flatten-maven-plugin` (`resolveCiFriendliesOnly`) resolves those placeholders in installed/deployed POMs
- **Cross-ecosystem sync**: `./scripts/sync-version.sh` aligns npm / Python / Android / Jenkins SDK pins; `./scripts/check-version-alignment.sh` is the CI divergence gate. .NET is deferred until a client exists (#1219; empty shell removed in #1232). Details: [`VERSIONING_AND_DEPLOY_TRACEABILITY.md`](VERSIONING_AND_DEPLOY_TRACEABILITY.md) § Alignment mechanisms.
- **Defaults**: Parent POM properties supply the defaults; `mvn` / `./scripts/build.sh` work without a local config file. Optional per-checkout overrides: copy `.mvn/maven.config.example` → gitignored `.mvn/maven.config` (e.g. `-Drevision=0.3.0-wt1`). See root `AGENTS.md` § Local Maven version properties.
- **Branch isolation**: `scripts/mvn-branch.sh` appends `-<branch>` to `revision` so local `install` coordinates do not collide across branches

#### Building Without Collisions

Use Bash on every platform, including Git Bash on Windows:

```bash
./scripts/mvn-branch.sh clean install
```

**Standard Maven (works, but no branch isolation):**
```bash
mvn clean install
```

#### How Branch Qualifiers Are Generated

- **Feature branches**: `0.3.1-feature-login-SNAPSHOT` (branch name sanitized)
- **Main/master**: `0.3.1-SNAPSHOT` (no qualifier)
- **Detached HEAD**: `0.3.1-abc1234-SNAPSHOT` (fallback to git SHA)

#### IDE Configuration

For IntelliJ IDEA or other IDEs, you can configure Maven to use the wrapper:

1. **IntelliJ IDEA**: Settings → Build, Execution, Deployment → Build Tools → Maven → Runner
   - Prefer `scripts/mvn-branch.sh` as the Maven executable, or set `-Drevision=0.3.1-<branch>` for local isolation

2. **Alternative**: Use the wrapper script as your Maven executable path in IDE settings

#### Release tagging (not implemented in GitHub Actions)

There is **no** tag-triggered release workflow today. Do not expect GitHub Actions to publish
artifacts when you push a `vX.Y.Z` tag. A future Maven Central release train would need its own
workflow (version properties, signing, deploy). Until then, use local/`./scripts/build.sh` builds
and the PR `CI` workflow only.

**Branch conventions (local version isolation only):**
- **`main`**: `X.Y.Z-SNAPSHOT` (next development version)
- **Feature branches**: optional branch-specific revision via `scripts/mvn-branch.sh` or
  `.mvn/maven.config` (e.g. `-Drevision=0.3.1-feature-login`)
- Feature branches do **not** publish to Maven Central

Living entry points: this section, root `AGENTS.md` § Local Maven version properties,
`.mvn/maven.config.example`, and `scripts/mvn-branch.sh`.

### Git Workflow
- **Conventional Commits**: Use conventional commit messages
- **Atomic Commits**: Keep commits focused and atomic
- **Issue Numbers**: Include issue numbers when applicable
- **Branch Strategy**: Feature branches for new development

### Code Review Process
- **Automated Checks**: GitHub Actions `CI` workflow — wait for **`ci-gate`** (see below)
- **Manual Review**: Peer review for all changes
- **Security Review**: Security-focused review for sensitive changes
- **Documentation**: Ensure documentation is updated

---

## Quality Assurance

### Continuous Integration

PR and `main` pushes run the aggregate workflow [`.github/workflows/ci.yml`](../.github/workflows/ci.yml).
A `changes` job (path filter) decides which suites run. Unrelated areas are **skipped**, not left
pending. Manual `workflow_dispatch` and the **nightly schedule** on `main` (UTC 07:23, no-op when
`main` had no commit in the last 24 h) force **every** suite. A change to `ci.yml` runs every job;
a change to a reusable workflow runs only the job that calls it. Build suites skip Markdown-only
changes under their trees (#1838) because those checks do not read Markdown, except `cli-python`,
whose install reads `README.md`; `product-docs/**` stays the docs gate.

**Heavy jobs skip the post-merge push.** `ha-smoke`, `connectors`, `ezkey-pam`, `mobile-ios` and the mobile
`android-16kb-alignment` job run on pull requests (where they gate the change) and nightly, but not
on the push to `main` that follows a merge, which would repeat the PR run. `maven-docker-cache` is
not one of them: it runs on that push so the Docker family is saved without waiting for the nightly
run (#1829). The ruleset does not
require branches to be up to date, so a merge of a stale PR is caught by the nightly run at the
latest. Rationale: proportionality review 2026-11-02 (~300 CI runs per week).

The final job **`ci-gate`**
(`if: always()`) fails if any needed job failed or was cancelled, and **passes when those jobs
were skipped**. That is the single check **required** on `main` via repository ruleset
**Basic protection** (context `ci-gate` only; verified 2026-10-14). Do not require path-filtered
job names alone — that leaves docs-only PRs stuck on "Expected — waiting". Evaluator-facing
inventory and improvement plan:
[`engineering/ci-cd-best-practices-plan.md`](engineering/ci-cd-best-practices-plan.md).

| Job | When it runs | What it checks |
|-----|--------------|----------------|
| `changes` | Always | Path filter outputs (one per suite, plus `workflows` = `ci.yml` and `heavy` = not a push); all forced on `workflow_dispatch` and nightly |
| `admin-ui` | `ezkey-admin-ui/**`, `specs/**` (except `*.md`), or a `ci.yml` change | `cmp` of `specs/admin-api/openapi-spec.json` vs `ezkey-admin-ui/openapi-spec.json`; Node from root `.nvmrc` (24 LTS); `npm ci`; `generate:api`; `tsc -b`; lint; Vitest; `vite build`; no-demo assert on `dist/` |
| `admin-ui-walks` | Same path filter as `admin-ui` | Playwright walks of the built bundle against a mocked Admin API, EN and FR, no retry (`npm run test:walk`, no stack). The HTML report of a failed run is an artifact |
| `backend` | Java reactor paths / root `pom.xml` / `scripts/build.sh` / `.mvn/**` / `docker/**` (except `*.md`) or workflows | JDK 25; install `checkstyle-config`; `spotless:check`; Checkstyle; full-reactor `install -DskipTests` (so `ezkey-tests` **compiles**); `test -pl '!ezkey-tests'` (H2 unit tests plus the Testcontainers real-Postgres classes, since the runner has Docker; **does not run** the Docker `ezkey-tests` suite) |
| `ha-smoke` | Same path filter as `backend` (or `ci.yml`); PRs and nightly only | Live HA clean-start + HTTP probes through each HAProxy LB (and crypto management); expect documented status codes, never 503 (#905). On failure it prints the state and logs of unhealthy or restarted containers before teardown (#1259). Script: `scripts/ci-ha-lb-smoke.sh` |
| `connectors` | `ezkey-connectors/**` (except `*.md`), the Admin API delivery port, its functional tests and `scripts/ci-connector-scenarios.sh` (or `ci.yml`); PRs and nightly only | Mock connector unit tests, then the Docker delivery scenarios and the log canary (#1206) |
| `mobile` | `ezkey_mobile/**` (except `*.md`), its reusable workflow, the local action `.github/actions/android-ndk/`, or `ci.yml` | Calls reusable [`.github/workflows/ezkey-mobile-unit-tests.yml`](../.github/workflows/ezkey-mobile-unit-tests.yml): Yarn validate, Android JVM unit tests, **16 KB APK alignment** (PRs and nightly only). Both Android jobs take the NDK pinned in `android/build.gradle` from the runner image when it is there, else from the Actions cache, else install it with sdkmanager and a bounded retry; only a `main` run saves it ([`android-ndk`](../.github/actions/android-ndk/action.yml), #1403, #1874). Gradle User Home comes from `setup-gradle` with the `basic` provider: written on the default branch only, read by pull requests (no cleanup, no restore keys, #1874) |
| `mobile-ios` | iOS native surface (`ezkey_mobile/ios/**`, `package.json`, `yarn.lock`, `Gemfile*`, `scripts/ios-*.sh`), its reusable workflow, or `ci.yml`; PRs and nightly only | Calls reusable [`.github/workflows/ezkey-mobile-ios.yml`](../.github/workflows/ezkey-mobile-ios.yml) on `macos-26`: `yarn ios:lint` (swift-format + SwiftLint, strict), `pod install`, `yarn ios:test` (simulator build + XCTest) |
| `dart-sdk` | `ezkey_dart/**` (except `*.md`) or workflows | Experimental Dart SDK offline gate in a pinned `dart` image: `ezkey_dart/scripts/test.sh` (format check, `analyze --fatal-infos`, unit tests). The live-stack suite `ezkey_dart/scripts/e2e.sh` stays local ([`ezkey_dart/README.md`](../ezkey_dart/README.md) §6) |
| `product-docs` | `product-docs/**` or `ci.yml` | Methodology site: Node from root `.nvmrc`; `npm ci` and `npm run build` in `product-docs/site`, which runs the publication boundary audit. Added because the build broke silently for two weeks (#1402) |
| `ci-gate` | Always | Aggregate pass/fail for the jobs above. A `cache_proof` value other than `off` fails this gate, so a proof dispatch cannot satisfy the release check (#1829) |

**Testcontainers is the unit-level real-Postgres tier** (decision #1446, 2026-11-25). A test that
must prove behaviour H2 cannot reproduce (CAS and row locks, Flyway migrations, concurrency,
`REQUIRES_NEW` and after-commit transactions, partitions) goes in a `*PostgresTest` class in the
owning module (`ezkey-core`, `ezkey-core-security`), annotated
`@Testcontainers(disabledWithoutDocker = true)`. Wider flows against the running services stay in
`ezkey-tests` (Docker stack). Reason: narrow proofs stay next to the code and run in every
`backend` job, without a stack. **Accepted:** without a Docker daemon these classes are skipped
silently and `./scripts/build.sh` stays green; CI runners have Docker, so `ci-gate` always runs
them. Locally, start Docker before relying on a green build for a change those tests cover. This
supersedes the "no Testcontainers" line of `I-2026-07-18` (kept as written).

**Offline runner Maven (#1874, D4 and D5).** CI and the Dependabot license reader use
`scripts/ci-maven-settings.xml` for backend and Docker warm commands. Its single `*` mirror
keeps the ID `central` and URL `https://repo.maven.apache.org/maven2`. Before reuse and before
save, every `_remote.repositories` file must contain records and every record must name
`central` or `central-8fac3ebd6edbaca3c794783fa38088af0aa128e7`. The suffix is the SHA-1
of that exact URL, observed in both archives. This checks origin labels, not artifact integrity.

An exact match runs Maven with `-o`. The Docker warm also disables container networking.
The connectors job tracks backend and Docker hits separately. Misses and prefix restores can
resolve online through the mirror. Jenkins keeps its own settings and key. Release reads the
shared backend key and retains its existing online checks, including CycloneDX. The image
builds themselves are outside this runner policy.

**Runner Maven repository (#1829).** The `backend` job is the only writer. The key is
`maven-backend-<os>-v1-mvn<version>-jdk<major>-<hash>`. The name is the runner repository; the final plan's
`maven-host-` name covered this family and the Docker family while they were one change.
The hash covers the CI settings and every `pom.xml` except under `ezkey-jenkins` (that lab uses JDK 21 and its
own container) and `scripts/lib/fixtures/` (cookie-name samples, not dependencies, and outside
the backend path filter, so hashing them would rotate the key on a push that does not save).
The key is computed once in `scripts/ci-maven-cache.sh` before resolution, and the save reuses
that value. Readers restore the same path (`/home/runner/.m2/repository`) and the same key, and
fall back to `maven-backend-<os>-v1-`: `licenses-drift`, Dependabot's `generate` job, the
`connectors` host tests, and the tag build in `release.yml`. They do not save. `setup-java`'s
`cache: maven` is not set on these jobs, so a pull request cannot publish a cache from a
post-step either. The privileged Dependabot `push` job stays Maven-free. Dependabot's dispatch
of `ci.yml` does not pass `cache_proof`, so that run stays `off`.

A save runs only after a successful `backend` job on trusted `main` (`push`, the nightly
schedule, or a manual dispatch with `cache_proof` left `off`) and only on an exact miss. Before
that save, the job reuses the installed reactor for `mvn -Plicenses -DskipTests generate-resources`,
then removes `org/ezkey` and failed-transfer markers (`*.lastUpdated`, `*.part`) and keeps Maven
provenance (`_remote.repositories`). A failed check or a failed fill skips the save. The
checked-out SHA must still be the tip of `main` (a re-run of an old run never saves an old
generation); if the tip cannot be read, the gate fails closed and one dispatch on `main` refills (#1874). Pull
requests, Dependabot, and any `cache_proof` value other than `off` never save. `ci-gate` fails
whenever `cache_proof` is not `off` (it is empty on push, pull request and schedule). Proof
dispatches run backend only, skipped jobs would otherwise count as success, and that hollow
green would satisfy `release.yml`. Resolver retries stay at Maven's default. Failures stay
blocking. The `cache_proof=restore` check also runs offline on a fallback. Its connector step runs `ShedLockTestHelperMappingTest`, a stack-free
stand-in. The real connector host tests stay in the `connectors` job.

On `main`, a miss restores by the `maven-backend-<os>-v1-` prefix and then saves the exact key,
so each generation is the previous archive plus the new files. Nothing deletes the old files
before a `v1` to `v2` bump. The prepare step prints the archive size in bytes. Confirm the first
save is at most 1.2 GiB (1288490188 bytes). Above that, bump `v1` to `v2` in the prefix. The
`EVIDENCE kind=save save=saved` line means the `actions/cache/save` step's outcome was success.
That action can exit 0 when the reservation is refused and then does not print `Cache saved
with key`. The archive is real only when the job log contains that line.

A POM-changing `main` run that is cancelled before the save leaves the new key unfilled. The
nightly run does nothing when `main` had no commit in the last 24 hours. Recovery is a manual
dispatch of `ci.yml` on `main` with `cache_proof` left `off`: every suite runs, and an exact
miss saves.

**Recover from an incomplete exact hit.** CI fails without online retry. Bump the affected
family's `vN` prefix in `scripts/ci-maven-cache.sh` (for example, `v1` to `v2`), merge the fix,
then dispatch CI on `main` without inputs. Verify the save and the next exact restore.
Maven version and JDK major come from runner `mvn -B -v` or the pinned Docker build image.
A toolchain change causes an exact miss and permits an online prefix restore.

**Cache budget.** The repository limit is 10 GiB. Warn at 80 percent. Act at 90 percent, or when
free space is below one measured runner-plus-Docker pair (about 1.1 GiB): do not add proof
caches, and do not delete entries by hand. Superseded `setup-java-*-maven-*` and `docker-maven-*`
entries are left to expire after 7 days unused, or to go first under GitHub's least-recently-used
eviction. The Docker and Jenkins families each add one entry (`maven-docker-`,
`maven-jenkins-`), and only on `main`. A pull request does not save them. When free space is
below the archive being saved, the main save still proceeds and GitHub
evicts the least recently used entries rather than refusing the save. Gradle's share of the budget
is out of scope. `maven-dependency-submission.yml` keeps
its own small setup-java key and is not a fallback for this repository.

**Proof.** The `workflow_dispatch` input `cache_proof` is permanent: `off` (every suite; on
`main`, the recovery save; the only value that can leave `ci-gate` green), `cold` (skip the
restore), `restore` (exact or fallback, the restored tree has no `org/ezkey`, `*.lastUpdated`
or `*.part`, then the offline checks), `format-fail` (a genuine Spotless defect; the job must
go red), `docker` (connector images with `--network=none`, no save). Any value other than
`off` fails `ci-gate`. `'off'` stays quoted: unquoted, YAML 1.1 reads it as `false` and a
no-input dispatch fails `ci-gate`; `changes` rejects any value outside the list (#1829).
`release.yml` has `cache_proof` as a boolean. Checked, it builds the four JARs and their
CycloneDX SBOMs and uploads workflow artifacts. It does not draft or publish a release. The
build job allows 45 minutes so a cold resolution plus the resolver's own retry waits can finish.
Participating Maven steps omit `-ntp` and set `show-download-progress: true` on `setup-java`,
because that action otherwise exports `MAVEN_ARGS=-ntp` and the transfer lines disappear. Each
step prints an `EVIDENCE` line: requested key, matched key, exact, fallback or miss, save or
skip, bytes, elapsed time, JAR and POM additions. `downloading`, `downloaded` and the `*_get`
counters are Central lines only (`central_only=` names them); `downloading_other` counts
downloads from any other repository id, such as the Jenkins lab's `repo.jenkins-ci.org`.
`could_not_transfer` is any host,
which is where jvnet, flyway and MavenFeed show up. Retries and 429s are counted from the log
wording, any host. `requests` counts Maven request lines across repositories once per line
(GET, HEAD, download starts and prefix loads including transfer failures). `job_requests`
accumulates them across wrapped steps. The connector log interleaves host tests and BuildKit.
Its numbered BuildKit lines count separately as `image_requests`. A successful request can escape
logging when Maven emits no transfer line. Offline enforcement comes from Maven's offline mode.
Any request line or 429 on an offline exact hit fails the step.

**Docker image builds in CI reuse a main-written Maven repository.** Central sometimes throttles
GitHub runner IPs with HTTP 429: on 2026-11-23 the first request (the Spring Boot BOM) failed
`ha-smoke` on a nightly `main` run and twice on #1458. A seed built only from the `backend` job
was not enough. Since `maven-dependency-plugin` 3.11.0, `go-offline` also fetches the plugins
declared only in `pluginManagement` (clean, deploy, site, spotbugs, pmd, rewrite), and `clean
package` needs the clean plugin. On 2026-12-11 (run 48886745935) an older fallback did not hold
them; the image build fetched them from Central, got HTTP 429, and its tolerant `go-offline`
(`|| true`) hid the first failure until `clean package` failed inside a parallel image build.

**One writer for the Docker family (#1829, PR 2).** The key is
`maven-docker-<os>-v1-mvn<version>-jdk<major>-<hash of the CI settings, POMs, docker/Dockerfile, both connector Dockerfiles and the warm script>`.
`maven-docker-cache` restores it and, after a green warm on trusted `main` and an exact miss,
saves that same key. The save step requires `success()`. Pull requests, readers and every
`cache_proof` value never save. `ha-smoke` and `connectors` restore the key, warm the repository, and
seed BuildKit. They do not save, so a pull request no longer keeps its own `docker-maven-` copy.
The two readers run independently because exact warms are offline (#1874).
Both readers can miss on a POM change. Online fallback resolves the delta and retains 429 retries.
Old `docker-maven-*` keys are not restored; they age out after 7 days unused or go first when a
main save needs the room. The path is `/home/runner/maven-docker/repository` for every restore
and for the save. The runner family stays on `/home/runner/.m2/repository`.

**One writer for the Jenkins family (#1874).** The key is
`maven-jenkins-<os>-v1-<hash of every pom.xml, ezkey-jenkins included, the lab maven-settings.xml, the standalone SDK POM, Dockerfile.plugin-build and ci-plugin-test.sh>`.
The `ezkey-jenkins` job restores it at `/home/runner/maven-jenkins/repository`, mounts that
directory as the container's `/root/.m2/repository` (`EZKEY_JENKINS_M2_REPO`), and is its own
writer: after green tests on trusted `main` and an exact miss, it saves the same key. Pull
requests restore only. Locally, `ci-plugin-test.sh` keeps the named volume `ezkey-jenkins-m2`.

Docker Hub pulls on the runner are fixed by the local action
[`docker-hub-mirror`](../.github/actions/docker-hub-mirror/action.yml), the first step after
checkout of every job that pulls an image (`backend`, `maven-docker-cache`, `ha-smoke`,
`ezkey-pam`, `lightsail`, `dart-sdk`, `ezkey-jenkins`, `connectors`). Why (#1874): on 2026-12-16
the hosted runner carried Docker Hub credentials that Docker Hub rejected (`unauthorized`, then
`toomanyrequests: too many failed login attempts`), which turned those jobs red on `main` and
on pull requests. The action runs `docker logout` (pulls become anonymous) and sends pulls
through `mirror.gcr.io`, which serves Docker Hub images without credentials. No Docker Hub
account or secret is involved. Fail-open: the daemon falls back to Docker Hub for an image the
mirror lacks, and a failed daemon change is rolled back. Digest pins are verified by the daemon;
a tag-only reference can be served stale by the mirror.

`scripts/ci-warm-docker-maven-repo.sh` runs in the Dockerfile's Maven image, without `-ntp`. It
resolves the `-pl` list from `docker/Dockerfile` (the go-offline and package lists must agree)
and the mock and SMTP modules the connector Dockerfiles build with `-f`. Maven Resolver retries
an HTTP 429 before the build fails. The default is three further attempts, for 429 and 503.
The first wait is 5 seconds and grows with each attempt, capped at 5 minutes, and a
`Retry-After` header is used when Central sends one. Maven 3.10 (the image warm) reads
`aether.transport.http.retryHandler.*`. Maven 3.9 (the Jenkins image) reads
`aether.connector.http.retryHandler.*`. When those attempts are spent, the invocation fails.
The resolver's default waits are about half a minute, which did not outlast a sustained
throttle. The warm script and the Jenkins build then retry that whole invocation up to three
more times, with a pause, and do not retry a different failure. Jenkins runs independently with its own cache (#1889).
On a miss the warm script then runs those packages offline and drops `org/ezkey`. The connector Dockerfiles mount the BuildKit cache
`id=maven-cache` read-only as `maven.repo.local.tail` and install the parent POM and
`checkstyle-config` into a stage-local repository. An empty tail is a normal local build: Maven
downloads. `scripts/ci-connector-offline-build.sh` pulls the base images, then builds both
connector images with `--network=none` and a cache-bust argument so the Maven `RUN` executes.
The proof counts the timed `cachebust` stdout lines (`#18 0.043 cachebust <bust>`). It does
not count the `RUN` header BuildKit prints for a `CACHED` step: four headers alone used to
satisfy the threshold of 4. `connectors` runs that proof. `cache_proof=docker` runs it on the
writer and does not save.

The reactor Dockerfile's `go-offline` stays tolerant (`|| true`, #939) for local and cloud builds.
Never pass `--no-cache` to these builds: it also discards BuildKit cache mounts.
`maven-dependency-submission.yml` keeps its own setup-java key and is not a reader or a writer of
either family. Checkstyle's unpublished `org.ezkey:checkstyle-config` is installed from source in
the connector stage; it is not stored in the saved archive (#1576).
To check a run: `grep -E "EVIDENCE kind=|Cache restored from|Cache not found|Cache saved with key|seeded:"` in the job log.

**Admin API OpenAPI freshness (#698).** The `backend` job's unit tests include
`AdminOpenApiSpecDriftTest`: it boots the real `AdminApplication` (same controllers, exception
handlers, OpenAPI customizers and `config/application.properties` as the live service) on a
Flyway-migrated Testcontainers PostgreSQL, reads `/api-docs`, and fails when
`specs/admin-api/openapi-spec.json` no longer matches. The next step fails closed if the test did not
run (it skips without Docker) and compares the committed file byte for byte after `jq .`. The
`admin-ui` job keeps checking that `ezkey-admin-ui/openapi-spec.json` equals `specs/admin-api/`. Fix a
failure with `./scripts/update-specs.sh --admin-from-build` (Maven and Docker, no stack) and commit the
refreshed files. The Auth API and Integration API specs are not checked this way yet: they still
refresh from a live stack.

**Not in PR CI:** device-backed Admin UI browser tests (need a live Docker stack + Demo Device),
running the full `ezkey-tests` functional suite, doctor-curated / java-doctor / pentest hygiene
passes, and any tag-triggered Maven Central release (not implemented). The `ha-smoke` job is the
exception that **does** start a Docker stack on PRs that touch backend/docker paths.

**Maven dependency graph (not a PR check):** workflow
[`.github/workflows/maven-dependency-submission.yml`](../.github/workflows/maven-dependency-submission.yml)
submits the full (transitive) Maven graph to GitHub Insights. It triggers only on push to `main`
that touches `pom.xml` / `**/pom.xml` / `.mvn/**` / `checkstyle-config/**` / the workflow file
itself, daily (a Dependabot fast-lane merge triggers no push workflow), or via `workflow_dispatch`. It uses **JDK 25** and installs the unpublished
`checkstyle-config` reactor module first — the same bootstrap as the `backend` job — so
resolution succeeds. It is **not** part of `ci-gate`.

**Release (not a PR check):** workflow
[`.github/workflows/release.yml`](../.github/workflows/release.yml) runs on a pushed `v*` tag. It
refuses a lightweight tag, a tag off `main`, a tag that differs from the POM `<revision>`, a commit
without a green `ci-gate`, a CHANGELOG section without Security fixes, and a `THIRD-PARTY.txt` with stale versions. Then it builds the four
backend JARs and their CycloneDX SBOMs from the tag, writes `SHA256SUMS`, attests every file (SLSA
build provenance, #1220) and opens a draft pre-release. The build restores the runner Maven
repository and does not save it (#1829); a miss still builds. Manual `cache_proof` builds those
JARs and SBOMs from the selected ref and uploads workflow artifacts. It does not draft or publish
a release. The build job has `contents: read` and
`checks: read`; only the draft job, which runs no build code and does not run for `cache_proof`,
has `contents: write`, `id-token: write` and `attestations: write`. After it, the `images` job
(`packages: write`) builds and pushes the five GHCR images, and `images-attest` (`id-token: write`,
`attestations: write`, `packages: write`, no build code) attests and verifies each digest (#1853). Runbook:
[`RELEASING.md`](../RELEASING.md) (#1211).

**Vulnerability recheck (not a PR check):** workflow
[`.github/workflows/vuln-recheck.yml`](../.github/workflows/vuln-recheck.yml) runs weekdays at
17:14 UTC and on `workflow_dispatch`. It is **not** part of `ci-gate`. Polling npm, Maven
Central and RubyGems, and checking `next_recheck` dates, needs no secret. Comparing open
Dependabot alerts with the register, and classifying the GHSAs Scorecard cites, run only when
the repository secret `VULN_RECHECK_TOKEN` is set (fine-grained, Dependabot alerts: read).
`GITHUB_TOKEN` cannot read those alerts. The job permission is `contents: read`. A positive
`BLOCKING GHSA` count is informational. The job fails when another finding is actionable.

Keep the repository **Dependency graph** setting **enabled**. When it is off, this workflow
fails with `HttpError: The Dependency graph is disabled for this repository` (runs 38298454193
and 38447903477, Oct 2026). GitHub’s **Automatic dependency submission** is a separate
repo-wide toggle (not per ecosystem / “for Maven”): Settings → Advanced Security (section
**Security and quality**) → Dependency graph → Automatic dependency submission (`Enabled` /
`Enabled for labeled runners` / `Disabled`). Keep Automatic dependency submission
**Disabled** (2026-10-08) because
[`.github/workflows/maven-dependency-submission.yml`](../.github/workflows/maven-dependency-submission.yml)
feeds the graph instead (cf. #722). The built-in submitter uses Java 21, never builds
`checkstyle-config`, and fails with “NOT allowed from central”. First dedicated-workflow run
was green; Spring Boot is visible under Insights → Dependency graph.

**Run the same checks locally:**

```bash
# Admin UI (from ezkey-admin-ui/; Node from root .nvmrc — 24 LTS)
cmp ../specs/admin-api/openapi-spec.json openapi-spec.json
npm ci && npm run generate:api && npx tsc -b && npm run lint && npm test && npx vite build
bash scripts/assert-no-demo-in-build.sh dist

# Backend (repo root; JDK 25) — CI uses spotless:check; local baseline applies then checks:
./scripts/build.sh
# Or CI-shaped: mvn -pl checkstyle-config install -DskipTests
#               && mvn spotless:check checkstyle:check
#               && mvn clean install -DskipTests
#               && mvn test -pl '!ezkey-tests'

# Mobile (from ezkey_mobile/)
yarn install --immutable && yarn validate:ci
# Android JVM + 16 KB gate: see ezkey_mobile/AGENTS.md and the mobile workflow
```

**Ruleset (maintainer):** keep required status check **`ci-gate`** only (plus non-check rules as
desired: deletion / non-fast-forward / pull request with 0 approvals already on). No other job names need to be required. Broader
ruleset / Settings backlog: [`engineering/ci-cd-best-practices-plan.md`](engineering/ci-cd-best-practices-plan.md).

**CodeQL (advanced setup):** workflow [`.github/workflows/codeql.yml`](../.github/workflows/codeql.yml)
with config [`.github/codeql/codeql-config.yml`](../.github/codeql/codeql-config.yml)
(`paths-ignore: ezkey-tests/**`). Local model pack
[`.github/codeql/extensions/ezkey-java-models/`](../.github/codeql/extensions/ezkey-java-models/)
(`ezkey/java-models`) declares `LogSanitizer.sanitizeForLog` as a `log-injection` barrier; advanced
setup does **not** auto-detect that directory — the java-kotlin analyze step loads it via
`CODEQL_ACTION_EXTRA_OPTIONS` (`--additional-packs` + `--extension-packs=ezkey/java-models`). Proven on
PR #805 (Actions run [`38488035924`](https://github.com/mgagp/ezkey/actions/runs/38488035924)
java-kotlin analyze: `run-queries` includes `--extension-packs=ezkey/java-models`). Five language
analyses uploaded on `main` at `f26cbe55`. Keep the repository CodeQL setting on **Advanced**
(default setup off).
Policy and SLAs: [`SECURITY_POSTURE.md`](SECURITY_POSTURE.md) § Code scanning policy. Triage notes:
[`../product-docs/global/hygiene/code-scanning/`](../product-docs/global/hygiene/code-scanning/).

### Code quality signals

What runs today, and what does not. Nothing here is a coverage or quality-score claim.

- **Coverage:** JaCoCo writes a report for each module during `mvn test`
  (`target/site/jacoco/`). No minimum is enforced, no repository-wide figure is computed, and no
  coverage percentage is claimed. A measured floor is still open (G18 in
  [`ci-cd-best-practices-plan.md`](engineering/ci-cd-best-practices-plan.md)).
- **Format and style, enforced by `ci-gate`:** Spotless and Checkstyle
  ([`checkstyle-config`](../checkstyle-config/)). Checkstyle sets no complexity limit.
- **Static analysis:** CodeQL on every pull request (above). SpotBugs, PMD and Semgrep run in the
  punctual [`java-doctor-curated`](../.claude/skills/java-doctor-curated/SKILL.md) lane, where PMD
  reports complexity findings. No duplication check runs.
- **SonarQube:** a local hygiene lane on the maintainer's Mac, not CI
  ([`sonarqube/README.md`](../product-docs/global/hygiene/sonarqube/README.md)).

### MapStruct compile warnings
MapStruct runs as a javac annotation processor. Several API mappers use
`unmappedTargetPolicy = ReportingPolicy.WARN`, so unmapped target properties produce **compiler
warnings** during `mvn compile` (for example: `Unmapped target property: "fieldName"`).

**Team convention:**
- Run a **full reactor** compile from the repository root when checking for these warnings (for
  example `mvn clean compile`), then scan the log for `Unmapped target` / `Unmapped source`.
- For each warning, confirm whether the gap is **intentional** (field filled elsewhere: controller
  security context, service layer, JPA callbacks). If intentional, add an explicit
  `@Mapping(target = "...", ignore = true)` on the mapping method and document why in Javadoc.
  If not intentional, add a real mapping or fix the model.
- **`ReportingPolicy.ERROR`** is optional hardening for a mapper once all intentional gaps are
  explicit; until then, **WARN** keeps the build green while still surfacing new omissions.

### Performance Monitoring
- **Response Times**: API response time monitoring
- **Memory Usage**: Memory consumption tracking
- **Database Performance**: Query performance analysis
- **Error Rates**: Error rate monitoring and alerting

### Security Validation
- **Dependency Scanning**: Third-party vulnerability scanning
- **Code Analysis**: Static code analysis for security issues
- **Penetration Testing**: Regular security testing
- **Compliance**: Security compliance validation

---

## 📖 Related Documentation

- **[Architecture & Security](ARCHITECTURE.md)** - System architecture and security design
- **[API Endpoints](ENDPOINT.md)** - Complete API documentation
- **[Cryptographic Implementation](CRYPTO.md)** - Detailed crypto specifications
- **[Main Project README](../README.md)** - Project overview and quick start
- **[Monitoring Setup](monitoring/README.md)** - Production monitoring guide
- **[Documentation Guidelines](../.github/DOCUMENTATION_GUIDELINES.md)** - Language and formatting conventions

---

*This document consolidates the OpenAPI documentation strategy and comprehensive testing approach for the Ezkey project. It serves as the definitive guide for development practices and quality assurance.*
