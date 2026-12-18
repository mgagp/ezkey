# Contributing to Ezkey

Thank you for your interest in contributing. This document summarises how we work and the values that guide analysis and design decisions. For product intent, see **`product-docs/global/product-intent.md`** (root **PRD.md** is a stub). For a first clone on a new machine, see **README.md** § *Host Java reactor* and **`docs/DEVELOPMENT.md`** § *First clone on a new workstation*.

Everyone taking part in the project follows the [Code of Conduct](CODE_OF_CONDUCT.md) (Contributor
Covenant 2.1). Report a conduct issue privately to **info@ezkey.org**.

## Project values (analysis and design)

These values guide feature analysis, design, and implementation across the project:

- **Simplicity and pragmatism**: 80–20 rule — target ~80% of the value with ~20% of the complexity. Prefer the simplest solution that meets the need.
- **Admin UI**: Sober, pragmatic interface that makes the operator's and their team's life easier. Avoid clutter and unnecessary decoration.
- **Admin roles**: **Global Admin** = IT-style; manages core/instance-level concerns (e.g. encryption keys). **Tenant Admin** = business-oriented; manages end users, integrations, API keys. Design and copy must reflect this split.
- **Comparables and best practices**: For any analysis or design, consider comparable projects and admin UIs; adopt widely recognised best practices from those comparables.
- **Stack and ecosystem**: Stay within the existing stack; avoid new frameworks or libraries unless there is a strong justification. Prefer what developers expect and what is considered best practice for the stack.
- **Complexity**: **Essential complexity** (required for the feature) is acceptable. **Accidental complexity** (extra indirection, unnecessary abstraction) must be minimised to keep maintenance and evolution manageable.

## Where to read more

- **README.md** — Overview, Docker quick start, and host Java reactor entrypoint
- **docs/DEVELOPMENT.md** — First clone, JDK 25 / Maven baseline, Checkstyle bootstrap
- **product-docs/global/product-intent.md** — Product intent (canonical); root **PRD.md** is a stub
- **docs/ENDPOINT.md** — API endpoints and behaviour (section-scoped)
- **AGENTS.md** (root and per-module) — Cold-start compass and agent patterns
- **.claude/skills/** and **.claude/rules/** — Agent skills and scoped rules (shared by Claude Code and Cursor)

## Contribution workflow

Ezkey uses a lightweight methodology. Before writing code, position the work in the product corpus.

**1 — Capture and triage**  
New ideas or improvements start as a backlog idea (`I-*`) under `product-docs/global/backlog/ideas/`.
See `product-docs/methodology/README.md` — the whole method fits in that one document.

**2 — Open a GitHub issue**
Once the idea passes the "title that stands alone" test, open an issue on `mgagp/ezkey`. Apply **all**
appropriate labels (`lane:*`, `type:*`, `component:*`, `priority:*`, `status:*`) at create time via
`gh issue create --label ...`. See `.claude/skills/github-issue/SKILL.md` for the checklist and taxonomy,
and [`issue-priority.md`](product-docs/global/backlog/issue-priority.md) for the P1/P2/P3 tiers.

**3 — Branch from the issue**  
Create a branch using the convention:
```
feature/<issue-number>-<artifact-slug>
```
Example: `feature/152-i-2026-0027-mobile-ios`

**4 — Implement and validate**  
Follow the tracer bullet (`TB-*`) scope, then open a PR.

**5 — Open a pull request**  
PR title follows conventional commit format: `feat(component): short description (#NNN)`.  
PR body must include `Closes #NNN` and a traceability block linking to the I-* and TB-* artifacts.

On Windows agent shells (PowerShell), do **not** pass the PR title/body inline to `gh pr create`
(quoting breaks on conventional titles). Use the same pattern as commits:

1. Write the title to `.ezkey/pr-title.txt` and the body to `.ezkey/pr-body.md`.
2. Run `./scripts/git-pr.sh` from Git Bash (or
   `& "C:\Program Files\Git\bin\bash.exe" -lc './scripts/git-pr.sh'` from PowerShell).

See `.cursor/rules/windows-agent-shell.mdc`.

## Responses to issues

Bug reports and requests get a first response within 14 days. The response can be a question, a
"no" or a plan; it need not include a fix. A daily workflow
([`.github/workflows/issue-response-reminder.yml`](.github/workflows/issue-response-reminder.yml))
reminds the maintainer from day 7. Report vulnerabilities privately, as described in
[`SECURITY.md`](SECURITY.md).

## Build and verification

On a fresh clone (empty `~/.m2`), from the repository root in Bash (Git Bash on Windows):

```bash
./scripts/build.sh --diagnose-only
./scripts/build.sh
```

Prerequisites are JDK 25 and Maven 3.9+. Do not start with a bare `mvn checkstyle:check`: the plugin depends on the unpublished in-repo `checkstyle-config` module, and `build.sh` installs it first. Canonical notes: **`docs/DEVELOPMENT.md`** § *First clone on a new workstation*.

## Functional validation

Before opening a PR for backend or API changes, start a clean stack and run the functional test suite:

```bash
# Start a clean stack (empty database, default config)
ezkey-tests/clean-start.sh

# Run the full functional test suite
mvn test -pl ezkey-tests -P all-tests
```

Bruno collections are available under `bruno/` for exploratory or manual validation (see `bruno/README.md` and `./scripts/bruno-health.sh`).

Any new functionality (and bug fixes where practical) must come with automated tests in the same PR, covered by the relevant module's test suite.
For the testing strategy and what layer covers what, see **`product-docs/global/test-strategy.md`**; use judgment proportional to risk (unit tests
for logic, functional tests for API contracts, Playwright for critical Admin UI workflows).
