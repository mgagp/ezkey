# Ezkey — agent guide (repo-wide)

Module conventions live in each module's `AGENTS.md`. Keep this guide under about 200 lines
([agent-surface](product-docs/global/hygiene/agent-surface/README.md)).

## Mission and compass

Ezkey is an open-source **cryptographic MFA platform**: backend-first, its own protocol (not FIDO2,
not WebAuthn), self-hosted, with a mobile app as the secure device. It is the middle path for SMEs:
for their own applications, aim higher than TOTP (today's common baseline, not a foil), deliberately
below the ceremony of passkeys. The adopter keeps its keys and records (data sovereignty). It is a
lab project, solo and AI-first, requested by no one but done seriously. A **public alpha** community
instance runs (lab · discreet · alpha ≠ production · no SLA).

Two files hold the foundations: [`product-intent.md`](product-docs/global/product-intent.md) (what
Ezkey is, for whom, what it refuses to be) and
[`design-principles.md`](product-docs/global/design-principles.md) (how a trade-off is settled,
cited here as §N). This page only indexes them. **Open the named section before you decide:**

| You are about to… | Read first |
|---|---|
| Scope a feature, position Ezkey, write public copy | Intent: [Nature and Ambition](product-docs/global/product-intent.md#nature-and-ambition), [Scale and positioning](product-docs/global/product-intent.md#scale-and-positioning-compass), [Non-Goals](product-docs/global/product-intent.md#non-goals-and-boundaries) |
| Add an option, an abstraction, a dependency, a compatibility path | §1, §2, §7, §14, §15 |
| Touch the protocol, cryptography, a trust boundary, a failure mode | Intent: [Security and Trust Model](product-docs/global/product-intent.md#security-and-trust-model); §3, §4, §12, §17, §18 |
| Change a screen, a message, a flow, an entry mode | §10, §18, §19, §21; [`ui.md`](.claude/rules/ui.md) (platform UI practice); [`operator-alignment-guide.md`](product-docs/global/operator-alignment-guide.md) |
| Change entity states or irreversible actions | §11 |
| Call a third-party service | §16 |

When two choices are defensible, name in the PR the principle that settled it; if principles conflict,
[this order](product-docs/global/design-principles.md#when-two-principles-conflict) decides. A change that bends
a principle or the intent stops there: it is Marc's decision (ADR).

What most often goes wrong without them:

- **Strict and modern wins over legacy reach** (TLS 1.3 only, HTTPS-only); it is deliberate, not a
  gap (§12). **No compatibility path for the past** while no adopter runs in production: a change
  removes what it replaces in the same PR (§2; installed mobile apps are an exception, ADR-0023).
- **About 80% of the value for 20% of the complexity** (§1). Defer scale sophistication until real
  use earns it, never security (§14). A bounded, low-risk topic gets a short path (§15).
- **Ezkey is never the adopter's core business:** every human surface lets a person decide in about
  3 seconds. Admin UI is sober: **Global Admin** = IT, instance-level; **Tenant Admin** =
  business-oriented. Prefer widely recognised practice from comparable products.
- **Judge a gap on the whole interaction** (integrating app, mobile app, Admin UI, APIs): who
  initiates, where that person is looking, what an attacker does at the same moment (§18). A feature
  without a written use case is not added to the protocol (§14).
- **A new entry mode re-challenges what exists:** keep / adapt / hide pass on the touched path
  (timeouts, errors, rate limits, logging), and every reference client carries the flow or the gap
  is named (§19).
- **Name fail-open vs fail-closed** at a critical boundary (§17).

**Autonomy within a frame (§20).** Read the compass and check the current issue and PR against it.
For a takeover, multi-step slice or issue-only task, agree four lines with Marc before editing:
**objective**, **quality criteria**, **done** (Marc authorizes merge), **constraints** (scope,
contract, worktree). Use the issue or existing PR and reuse an agreed frame.
Inside the frame, name decisions and their rules in the PR. Stop for security gaps beyond accepted
risks, a lock change, a stronger public claim or a new dependency or contract outside the frame.
Marc owns merges, TestFlight and Play uploads and ezkey.online deploys. Leave one follow-up issue
for remaining work. See [Autonomy within a frame](product-docs/methodology/README.md#autonomy-within-a-frame).

## Rules

- **The repo is the memory.** A decision that changes behaviour, a contract, a constraint or how we
  work lands in its owning doc in the same PR: one line + reason + issue #. Chat-only is unrecorded.
- **No drift:** a PR that changes a behaviour updates or deletes every document that describes it:
  grep the old name or string before opening the PR and record the grep in the PR. One owner per
  fact; the others link to it (#1693).
- **English is the repo language:** issues, PRs, commits, code, comments, docs and methodology are
  written in English, even when the maintainer dictates in French; existing French stays as is.
  Scope and exceptions: [`.github/DOCUMENTATION_GUIDELINES.md`](.github/DOCUMENTATION_GUIDELINES.md).
- **Code goes through PRs.** Local test hosts build and test only. Merging is Marc's explicit go,
  never green CI alone. Merge bar and standing exceptions:
  [lanes](product-docs/global/hygiene/dependabot/README.md#merge-lanes), [agent-authored](product-docs/global/hygiene/dependabot/README.md#agent-authored-lane) (inactive until workflow wiring lands, #2042).
- **Controller change = contract change** until proven otherwise: review request and response
  shape, status codes, validation, error semantics, examples and operator workflow, and name the
  impacted `bruno/` folders up front. On the Auth API ↔ mobile protocol (signed strings and QR formats
  included), also answer: which flow in the distributed apps of each supported generation still works against
  this server, and what proves it? Classes and method:
  [`MOBILE_PROTOCOL_TRANSITIONS.md`](docs/MOBILE_PROTOCOL_TRANSITIONS.md). Generated OpenAPI (`specs/**` and dispatched copies such as
  `ezkey-admin-ui/openapi-spec.json`) is never edited by hand.
- **Lifecycle work** (entity relationships, eligibility, parent-chain blocking, reversible vs
  irreversible actions, admin identity vs admin MFA): read
  [`docs/LIFECYCLE_GOVERNANCE.md`](docs/LIFECYCLE_GOVERNANCE.md) before proposing a design. Changes
  to admin lifecycle or activation paths extend `bruno/` (and the Admin UI flow) in the same change.
- **Logging:** a caller-controlled value goes through `org.ezkey.util.LogSanitizer.sanitizeForLog`;
  secrets are never logged at any level; prove it on runtime output (log-capture test).
- **Database errors:** an expected race is settled in SQL (`ON CONFLICT`), a refusal is a business
  exception, the rest goes to the global handlers; never keep using a transaction after catching a
  `DataAccessException`. Apply to new code and to each newly observed case, no sweep
  ([ADR-0020](product-docs/global/architecture-decisions.md#adr-0020--database-errors-reach-the-api-through-three-paths-not-a-code-table), #1267).
- **Configuration:** a new or changed `@ConfigurationProperties` updates the module's
  `CONFIGURATION.md` (and [`docs/configuration/README.md`](docs/configuration/README.md) for a new
  prefix).
- **New idea or design:** Plan mode first, then [`product-docs/methodology/README.md`](product-docs/methodology/README.md).
  Classify **hygiene vs program** before creating `I-*` / `TB-*`. P0/P1 visions and G1 briefs get a
  `critical-review` (different model family) before the gate, and every brief maps each vision lock
  to a section or an explicit deferral.
- **Terminology:** *phase* only for the methodology workflow; *milestone* for product progress.
- **Functions, not personas:** issues, PRs and docs name the check (engineering review, security
  review, interface gate, scripted walk, product decision…); a Grokbot alias goes in parentheses
  only where that bot must act. Table and rule: [`team-roles.md`](product-docs/global/team-roles.md).
- **Dictation:** the maintainer dictates; read phonetic near-misses as project terms (Kadi /
  Caddie → Caddy, iziki / easy key → Ezkey, Light sail → Lightsail, Wisp → Wispr).

## Done means

- The work is on a branch with a PR: complete description, related docs updated in the same PR.
- `ci-gate` green (CodeQL included), no new code-scanning alert, no unresolved review thread.
- API surface changed (controller, DTO, validation, status codes): the `bruno/` requests and the
  generated specs describe the same behaviour. If the stack cannot run, say the refresh is pending.

## Evidence

Run the relevant checks. Report commands, results and reasons for any skipped checks.

| Touched | Check | Detail |
|---|---|---|
| Java | `./scripts/build.sh` (full reactor, Checkstyle included; never bypass) | [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md) |
| API contract | clean-start → `./scripts/update-specs.sh` (Admin API alone: `--admin-from-build`, no stack) → `npm run generate:api`; Bruno smoke | `.cursor/rules/openapi-specs.mdc`, [`bruno/README.md`](bruno/README.md) |
| Admin UI | `npm run lint && npm test && npm run build`; Playwright when a workflow, confirmation path or Demo Device flow changes (state the judgment either way) | [`AGENT_UI_VALIDATION.md`](docs/testing/AGENT_UI_VALIDATION.md) |
| URL or configuration contract | walk it on the evaluator's stack: clean start, a public `.env`, the container's view of the network (not only the host) | [`ezkey-demo-device/CONFIGURATION.md`](ezkey-demo-device/CONFIGURATION.md) |
| Mobile | `yarn lint && yarn typecheck && yarn test` | [`ezkey_mobile/AGENTS.md`](ezkey_mobile/AGENTS.md) |
| Docs only | relative links resolve | — |

A workflow change a human should try gets a short manual test summary (clean-start baseline, empty
database, Admin UI demo-mode presets; a few steps and expected results).

## Where to read (load on demand)

No ritual reads at session start: not the full `docs/ENDPOINT.md`, not `PRD.md` (a stub), not
`docs/PROJECT_POSITIONING.md`. Read product framing when identity or scope matters, then only the
sections the work needs.

| Need | Read |
|------|------|
| Delegating to Codex Cloud or running there | [Codex Cloud](docs/DEVELOPMENT.md#codex-cloud) covers task scope, Maven setup and handoff. |
| First build on a new workstation | [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md) § *First clone on a new workstation*; `./scripts/build.sh` (`--diagnose-only` if JDK/Maven look wrong) |
| Rootbeer permissions and Clean Start | [Rootbeer preflight](docs/DEVELOPMENT.md#rootbeer-preflight). From `ezkey-tests/`, run `./clean-start.sh` or `./clean-start.sh --ha` for HA. Clean Start removes the test volumes. |
| Node.js / Yarn | [`.nvmrc`](.nvmrc) (24). nvm-windows ignores it: `nvm install 24`, `nvm use 24`, `corepack enable` |
| CI and the required check | [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md) § Continuous Integration (`ci-gate`) |
| What to implement next | [`V-2026-09-26-public-alpha-posture-closeout.md`](product-docs/global/vision/V-2026-09-26-public-alpha-posture-closeout.md), [`backlog/index.md`](product-docs/global/backlog/index.md), P1/P2/P3 tiers in [`issue-priority.md`](product-docs/global/backlog/issue-priority.md) |
| Protocol crypto (Auth API ↔ mobile / Demo Device) | [`CRYPTO.md`](docs/CRYPTO.md), [`ENROLLMENT_SIGNATURE_PAYLOAD.md`](docs/ENROLLMENT_SIGNATURE_PAYLOAD.md), [`AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`](docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md); the relevant section of [`ENDPOINT.md`](docs/ENDPOINT.md) |
| QR sign-in: routing, consent, revocation, evidence (#1892, #1906) | [`QR_SIGN_IN.md`](docs/QR_SIGN_IN.md) |
| Challenge-code direction, MFA fatigue | [`SECURITY_POSTURE.md`](docs/SECURITY_POSTURE.md) § Challenge-code direction (Decision #960) |
| At-rest encryption, Tink keysets | [`SECURITY_POSTURE.md`](docs/SECURITY_POSTURE.md), [`ezkey-core/CONFIGURATION.md`](ezkey-core/CONFIGURATION.md) § Encryption at Rest, ADR-0008 / ADR-0011 in [`architecture-decisions.md`](product-docs/global/architecture-decisions.md) |
| Honest claims, operational discipline | [`normative-posture.md`](product-docs/global/normative-posture.md), [`SECURITY_POSTURE.md`](docs/SECURITY_POSTURE.md) |
| Pull wire (`pending` / `respond`), canonical owner | [`ENDPOINT.md`](docs/ENDPOINT.md) § Retrieve pending request; signed strings: [`AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`](docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md) |
| Mobile flows, canonical owner | [`MOBILE_FUNCTIONAL_FLOWS.md`](ezkey_mobile/docs/MOBILE_FUNCTIONAL_FLOWS.md); states and guards: [`MOBILE_APP_STATE_MACHINE.md`](ezkey_mobile/docs/MOBILE_APP_STATE_MACHINE.md) |
| Enrollment bind session | [`MOBILE_APP_STATE_MACHINE.md`](ezkey_mobile/docs/MOBILE_APP_STATE_MACHINE.md) § *Product intent: one bind session* |
| Lifecycle, eligibility, multi-entity design | [`lifecycle-model.md`](product-docs/global/lifecycle-model.md), then [`LIFECYCLE_GOVERNANCE.md`](docs/LIFECYCLE_GOVERNANCE.md) |
| Admin UI list, record page, links between them | [`screens-and-wireflow.md`](product-docs/components/admin-ui/screens-and-wireflow.md) § Record anatomy |
| Android debug build or install (JDK 17, never the repo JDK 25) | [`ezkey_mobile/AGENTS.md`](ezkey_mobile/AGENTS.md) § *Android debug build*: `./scripts/build-install-debug-clean.sh` |
| Android Play release build / internal upload | [`MOBILE_PLAY_PUBLISHING.md`](ezkey_mobile/docs/MOBILE_PLAY_PUBLISHING.md) § *Release runbook*; signing [`MOBILE_RELEASE_SIGNING.md`](ezkey_mobile/docs/MOBILE_RELEASE_SIGNING.md) |
| Work inside a module | that module's `AGENTS.md` (Admin UI, Admin API, Core, Mobile, public site…) |
| Experimental PAM (host sshd lab, not containerised) | [`ezkey-pam/README.md`](ezkey-pam/README.md) |
| Dismissing or accepting a dependency vulnerability | [`dependabot/README.md`](product-docs/global/hygiene/dependabot/README.md) § *Check upstream before dismissing a vulnerability* |
| Answering reports (14-day promise) | [`report-intake/README.md`](product-docs/global/hygiene/report-intake/README.md) |
| Startup or HA, locks with transactions, removing an exposed field, test helpers, CI caches, CI that looks random | [`stabilization-lessons/README.md`](product-docs/global/hygiene/stabilization-lessons/README.md) |
| Public alpha label, what is deployed | [`VERSIONING_AND_DEPLOY_TRACEABILITY.md`](docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md), [`DEPLOYED.md`](docs/lightsail/community/DEPLOYED.md) |
| Community kept-DB upgrade window (cold-agent playbook) | [`UPGRADE-PLAYBOOK.md`](docs/lightsail/community/UPGRADE-PLAYBOOK.md), [`community-host.md`](docs/lightsail/community-host.md) § Window model, [`scripts/lightsail/window/`](scripts/lightsail/window/) |
| Community Host OS H1/H2/H3 (`host-os` keyword; a runbook, not a skill; rootbeer-local only) | [`host-os/README.md`](product-docs/global/hygiene/host-os/README.md) § H1 cold-start checklist; signal [`os-patch-check.sh`](scripts/lightsail/os-patch-check.sh); ledger [`DEPLOYED.md`](docs/lightsail/community/DEPLOYED.md) § Host OS (#909) |
| Test hosts, stack ports, ngrok | [`LOCAL_STACK_PORTS.md`](docs/LOCAL_STACK_PORTS.md) (Rootbeer runs one fixed-port stack; one ngrok session at a time) |
| Verification functions (reviews, walk, decisions) | [`team-roles.md`](product-docs/global/team-roles.md) |
| Publishing the methodology product | [`product-docs/GOVERNANCE.md`](product-docs/GOVERNANCE.md) § Methodology publication boundary |

## Skills (hygiene lanes and recurring procedures)

Project skills live in [`.claude/skills/`](.claude/skills/) (loaded by Claude Code and Cursor). The
operator starts a lane by saying its keyword or `/keyword`; read the skill before acting.
**Codex and other agents:** open `.claude/skills/<keyword>/SKILL.md` yourself, and read
[`java.md`](.claude/rules/java.md) before Java and [`ui.md`](.claude/rules/ui.md) before a screen.
Never use a copy under `.agents/` or `.codex/`: it may be stale. Lane skills are punctual curated
passes: **not** CI gates, **not** zero-warning campaigns, and no `I-*` / `TB-*` / GitHub issue per
finding. Before any code change they walk findings **one at a time** with the operator (HITL).
Hygiene index and cadence:
[`product-docs/global/hygiene/README.md`](product-docs/global/hygiene/README.md).

| Keyword | Use for |
|---|---|
| `doctor-curated` | Admin UI React lint / polish pass |
| `java-doctor-curated` | Java static analysis (SpotBugs, Semgrep, PMD) |
| `mobile-doctor-curated` | Ezkey Mobile static analysis |
| `pam-doctor-curated` | Experimental PAM C module (format, clang-tidy, cppcheck, sanitizers) |
| `dependabot-curated` | What Dependabot automation leaves: red or held PRs, alerts; platform majors via [`major-upgrades`](product-docs/global/hygiene/major-upgrades/README.md) |
| `security-pentest-curated` | Live local-stack DAST / OpenAPI fuzzing |
| `javamelody-curated` | Performance pass on JavaMelody counters after a known workload |
| `quality-gate` | On-demand full-suite and stack-health gate |
| `assessment-curated` | Mandate-driven white-box assessment → HITL → handoff |
| `document-hygiene-curated` | Legacy document canonicality / archive-vs-delete |
| `critical-review` | Read-only adversarial review by a different model family |
| `corpus-ablation` | Prune ephemeral scaffolds into canon |
| `monthly-digest` | Monthly activity digest for ezkey.org |

Opening a GitHub issue: use the [`github-issue`](.claude/skills/github-issue/SKILL.md) skill (five
mandatory label groups, verified after create). An unlabeled issue is incomplete.

## Platforms

- **Windows, PowerShell agent shell (Cursor):** follow `.cursor/rules/windows-agent-shell.mdc`
  (Git Bash launcher, `git-commit.sh` / `git-pr.sh` file-based flow, JDK 25 path). Never bare
  `bash` (it may resolve to WSL).
- **Git Bash, macOS, Linux:** run repo scripts directly; plain `git commit` with a HEREDOC and
  `gh pr create --body-file` work.
- **New scripts are Bash (`.sh`)**, on Windows too (Git Bash); PowerShell only when Bash cannot do it.
- **Parallel worktrees:** to keep local Maven artifacts apart, copy `.mvn/maven.config.example` to
  `.mvn/maven.config` (gitignored) and set a revision suffix such as `-Drevision=0.3.1-wt1`.
