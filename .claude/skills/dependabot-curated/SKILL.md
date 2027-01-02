---
name: dependabot-curated
description: Handles the Dependabot work that automation leaves - red PRs, updates held for Marc (one recommendation each), security alerts, and on Mondays a check that Dependabot is not stuck. Use when the operator says dependabot-curated or asks to triage Dependabot PRs or alerts.
disable-model-invocation: true
---
# Dependabot curated

Routine updates merge by themselves on green CI. This pass exists for what needs judgment.
Policy, coverage, gates and deferrals are in the
[lane README](../../../product-docs/global/hygiene/dependabot/README.md): read § *Merge lanes*,
§ *Agent-authored lane* and § *Known gates* first. This file is only the procedure. Agent-authored
PRs are not Dependabot PRs: they follow § *Agent-authored lane*, not this skill. That lane is
not armed yet: merge stays with Marc until the workflow lands (#2042).

## Rules

- **Do nothing for a fast-lane PR** that is green or still running: no lot, no log, no go to ask.
- **Marc decides every held PR.** Give one recommendation per PR, all in one list, so that one reply
  settles it ("go 1, 3; defer 2"). Never merge without his go. After it, merge if your tools and
  identity allow it, otherwise leave him the links. The agent-authored lane is not armed yet
  (#2042): an eligible classification does not authorize a merge.
- **The Dependabot PR is the unit of work.** Do not copy a bump onto another branch. Exception: it
  needs more than a small companion fix. Then open one PR and close Dependabot's with its number.
- **CI is the proof.** Do not replay locally what the PR's jobs already ran. Run only the extra check
  named below for that kind of update.
- **Living doc anchors.** Patch bumps never touch a doc. The posture Version anchors table is the
  living table the checker binds, at major.minor. A minor bump of Spring Boot, SpringDoc, MapStruct,
  an Admin UI major, or an Admin UI TypeScript minor fails `./scripts/check-doc-version-anchors.sh`
  and needs a normal PR that updates that table. Dated pass notes, changelogs and historical
  records stay as written.
- **One pass at a time.** If another agent is working on dependency PRs, report and stop.
- **Cloud agent:** the default `gh` identity may be read-only; `GH_TOKEN`, when set, is Marc's
  (`gh auth status`; never print it). Its scope is this repository: contents, pull requests, issues and
  Dependabot alerts in write; metadata, code scanning, Actions and commit statuses in read. No
  administration, secrets or workflows.
- No `I-*` / `TB-*` for a routine update, no `--admin` merge, no `npm audit fix --force`.

## Every pass (weekdays, 09:14 ET)

### 1. Look

```bash
gh pr list --author app/dependabot --state open --limit 50 \
  --json number,title,labels,mergeStateStatus,autoMergeRequest,createdAt
gh run list --workflow dependabot-auto-merge.yml --limit 20
```

The auto-merge run of a PR prints `eligible=` and `reason=`: that is its lane. Skip `deferred:*`.
Nothing red, stuck or held, and no new alert: stop there and write nothing.

### 2. Unblock fast-lane PRs

| Symptom | Do |
|---|---|
| Conflict, or branch behind | Comment `@dependabot rebase` |
| CI red | Read the failing job. Flake: rerun it. Real: small fix on the PR branch, or label `hitl` and say why in a comment |
| `version-alignment` red on a Playwright PR | `./scripts/sync-playwright-image.sh`, commit the one-line Dockerfile change |
| iOS job red after a native patch | `ios/Podfile.lock` must be regenerated on a Mac: label `hitl`, tell Marc |
| License job red | A component or a license changed: review it, then refresh the snapshot |
| CI runs in `action_required` | A bot committed to the branch: Marc approves the runs |
| Green but not merging | Compare the reason with § *Merge lanes*. A wrong decision is a bug in `scripts/dependabot-merge-lane.sh`: fix it with a test case |

A regression that reached `main`: revert, add the missing test, then consider an exclusion.

### 3. Recommend on held PRs

Read the changelog between the two versions and where the repo uses the library, run the extra check,
then write one line: **PR · what changes for Ezkey · check done · merge, defer or close**.

| Held update | Extra check |
|---|---|
| Admin UI shipped minor outside the fast lane | `admin-ui-walks` is green on the PR; look at what it does not prove (§ *Merge lanes*): route guards, validators, a phone reading the QR |
| Code generator (Admin UI Orval, OpenAPI generator) | § *Generated clients* |
| Mobile shipped minor, React Native, camera | Debug build on a phone or simulator; a toolchain change also takes the [cold release gate](../../../ezkey_mobile/docs/MOBILE_DEPENDENCY_HYGIENE_CEREMONY.md) |
| Spring, Hibernate, Flyway, PostgreSQL minor | Release notes for changed defaults; clean start and `ezkey-tests` |
| GitHub Actions | Release notes, new permissions or inputs; the workflow runs on the PR or by `workflow_dispatch` |
| Container image or Gradle | Clean start, or an Android build. Temurin stays on the JDK LTS |
| `/bruno` | `./scripts/bruno-health.sh --suite g0` |
| Cryptography or authentication, any digit | Security review. Wait by default, unless there is an advisory or a need |
| Major | Migration notes and a test plan. A platform line belongs to [`major-upgrades`](../../../product-docs/global/hygiene/major-upgrades/README.md) |

When the same kind of held PR is recommended for merge again and again, propose the test that would
move it to the fast lane. That is worth more than another recommendation.

**To defer:** label (`deferred:later-train`, or `deferred:rn-upgrade` when it waits for React Native),
say in the PR what will reopen it, and add a row to the README § *Standing deferrals*.

### 4. Look at alerts

New high or critical Dependabot alerts on weekdays, all open alerts on Monday. Owners:
[`SECURITY_POSTURE.md`](../../../docs/SECURITY_POSTURE.md) (deadlines, overrides, dismissal line) and
[`vulnerability-register.yaml`](../../../product-docs/global/hygiene/vulnerability-register.yaml)
(inventory).

| The alert | Do |
|---|---|
| Parent ranges allow the fix | Lockfile-only PR (`package.json` unchanged) |
| Shipped, deployed or doubtful | Leave open, report with its deadline |
| Upstream has not fixed it yet | Leave open, add or update its register group |
| `next_recheck` or `revisit` date reached, or trigger realized | Propose the fix, or ask Marc |
| Code scanning or Scorecard | Not this pass |

**An agent dismisses alone only if all three hold:** absent from everything shipped, proven from the
bundle or source maps and not from GitHub's `runtime` / `development` label; no fix reachable or
coming, after the README's § *Check upstream before dismissing a vulnerability*; a comment in the
posture's dismissal format with its `revisit` date. Otherwise Marc decides.

## Monday, in addition

1. **Is Dependabot stuck?** An empty queue proves nothing. Compare `spring-boot.version` (same minor)
   and `google-java-format.version` in the root `pom.xml` with Maven Central, and run
   `yarn deps:monitor:strict` in `ezkey_mobile/`. **Ignore anything published less than 10 days ago:**
   Dependabot will deliver it after its cooldown. Older, with no PR and no known gate: find out why (job
   error in Insights → Dependency graph → Dependabot, an `ignore` rule, the limit of 5), fix the cause,
   and only then bump by hand. `google-java-format` is a nested pin Dependabot misses: bump it only
   with Spotless or for a real need.
2. **Advisories without an alert yet:** `npm audit --json` in `ezkey-admin-ui/`. Keep only rows whose
   `via` holds an advisory object, one per GHSA and package; the others are ancestors. Act on a GHSA
   that is not in the register.
3. **Dates:** `python scripts/vuln-recheck.py`, then README § *Active overrides* and § *Standing
   deferrals*. Drop a row whose reason is gone.
4. **`last-reviewed`** in `.github/security-insights.yml`, and §1 of
   `docs/engineering/ci-cd-best-practices-plan.md`, when something they describe changed.
5. **First Monday pass of January, April, July and October:** walk the `major-upgrades` register.
6. **Living doc anchors:** run `./scripts/check-doc-version-anchors.sh`. A mismatch is a posture
   table line that drifted from its manifest.

## Generated clients (Orval)

The generated diff is the evidence; release notes only explain it. Mobile commits its client and CI
regenerates it (`yarn api:drift`), so mobile Orval is in the fast lane. The Admin UI client is not
committed: run `npm run generate:api` on the base and on the bump, then `diff -r` the two trees.

| Diff | Recommendation |
|---|---|
| Empty, or only additions and formatting | Merge |
| Signatures the app uses, absorbed by a small app change | Merge with that change, once tests written against the old version pass before and after |
| Change of `orval.config.ts`, new shim, different dates, enums or errors, or a major | Marc decides, with the behaviour change described |

Keep the exact pin (no `^`) and `query: { version: 5 }` with no global `useQuery` / `useMutation`. Use
the Node version of `.nvmrc`: an engine mismatch is not an Orval regression.

## Record

The PR is the record: the reason for a merge, a hold or a deferral goes in its comments. Add a few
dated lines to [`daily-log.md`](../../../product-docs/global/hygiene/dependabot/daily-log.md) only for
what no PR holds: a stuck Dependabot, an alert decision, a surprise worth remembering. A new lasting
rule goes in the README. Then report to Marc: decisions needed first, the rest in one line.
