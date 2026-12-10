# SonarQube — local Mac evaluation

Local trial of SonarQube Community Build as a hygiene signal. Branch `local/sonarqube-eval`,
worktree `~/w/ezkey-sonarqube`. No GitHub issue and no pull request until a keep-or-drop
decision.

Captured by Marc, 2026-12-10. This folder is the working note for the trial. It is not a
product vision, an `I-*`, or a `TB-*`.

## Why this exists

The July 2026 Java and mobile doctor evaluations rejected SonarQube for the punctual
curated-script shape: operational weight, rule overlap, and a poor fit for a one-shot
shortlist ([java evaluation](../../java-doctor-curated-evaluation-2026-07-11.md),
[mobile evaluation](../../mobile-doctor-curated-evaluation-2026-07-11.md)).

This trial asks a different question. Is an occasional, history-keeping SonarQube, run only
from this Mac, worth the cost as a complement to the existing doctors — over days or weeks —
before any decision to officialize it?

## Classification

Hygiene evaluation, not a program. No `I-*`, no `TB-*`, no GitHub issue per finding.

Root `AGENTS.md` stays untouched until a keep decision. A long-lived branch that edits it
will conflict on every merge from `main`.

## How it runs

**Docker Compose: SonarQube Community Build + PostgreSQL, loopback only.**

| Option | Verdict |
| --- | --- |
| Native install on macOS | Out. The server, its search process, and upgrades are the image's job. |
| Embedded H2 | Out for this trial. Upstream limits H2 to a quick test. The value here is history across days and weeks (new code versus overall code, issue lifecycle). H2 is the option that drops that history on an upgrade or a bad shutdown. |
| Postgres on the host, or the Ezkey stack database | Out. A second Postgres in the same Compose file is the whole extra step. It does not touch the Ezkey database. |
| Docker Compose, Community image, Postgres 18, volumes, `127.0.0.1:9000` | **Chosen.** Solo lab volume. Not production: no HA, no off-machine exposure, no backup beyond the Docker volume. |

`./scripts/sonarqube-up.sh stop` frees RAM and keeps the volumes. The script never passes
`-v` to Compose. Deleting the volumes ends the trial.

The database password is the upstream example (`sonar` / `sonar`). It is reachable only from
this Mac. It is not an Ezkey secret.

Image pin: `sonarqube:26.12.0.136340-community` (Community Build current at trial start) and
`postgres:18`, matching the upstream Compose example. Bump the pin on purpose, not by floating
`latest` during the trial.

## What Community Build can analyze

| Surface | In Community Build | This trial |
| --- | --- | --- |
| Java | Yes | **Pass 1.** Production modules only. |
| JavaScript, TypeScript, CSS | Yes | Later, Admin UI, separate project key, only if pass 1 shows incremental signal. |
| Kotlin | Yes | Later, Android, only if the Java trial is kept. |
| Secrets, XML, Docker, Kubernetes, Terraform | Yes | Later, and narrow. Not pass 1. |
| Swift | No. Developer edition. | Stay on SwiftLint / Periphery. |
| C / C++ (PAM) | No. Developer edition. | Stay on `pam-doctor-curated`. |
| Dart | No | Out. |

No extra plugins. The bundled Sonar way profile is the rule set.

## Overlap, and the keep-or-drop test

SpotBugs, Semgrep, narrow PMD, Checkstyle, CodeQL, Detekt, and React Doctor already run.
SonarQube is worth keeping only when its shortlist contains actionable items those lanes do
not already surface:

- semantic bugs and vulnerabilities the doctors did not rank
- security hotspots that need an explicit review decision
- duplicated blocks
- cognitive-complexity outliers on code we actually touch
- subtractive signals: duplicated logic, unused private methods, commented-out code, empty
  methods that exist to special-case a new branch

SonarQube is weak at whole-repository dead-file detection without coverage. Do not expect a
Knip-style unused-file report from it.

If after the first shortlist, and again after about two weeks of scans, the note is only a
restatement of `java-doctor-curated`, drop the trial. Do not add SonarQube to CI to justify
the server.

## Baseline

Do not mute rules until the current code is green.

