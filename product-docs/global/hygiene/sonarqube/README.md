# SonarQube — local Mac lane

SonarQube Community Build as a hygiene signal, run only on this Mac. Not CI, not a standing
cadence, not a production server.

Captured by Marc, 2026-12-10. This folder is the working note. It is not a product vision, an
`I-*`, or a `TB-*`.

## Why this exists

The July 2026 Java and mobile doctor evaluations rejected SonarQube for the punctual
curated-script shape: operational weight, rule overlap, and a poor fit for a one-shot
shortlist ([java evaluation](../../java-doctor-curated-evaluation-2026-07-11.md),
[mobile evaluation](../../mobile-doctor-curated-evaluation-2026-07-11.md)).

Pass 1 (same day) showed a different, smaller use. On the Java production modules the default
Sonar way profile returned 23 issues, not a flood. Five were reviewed. Two became small fixes
(`java:S2789`, `java:S9427`). Three were accepted with no code change. The rescan left 11
issues that had already been set aside, and no new actionable one. That is enough to keep the
lane on the Mac. It is not enough to put SonarQube on CI or on a daily timer.

## Classification

Hygiene, not a program. No `I-*`, no `TB-*`, no GitHub issue per finding, and no GitHub issue
for the lane. The folder is the record. A pull request is how the note and the two fixes reach
`main`.

Root `AGENTS.md` stays untouched. The hygiene index row is the pointer. A second copy in
`AGENTS.md` would be the conflict magnet, and cold agents already find lanes from that index.

## How it runs

**Docker Compose: SonarQube Community Build + PostgreSQL, loopback only.** The database is
already Postgres. There is no embedded H2 to migrate away from.

| Option | Verdict |
| --- | --- |
| Native install on macOS | Out. The server, its search process, and upgrades are the image's job. |
| Embedded H2 | Out. Upstream limits H2 to a quick test. History across campaigns is the point. |
| Postgres on the host, or the Ezkey stack database | Out. The Compose Postgres is the lab database. Moving it later is a `pg_dump` / `pg_restore` plus a JDBC URL change, and a solo Mac campaign does not need that. |
| Docker Compose, Community image, Postgres 18, volumes, `127.0.0.1:9000` | **Kept.** Not production: no HA, no off-machine exposure, no backup beyond the Docker volume. |

The Postgres data lives in the Compose volume `ezkey-sonarqube_postgresql_data`.
`./scripts/sonarqube-up.sh stop` frees RAM and keeps that volume, so a later campaign sees the
same projects, acceptances, and history. The script never passes `-v`. Deleting the volume
ends the history.

The database password is the upstream example (`sonar` / `sonar`). It is reachable only from
this Mac. It is not an Ezkey secret.

Image pin: `sonarqube:26.12.0.136340-community` and `postgres:18`. Bump the pin on purpose, not
by floating `latest`.

## When it runs

Stopped unless a campaign is in progress.

- Between campaigns: `./scripts/sonarqube-up.sh stop`. Do not leave the server up.
- At the start of a campaign: `./scripts/sonarqube-up.sh up`, then confirm
  `http://127.0.0.1:9000/api/system/status` reports `UP` before scanning.
- No launchd, no weekday timer. Pass 1 did not justify an unattended daily scan.
- One campaign, one dated note in this folder. Merge `origin/main` into the work branch first
  when the campaign should see current `main` (`./scripts/sonarqube-sync-main.sh`).

## What Community Build can analyze

| Surface | In Community Build | This trial |
| --- | --- | --- |
| Java | Yes | **Pass 1.** Production modules only. |
| JavaScript, TypeScript, CSS | Yes | Later, Admin UI, separate project key, only if pass 1 shows incremental signal. |
| Kotlin | Yes | Later, Android, only if a later pass still shows an incremental signal. |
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

Pass 1 already justified keeping the lane on the Mac: the shortlist was small, and two items were real fixes the doctors had not driven. A later campaign whose note only restates `java-doctor-curated` is a reason to stop the lane. Do not add SonarQube to CI to justify the server.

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

## Campaign shape

No timer.

```bash
./scripts/sonarqube-sync-main.sh
./scripts/sonarqube-up.sh up
./scripts/sonarqube-scan.sh
./scripts/sonarqube-up.sh stop
```

`./scripts/sonarqube-sync-main.sh` fetches `origin/main` and merges it into `local/sonarqube-eval`. It refuses a dirty tree and refuses any other branch. No rebase, no push.

Review what the scan added since the previous one. Promote a small lot. One finding at a time,
in a fresh session when the read is long. End that session with a block that starts with
`Retour SonarQube`: the rule, the recommended decision (`accept` / `fix` / `skip`), what changes
in the code (or "nothing"), and the reason in one paragraph.

```text
Termine par un bloc Markdown, prêt à copier-coller dans la session SonarQube,
qui commence par « Retour SonarQube » et contient : la règle, la décision
recommandée (accept / fix / skip), ce qui change dans le code (ou « rien »),
et le motif en un paragraphe. Pas d'autre conclusion après ce bloc.
```

Record the disposition in a dated note copied from [`TEMPLATE.md`](TEMPLATE.md). Accept in the
Sonar UI when the code stays. A fix lands in the same campaign, with the test that pins it.
Then stop the server.

## Commands

```bash
./scripts/sonarqube-up.sh up
./scripts/sonarqube-bootstrap.sh
./scripts/sonarqube-scan.sh
./scripts/sonarqube-up.sh stop
./scripts/sonarqube-up.sh status
```

`bootstrap` is once per volume: it replaces the default admin password and writes an analysis
token under `logs/sonarqube/` (gitignored). A stopped server that keeps its volume does not
need bootstrap again.

UI, only while a campaign is running: <http://127.0.0.1:9000>

## Handoff prompts

See *Campaign shape*. The closing block is part of every sub-session prompt.

## Sequence

1. Compose and scripts on the Mac. Postgres volume kept across stops.
2. A campaign starts the server, scans, reviews a small lot, writes a dated note, stops the server.
3. Pass 1 is [`2026-12-10-pass-1.md`](2026-12-10-pass-1.md).
4. A pull request carries this folder and the two fixes. No GitHub issue.
