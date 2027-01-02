# Dependabot: policy

Who merges what, what Dependabot covers, and the exceptions in force. The procedure is the
[`dependabot-curated`](../../../../.claude/skills/dependabot-curated/SKILL.md) skill; the configuration
is [`.github/dependabot.yml`](../../../../.github/dependabot.yml). This is hygiene: no `I-*` / `TB-*`
for a routine update.

## Merge lanes

Who merges a Dependabot PR (Marc, 2026-12-25; first version 2026-10-30). The policy runs in
[`scripts/dependabot-merge-lane.sh`](../../../../scripts/dependabot-merge-lane.sh), tested in
`ci-gate` and applied by `dependabot-auto-merge.yml`. This table explains it; other documents link
here.

| Lane | What | Who merges |
|---|---|---|
| **Fast** | Every **patch** (third digit), React Native, camera, Gradle and container images included. **Minor** of development tooling (npm, pip) outside the React Native core group, of a Maven library outside the backend frameworks and springdoc, of Orval on mobile (CI regenerates the committed client, so green means no change), and of the Admin UI libraries the walks prove: `lucide-react`, `clsx`, `tailwind-merge`, `i18next`, `i18next-browser-languagedetector`, `react-i18next`, `react-hook-form`, `@hookform/resolvers`, `@tanstack/react-query` | GitHub, as soon as `ci-gate` is green. No go to ask, no lot, no log entry |
| **Held** | **Minor** of any other library shipped in a UI or a client (visible or functional effect); of Spring, Hibernate, Flyway or PostgreSQL (posture); of a code generator outside mobile, springdoc included (CI compares only the Admin API spec with the code); of React Native and its tooling; of GitHub Actions, container images and Android Gradle (no job proves them). Every **major**. Digest-only image refreshes, even when Dependabot calls one a patch (#1994): a tag such as `24-alpine` can hide a minor | Marc, on a one-line recommendation from the curated pass |
| **Held, any digit** | Cryptography and authentication libraries (security review); labels `hitl*`, `deferred:*`; `/bruno` (no CI job covers it) | Marc |

- **Red CI is a real signal, not a request for approval.** The curated pass fixes the cause or
  labels the PR `hitl`. A known one: an RN or native patch leaves `ios/Podfile.lock` stale, and only a
  Mac regenerates it.
- **To widen the fast lane, add the missing proof first** (a CI job or a test that would fail on
  the regression), then the rule and its test case in the script. If a fast-lane merge breaks
  `main`, revert it, add the test that should have caught it, and only then consider an exclusion.
- **Why these Admin UI libraries** (2026-12-28): each was broken on purpose in the built bundle, and the
  `admin-ui-walks` job went red every time. Still held: `react` and `react-dom` (the runtime under
  everything), `react-router-dom` (it carries the route guards), `zod` (the walks reach only a few of
  its validators) and `qrcode` (no test decodes the QR). The walks assert behaviour and a few computed
  styles, not pixels: a redrawn icon passes.
- **Groups in `dependabot.yml` follow the lanes.** One held update holds its whole group, so patches
  and tooling never share a group with a held minor.
- **License files do not block a patch.** CI accepts version-only drift of `THIRD-PARTY.txt` and
  `thirdPartyLicenses.json` and still fails when a component, a license or a license text changes.
  Release preparation refreshes both ([`RELEASING.md`](../../../../RELEASING.md)); the release workflow
  and the mobile release scripts refuse a stale one. Reason: the bot commit that refreshed them left the PR's CI runs
  in `action_required` until Marc approved them, and made mobile PRs of the same day conflict.
- **CodeQL is not waited for:** only `ci-gate` is required on `main`. The scan of the PR still reports.
- **A fast-lane merge starts no workflow on `main`** (GitHub ignores events caused by its own token).
  The nightly CI, the weekly CodeQL run and the daily Maven dependency submission cover `main`; two
  updates that only break together therefore show up the next morning, not at once.
- **Living documentation anchors:** the Version anchors table in
  `docs/dependency-posture-admin-and-ui.md` is the living table the checker binds, at major.minor
  (Admin UI majors). Each row is compared only with its own manifest value. Other living docs
  point at the manifest. `scripts/check-doc-version-anchors.sh` checks that table with token
  boundaries; it does not read lockfiles and does not check major-upgrades `current`. Patch bumps
  never touch a doc. A minor change to the posture table, including an Admin UI TypeScript minor,
  goes through a normal PR; light docs stays strict with no carve-out. Reason: Dependabot #2006
  auto-merged MapStruct 1.7.0 and left that table stale until #2039; quoting patch digits would
  fail the fast lane on every later patch (#2041).

Why it changed: of the last 137 merged Dependabot PRs (2026-11-20 to 2026-12-25), Marc merged 89 by
hand, mostly tooling minors, or patches held by a minor in the same group.

## Agent-authored lane

Who merges an agent-authored PR that Dependabot did not open (owner, 2026-12-31, #2042). The
Dependabot fast lane above does not cover these PRs. The classifier is
[`scripts/agent-merge-lane.sh`](../../../../scripts/agent-merge-lane.sh); tests:
`bash scripts/agent-merge-lane.test.sh`. Other documents that say merge belongs to the owner
point here. Reason: maximum agent autonomy at minimum risk, without widening the Dependabot lane.

The lane is **inactive until workflow wiring lands**. Until then the script only detects
eligibility and merge stays with the owner.

| Category | Entry | Held |
|---|---|---|
| **Light documentation** | Path allowlist only: top-level `docs/*.md` and dated hygiene notes, minus the deny list below. Diff is a 1:1 typo (Levenshtein ≤ 2) with no digit or version change, or a verified stale anchor in `docs/dependency-posture-admin-and-ui.md` whose new value equals the `pom.xml` source of truth. Caps: 5 files, 20 changed lines | Anything off the allowlist, including `docs/AUDIT_LOG_INTEGRITY.md`, `docs/cloudflare/**`, `docs/security/**`, `product-docs/global/hygiene/security-pentest/**`, `docs/decisions/**`, `product-docs/global/decisions/**`, `sites/**`, `normative-posture.md`, CHANGELOG and release notes, script-consumed files (`ezkey_mobile/docs/IOS_ANDROID_PARITY.md`, `docs/REQUEST_BUDGET.md`, `product-docs/global/ui-walk-done-gate.md`), owning guides, skills, READMEs, added or removed lines, mode changes, rule-word edits |
| **Patch version bump** | Strict third-digit upgrade (`x.y.z` only, no qualifier, no downgrade, no prerelease) in `pom.xml`, `package.json` or pip `requirements*.txt`. npm and yarn stay in this lane: the classifier parses the manifest as JSON, requires the companion lockfile, checks that every `resolved` host is unchanged, and checks that the new version is recorded. Caps: 5 files, 40 changed lines. Target version published at least 3 days earlier (npm registry, Maven Central or PyPI); unknown publish time or offline lookup is held | Minor or major; lockfile-only; manifest without lockfile; license-file rewrite; `setup.py`; `didactic/` and `scripts/` requirements; Tink, Bouncy Castle, Spring Security, Spring Boot BOM, PostgreSQL JDBC, `expo-secure-store`, `okhttp`, `dompurify`, `helmet`, and the existing crypto/auth names, matched on package or word boundaries |

Held on either category: labels `hitl*` and `deferred:*`; `/bruno`; digest-only image refreshes;
Docker; Android Gradle; workflow and CI files; `dependabot.yml`; JDK; empty diffs; missing base
or head; unknown paths; deletions; renames; symlinks; binaries; mixed doc and code; gitlinks.
A Dependabot PR stays on the Dependabot lanes. The affected module CI job must conclude
`success`; `skipped` is held. The lane itself reads those conclusions (`CHECK_RUNS`, or the
check-runs API).

**npm and yarn stay in the lane** (#2042). A plain-text lockfile compare held real patches such
as `06576e83b` because integrity lines carry no version token. Structured compare plus a required
lockfile is enough for this lane; declaring npm and yarn out would leave the common Admin UI and
mobile patches on the owner for no extra proof.

**Residuals** (human review still catches these; the script does not): a prose edit that changes
meaning with no digit, version or rule-word change; lockfile integrity that still points at the
same host; registry provenance and attestations; the vulnerability register. Follow-up: decide
the exclusion list once for both lanes.

**Merge bar.** `ci-gate` green, affected jobs `success`, 0 CodeQL alerts, 0 unresolved review
threads, squash auto-merge pinned to the head SHA, no `--admin` merge, no ruleset bypass.
Unknown input is held. If a merge on this lane breaks `main`, revert it, add the test that
should have caught it, and only then consider an exclusion (same rule as the Dependabot fast
lane).

**Enforcement.** Compared options, least risk first:

| Option | Why it is or is not the choice |
|---|---|
| Path filter | Too coarse: a Markdown path can still change a rule, and a version bump is not a path. A filter cannot merge |
| Label | Self-asserted by the author. An agent can label a held change eligible. Fail-open |
| Script (this classifier, with tests) | Reads the actual diff, fail-closed, same shape as [`scripts/dependabot-merge-lane.sh`](../../../../scripts/dependabot-merge-lane.sh). Chosen |
| Workflow | Required to arm squash auto-merge. This change does not edit `.github/workflows/` |

`ci-gate` runs the classifier tests through the existing `scripts/dependabot-merge-lane.test.sh`
step. The standalone command is `bash scripts/agent-merge-lane.test.sh`. Widening the lane
follows the Dependabot rule: add the missing proof first, then the rule and its test case.

**Pre-arming checklist** (no workflow change in #2042):

1. Recheck CodeQL right before the merge; an alert that appears after arming must disarm.
2. A `gh pr view` failure in the disarm step fails the job (fail closed).
3. Kill switch: disable the workflow, or add a `hitl` label.
4. Put an `agent-auto-merged` label on every merge (do not create the label until arming).
5. Agents open PRs as the owner's account, so author identity is not a boundary.
6. `set -o pipefail` in every workflow step that pipes the classifier.

## Cadence

| What | When |
|---|---|
| Dependabot opens PRs | Daily for Maven and npm, weekly for the rest; 3 days after publication (7 for a major); 5 open PRs per ecosystem |
| Fast lane | At once, on green CI |
| `dependabot-curated` | Weekdays 09:14 ET: red PRs, held PRs, new high or critical alerts. Monday adds the check that Dependabot is not stuck, all alerts, and the dates below. Nothing to do, nothing written |
| [`vuln-recheck.yml`](../../../../.github/workflows/vuln-recheck.yml) | Weekdays 17:14 UTC |

**Simplified on 2026-12-25 (Marc).** The risk tiers T1–T4, the Orval grid O0–O3, the lots, the separate
Java, mobile and Admin UI pulses, the campaign template and the local replay of the test ladder are
gone. They predate the merge lanes and mostly repeated CI or Dependabot: on 2026-12-21 the Monday pass
proposed seven lots, and Dependabot opened PRs for five of them within twenty minutes. Dated notes in
this folder still use the old vocabulary; they are history.

## Coverage

`dependabot.yml` lists the ecosystems. What it does not say:

| Surface | To know |
|---|---|
| Java | Hibernate, Spring Framework, Spring Security and most libraries move only with `spring-boot.version`. Do not pin one ahead of the BOM without an advisory (§ *Active overrides*) |
| `google-java-format` | Nested in the Spotless configuration; Dependabot misses it |
| Admin UI Playwright | `@playwright/test` (npm group `admin-ui-playwright`) and the `playwright` test image (solo docker PR) move separately, the npm PR usually first (npm daily, docker weekly); `scripts/check-playwright-image.sh` fails CI until both match | The lockfile leads. On the red npm PR, run `./scripts/sync-playwright-image.sh` (needs network; tag and digest change together) and commit the one-line Dockerfile change. If the registry has no image for that release yet, the script says so and changes nothing: retry later. An image PR that arrives before its npm PR waits for it (the script would move the image back) |
| CodeQL actions | `init` and `analyze` move together (group `codeql-action`); alone, each fails |
| Maven and Temurin images | JDK 25 LTS only; the `ignore` ranges and their reason are in `dependabot.yml`. Close a stray PR with `@dependabot ignore this version` |
| Jenkins lab image | JDK 21 tag frozen (#1664) |
| Compose images | Local `ezkey-*` images are ignored by name: looking one up failed the whole job (#1670) |
| springdoc | A bump can change the generated specs: refresh them (`./scripts/update-specs.sh`) and the Admin UI client in the same PR (#1055) |

The Gradle wrapper (ignored by Dependabot in the `/ezkey_mobile/android` entry, with its `distributionSha256Sum`) and the PyYAML pin in `scripts/requirements-endoflife.txt` (no pip entry for `/scripts`) are updated by hand, with their checksums. Forgetting either fails the build loudly, never silently. The CLI CI lock `ezkey-cli-python/requirements-ci.txt` is hash-pinned the same way (`pip install --require-hashes`) for Scorecard alerts 214–216, and the existing `pip` ecosystem at `/ezkey-cli-python` recompiles it; published floors stay ranged in `setup.py` and `requirements.txt`.

**Maven dependency graph:** Dependabot PR updates are separate from GitHub’s Insights dependency
graph. Ezkey submits the full transitive Maven graph via
[`.github/workflows/maven-dependency-submission.yml`](../../../../.github/workflows/maven-dependency-submission.yml)
(JDK 25 + `checkstyle-config` install; `main`, daily and `workflow_dispatch` — not `ci-gate`).
**Automatic dependency submission** is one repo-wide toggle (Settings → Advanced Security →
Dependency graph → Automatic dependency submission); set to **Disabled** (2026-10-08) so the
dedicated workflow feeds the graph. Details:
[`docs/DEVELOPMENT.md`](../../../../docs/DEVELOPMENT.md) § Continuous Integration.

## Known gates

Updates that wait for something outside this repository. Do not propose them again before it changes.

| Gate | Waits for |
|---|---|
| TypeScript 7 | A `typescript-eslint` release whose peer range admits it (see `ezkey-admin-ui/package-lock.json`) |
| ESLint 10, mobile | React Native lint plugins that no longer call removed APIs ([memo](../../../../ezkey_mobile/docs/MOBILE_ESLINT10_JEST30_UNBLOCK_MEMO.md)) |
| Babel 8, mobile | Official React Native support; Metro, Jest and codegen run Babel 7 (#1425) |
| React Native and the camera family | Move as coupled groups (`mobile-rn-core`, `mobile-vision-camera`). ESLint, Jest and Orval stay out of the mobile groups so that a gated major stays visible |
| Cryptography and authentication | Security review. If it ain't broken, don't fix it |

A major that is ignored in `dependabot.yml` can still arrive as a **security** PR: `ignore` filters
version updates only. It is held like any major.

## Standing deferrals

A PR labeled `deferred:*` is skipped until its condition is met. `deferred:later-train`: a later
release train. `deferred:rn-upgrade`: waits for a React Native line.

| PR | Topic | Reopen when |
|---|---|---|
| #347 | TypeScript 7, Admin UI (idea) | The TypeScript 7 gate above opens |

If Dependabot closes a deferred PR while human validation remains, open an issue for what is left.

## Alerts

Version updates rarely move transitive dependencies, so alerts are a second queue (enabled 2026-11-06).
**Triage by what ships**, not by GitHub's `runtime` / `development` label: at activation, 79 of the 82
mobile alerts were outside the release bundle. Fix what ships first. Deadlines, overrides and the
dismissal line are owned by [`SECURITY_POSTURE.md`](../../../../docs/SECURITY_POSTURE.md) § *Transitive
dependency overrides*; the only inventory is
[`vulnerability-register.yaml`](../vulnerability-register.yaml). Update it when an alert closes, and
do not start a second table here: the last one drifted.

- **`npm audit` is not another queue.** It counts every ancestor of one advisory.
- **Mobile refresh:** `yarn up -R <packages> --mode=update-lockfile`, `package.json` unchanged, then
  compare the Android and iOS release bundles.
- **Bruno:** published `@usebruno/*` manifests differ from their public `main`; read the npm manifest
  too (`npm view <package> dependencies`).

Dismissal comment (at most 280 characters; a longer condition goes to the register, the date stays):

```text
<Reason>: <fact path:line>; <why not exploitable or not shipped>; proof <sha256 sourcemap/bundle | commit | n/a>; revisit <YYYY-MM-DD>[ or <machine-observable condition>]; ref <triage YYYY-MM-DD / #NNN>
```

## Check upstream before dismissing a vulnerability

Applies to any lane that dismisses or accepts a third-party vulnerability. A dismissal assumes the
situation will not change, so verify that first:

1. **Read the upstream default branch, not only the latest release:** its version pins, its open PRs
   and issues on the advisory, and its release cadence.
2. **Name what blocks the fix:** a version range, a pin, a major with breaking changes, or no patch
   at all. If it matters, test the fix in a scratch copy with `overrides`. A scratch override is
   not a registry row until it is committed, and a committed one follows § *Active overrides*.
3. **If upstream is moving, leave the alert open** and add or update its group in
   [`../vulnerability-register.yaml`](../vulnerability-register.yaml). An open alert closes
   itself when the lockfile leaves the vulnerable range.
4. **Dismiss only when no fix is coming** (no patch published, or upstream declined), with the
   validated dismissal line. This step is blocking: do not dismiss a group whose register
   trigger is already realized (`scripts/vuln-recheck.py` flags that). GitHub documents
   automatic reopening only for auto-dismissed alerts, so treat a manual dismissal as silent.
   The weekday recheck and the Monday pass read each comment's `revisit` date (skill § *Look at alerts*).

**Why (2026-11-06):** we were about to dismiss 16 alerts as imposed by upstream. Marc asked to check
upstream first. Bruno's default branch had already fixed or removed 12 of its 14, ahead of the next
release. ESLint and typescript-eslint had open PRs for `minimatch` 11, and the same override passed
lint on the Admin UI. Dismissing would have hidden all of it.

## Active overrides

An override is a dated exception to waiting for upstream (Marc, 2026-11-13): an advisory (GHSA), a
reason, an issue, patch or minor only, 90 days at most. Never just to sit ahead of a BOM. At most 5 per
manifest and 10 in the repository; above that Marc decides. Rules:
[`SECURITY_POSTURE.md`](../../../../docs/SECURITY_POSTURE.md) § *Override guardrails*.

| Pin | Manifest | GHSA | Blocking parent | Removal condition | Expiry | Owner |
|---|---|---|---|---|---|---|
| `js-yaml` `4.3.3` | `ezkey-admin-ui/package.json` `overrides` | GHSA-2xrw-5p2q-h55j | Orval pins `js-yaml` exactly at `4.3.2` (`orval@8.57.0`); alerts #384 and #388; PR #2032 | An Orval release that depends on `js-yaml` `>= 4.3.3` | 2027-03-31 | hygiene pass |
| `orval/js-yaml` `4.3.3` | `ezkey_mobile/package.json` `resolutions` | GHSA-2xrw-5p2q-h55j | Orval pins `js-yaml` exactly at `4.3.2` (`orval@8.56.0`); alerts #384 and #388; PR #2032 | An Orval release that depends on `js-yaml` `>= 4.3.3` | 2027-03-31 | hygiene pass |

The earlier Admin UI overrides (#1348), Logback and Jackson pins (#1349) and Caffeine pin (#1601) were
removed because their parents had caught up. Do not restore them.

## Files here

[`daily-log.md`](daily-log.md) holds what no PR holds. `YYYY-MM-DD-*.md` and
[`handoff-centralize-core-pins.md`](handoff-centralize-core-pins.md) are past notes. Platform lines
(JDK, Node, PostgreSQL, React Native…): [`../major-upgrades/`](../major-upgrades/).