- **Quality profile:** built-in Sonar way. No custom profile and no exclusion list on day one.
- **Quality gate:** built-in Sonar way. Conditions apply to new code. Do not add overall-code
  conditions. An overall-code gate on a mature tree is how a lint tool becomes a flood.
- **New code definition:** default Previous version. The first analysis is the baseline.
  Later analyses on the same Maven version treat lines changed after that analysis as new
  code. Do not switch to a rolling 30-day window; that would mark a large slice of recent
  `main` as new on the first comparison.
- **Exclusions:** generated and vendor trees only (`node_modules`, `build`, `dist`, generated
  clients). A noisy file is a triage decision, not an exclusion.
- **Coverage:** not uploaded in pass 1. The Sonar way gate asks for 80% coverage on new code.
  Once new lines appear without JaCoCo, that condition goes red. That red is expected. It is
  not a curated finding until coverage is connected on purpose.
- **Security-sensitive code** (Tink keyset, HMAC, login, encryption listeners): same
  counter-read as `java-doctor-curated` before any fix.

## What the shortlist promotes

The server stores every issue. The note does not.

| Promote | Leave in the UI |
| --- | --- |
| Bugs and vulnerabilities, BLOCKER and HIGH, on the first overall inventory (capped) | MINOR and INFO code smells |
| Any new bug or vulnerability after the baseline | Style overlap with Checkstyle |
| Security hotspots still to review, HIGH first | Low duplication under the block threshold |
| Subtractive maintainability, capped: duplicated blocks, unused private methods, commented-out code, empty methods | Cognitive complexity on code nobody is touching |

First lot: 3–6 items, one at a time, same shape as the other doctor lanes. A subtractive
candidate is a normal finding, not a leftover. Record `fix` / `suppress` / `skip` in a dated
note copied from [`TEMPLATE.md`](TEMPLATE.md).

## Pass 1 scope

Maven modules:

- `ezkey-core`
- `ezkey-core-security`
- `ezkey-admin-api`
- `ezkey-auth-api`
- `ezkey-integration-api`
- `ezkey-crypto-api`

Out of pass 1: `ezkey-tests`, `ezkey-demo-device`, `ezkey-connectors`, `ezkey-sdk`, Admin UI,
mobile, PAM. `ezkey-migration` is pulled in when a scanned module depends on it.

Project key: `ezkey`.

## Local cadence

Not installed yet.

After pass 1 has been read and is worth repeating: a user launchd agent, weekdays, about
07:17 America/New_York.

The job merges `origin/main` (never rebase), starts Compose, scans, writes
`logs/sonarqube/sonarqube.curated.md`, then stops the containers and keeps the volumes.

If the merge conflicts, the job stops. It does not scan a conflicted tree.

## Reintegrating main

```bash
./scripts/sonarqube-sync-main.sh
```

Fetches `origin/main` and merges it into `local/sonarqube-eval`. Refuses a dirty tree and
refuses any other branch. This branch has no upstream, so a plain `git push` cannot target
`main`.

## Commands

```bash
./scripts/sonarqube-up.sh up
./scripts/sonarqube-bootstrap.sh
./scripts/sonarqube-scan.sh
./scripts/sonarqube-up.sh stop
```

UI: <http://127.0.0.1:9000>

Admin password and the analysis token are written under `logs/sonarqube/` (gitignored).
They never go in the repo.

## Handoff prompts

A sub-session reviews one finding and does not patch unless this session already said to.
End every handoff prompt with this instruction, so the result comes back as one block:

```text
Termine par un bloc Markdown, prêt à copier-coller dans la session SonarQube,
qui commence par « Retour SonarQube » et contient : la règle, la décision
recommandée (accept / fix / skip), ce qui change dans le code (ou « rien »),
et le motif en un paragraphe. Pas d'autre conclusion après ce bloc.
```

## Sequence

1. Worktree, this note, Compose, scripts.
2. Server up, bootstrap, first Java scan.
3. Curated shortlist from the live API, written after the payload is real.
4. One-finding review of a 3–6 lot.
5. launchd only if that lot is worth a daily slot.
6. Keep or drop. Officializing is a later change on `main`, including a root `AGENTS.md`
   pointer. Not this branch's job.
