# Dependabot curated — campaign notes

Lightweight HITL / autonomy decision track for punctual `dependabot-curated` passes (near-continuous
Dependabot PR triage and batched merges).

This folder is **peripheral** to product vision / ADR / backlog execution. It records per-campaign
lot decisions (merge / hold / defer) so cold sessions can see *why* a PR was batched or left alone —
without inventing `I-*` / `TB-*` for routine bumps.

## Merge lanes

Who merges a Dependabot PR (Marc, 2026-12-25; first version 2026-10-30). The policy runs in
[`scripts/dependabot-merge-lane.sh`](../../../../scripts/dependabot-merge-lane.sh), tested in
`ci-gate` and applied by `dependabot-auto-merge.yml`. This table explains it; other documents link
here.

| Lane | What | Who merges |
|---|---|---|
| **Fast** | Every **patch** (third digit), React Native, camera, Gradle and container images included. **Minor** of development tooling (npm, pip), of a Maven library outside the backend frameworks, and of Orval on mobile (CI regenerates the committed client, so green means no change) | GitHub, as soon as `ci-gate` is green. No go to ask, no lot, no log entry |
| **Held** | **Minor** of a library shipped in a UI or a client (visible or functional effect); of Spring, Hibernate, Flyway or PostgreSQL (posture); of a code generator outside mobile; of GitHub Actions, container images and Android Gradle (no job proves them). Every **major**. Digest-only image refreshes (Dependabot reports no version) | Marc, on a one-line recommendation from the curated pass |
| **Held, any digit** | Cryptography and authentication libraries (security review); labels `hitl*`, `deferred:*`; `/bruno` (no CI job covers it) | Marc |

- **Red CI is a real signal, not a request for approval.** The curated pass fixes the cause or
  labels the PR `hitl`. A known one: an RN or native patch leaves `ios/Podfile.lock` stale, and only a
  Mac regenerates it.
- **To widen the fast lane, add the missing proof first** (a CI job or a test that would fail on
  the regression), then the rule and its test case in the script. If a fast-lane merge breaks
  `main`, revert it, add the test that should have caught it, and only then consider an exclusion.
- **Groups in `dependabot.yml` follow the lanes.** One held update holds its whole group, so patches
  and tooling never share a group with a held minor.
- **License files do not block a patch.** CI accepts version-only drift of `THIRD-PARTY.txt` and
  `thirdPartyLicenses.json` and still fails when a component, a license or a license text changes.
  Release preparation refreshes both ([`RELEASING.md`](../../../../RELEASING.md)); the mobile release
  scripts refuse a stale snapshot. Reason: the bot commit that refreshed them left the PR's CI runs
  in `action_required` until Marc approved them, and made mobile PRs of the same day conflict.
- **CodeQL is not waited for:** only `ci-gate` is required on `main`. The scan on `main` still reports.

Why it changed: of the last 137 merged Dependabot PRs (2026-11-20 to 2026-12-25), Marc merged 89 by
hand, mostly tooling minors, or patches held by a minor in the same group.

## Cadence (standing policy)

Goal: **maximum agent autonomy for minimum risk**, with proportional targeted tests, so upgrade
PRs stop accumulating.

| Layer | Cadence | Notes |
|-------|---------|-------|
| Dependabot opens PRs | **Daily** for Maven (`/`) and npm (`/ezkey-admin-ui`, `/ezkey-sdk/javascript`, `/ezkey_mobile`); **weekly** for `github-actions`, `pip`, and npm at `/bruno` | Cooldown ~**3** days patch/minor, ~**7** days semver-major (npm/maven/pip); Actions uses `default-days: 3` only (schema has no semver keys). `open-pull-requests-limit: 5` per ecosystem — see `.github/dependabot.yml` |
| Agent curation — weekday light | **Weekdays 09:14 ET** | T1–T3 + Orval **O0/O1** only; **silent when queue empty**; default autonomy on that scope |
| Agent curation — Monday full | **Monday 09:14 ET** (or first working day) | Full lots + **Java BOM** + **Mobile RN** pulses (`yarn deps:monitor --strict`) + **Admin UI advisory pulse** (`npm audit --json`, reduced to distinct GHSA) + holds review; one campaign note from `TEMPLATE.md` |
| Concurrency | **One owning pass per day** | Before merge/close/hygiene PR: if concurrent merges (~30 min) or another in-flight pass → back off, report only |

**2026-10-19:** fixed **09:14 ET** weekday/Monday slot (Marc hygiene-cadence approval) so Dependabot
curation does not collide with code-scanning triage at **10:15 ET**; Monday full adds
`yarn deps:monitor --strict` in `ezkey_mobile/` so an empty Dependabot mobile queue is not treated
as “current.” Index: [`../README.md`](../README.md) § *Cadence & automation*.

Authority: skill
[`.claude/skills/dependabot-curated/SKILL.md`](../../../../.claude/skills/dependabot-curated/SKILL.md)
§§ *Cadence*, *Concurrency*, *Orval risk grid*.

### Reporting (least noise)

| Pass | Artifact |
|------|----------|
| Weekday light with activity | Append a short `## YYYY-MM-DD` section to [`daily-log.md`](daily-log.md) (append-only). Empty queue → **no write**. |
| Monday full | Always write `YYYY-MM-DD-pass-N.md` from [`TEMPLATE.md`](TEMPLATE.md). May summarize that week’s `daily-log.md` entries. |

Justification: a single rolling `daily-log.md` avoids a file per weekday and keeps README residual
out of the changelog path; Monday still owns the durable decision table.

## What we cover

Ecosystems in [`.github/dependabot.yml`](../../../../.github/dependabot.yml), plus Monday pulses that
Dependabot alone cannot prove current:

| Surface | Dependabot | Mandatory pulse |
|---------|------------|-----------------|
| Java / Maven (reactor root) | `maven` at `/` (daily + cooldown) | **Java BOM pulse** (`spring-boot.version`, parent overrides, `google-java-format`) — Monday full |
| Admin UI | `npm` at `/ezkey-admin-ui` (daily + cooldown) | Orval via **Orval risk grid** (skill); **Admin UI advisory pulse** Monday full; evaluate **separately** from mobile |
| Ezkey Mobile (Yarn 4) | `npm` at `/ezkey_mobile` (daily + cooldown) | **Mobile RN pulse** Monday full; Orval via **Orval risk grid** (separate from Admin UI) |
| SDK JS | `npm` at `/ezkey-sdk/javascript` (daily + cooldown) | — |
| Bruno CLI | `npm` at `/bruno` (weekly + cooldown) | Smoke with `./scripts/bruno-health.sh --suite g0` |
| GitHub Actions | `github-actions` at `/` (weekly); group `codeql-action` (`github/codeql-action/*`) so init/analyze bump together (#1061/#1063 failed alone; fixed by #1072) | — |
| Python CLI | `pip` at `/ezkey-cli-python` (weekly) | — |
| Compose service images | `docker-compose` at `/docker`, `/experimental-hybrid/lightsail` (weekly); local `ezkey-*` images ignored by name, because looking up a versioned local tag failed the whole job (#1670) | — |
| Admin UI Playwright | `@playwright/test` (npm group `admin-ui-playwright`) and the `playwright` test image (solo docker PR) move separately, the npm PR usually first (npm daily, docker weekly); `scripts/check-playwright-image.sh` fails CI until both match | The lockfile leads. On the red npm PR, run `./scripts/sync-playwright-image.sh` (needs network; tag and digest change together) and commit the one-line Dockerfile change. If the registry has no image for that release yet, the script says so and changes nothing: retry later. An image PR that arrives before its npm PR waits for it (the script would move the image back) |
| Delivery connectors | Reactor modules since #1278, so `maven` at `/` covers them; their Dockerfiles in the `docker` entry | Same **Java BOM pulse** as the core; licences in root `THIRD-PARTY.txt` |
| Jenkins lab plugin image | `docker` at `/ezkey-jenkins/docker` (weekly), separate from the shared docker entry. `maven` major, minor, and patch are ignored so the JDK 21 tag stays (#1664). Digest-only refresh is checked in Dependabot logs after merge. | — |

The Gradle wrapper (ignored by Dependabot in the `/ezkey_mobile/android` entry, with its `distributionSha256Sum`) and the PyYAML pin in `scripts/requirements-endoflife.txt` (no pip entry for `/scripts`) are updated by hand, with their checksums. Forgetting either fails the build loudly, never silently. The CLI CI lock `ezkey-cli-python/requirements-ci.txt` is hash-pinned the same way (`pip install --require-hashes`) for Scorecard alerts 214–216, and the existing `pip` ecosystem at `/ezkey-cli-python` recompiles it; published floors stay ranged in `setup.py` and `requirements.txt`.

**Alerts (enabled 2026-11-06, Marc's decision).** Version updates and alerts are complementary:
transitive dependencies rarely move through version-update PRs, so lockfiles also need a refresh.
Triage by **what ships**, not by GitHub's `runtime` / `development` label, which is unreliable on
the Yarn mobile lockfile: at activation, 79 of its 82 alerts were outside the React Native release
bundle (checked from Android and iOS source maps). Fix what ships first; refresh tooling lockfiles;
dismiss the rest with a written reason. Transitive overrides and the dismissal line are
[`docs/SECURITY_POSTURE.md`](../../../../docs/SECURITY_POSTURE.md) § *Transitive dependency
overrides*; the live list is § *Active overrides* below. Security-update PRs are on since the
stock was triaged (2026-11-06); they follow § *Merge lanes*.
`update-types` in an `ignore` rule filters version updates only, so a security PR can still propose
a deferred major such as TypeScript 7. It will not auto-merge. Treat it as T4 (Marc decides) and
label it `deferred:later-train` if deferred; it is not a configuration error.
An `npm audit` count is not a second queue. Reduce it with the skill § *npm audit reduction*.
The Monday **Admin UI advisory pulse** is the standing run of that reduction.
Mobile refresh recipe: `yarn up -R <alert packages> --mode=update-lockfile`, then compare the
release bundles line by line (Android and iOS). `package.json` must not move.
2026-12-03: lockfile-only `ws` 7.5.13→7.5.14 (Dependabot alert 308, GHSA-37g9-w4hg-h9qr; parents already allow `^7` / `^7.5.10`; imported by Metro and the React Native dev middleware, absent from the Android and iOS release bundles).
2026-12-08 (#1732): lockfile-only `tar` 7.5.22→7.5.24 (alert 322); both release bundles identical. The other `tar` alerts were the `mobile-tar-node-gyp` group; #1769 moved them to tar 8.1.7 and they left the register on 2026-12-11.

### Check upstream before dismissing a vulnerability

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
   The weekday recheck and the Monday full pass read each comment's `revisit` date (see
   *Dismissed-alert check* in the skill).

**Why (2026-11-06):** we were about to dismiss 16 alerts as imposed by upstream. Marc asked to check
upstream first. Bruno's default branch had already fixed or removed 12 of its 14, ahead of the next
release. ESLint and typescript-eslint had open PRs for `minimatch` 11, and the same override passed
lint on the Admin UI. Dismissing would have hidden all of it.

**Inventory (2026-12-10).** The waiting table that used to sit here drifted: the mobile `tar`
row still said it was waiting on node-gyp 13.2.0 after that release was published (it declares
`tar` `^8.0.2`), and css-what alerts 343–346 were absent. The single inventory is
[`../vulnerability-register.yaml`](../vulnerability-register.yaml). Deadlines, triggers and
dispositions live only there, so this README does not copy them. SDK `glob` alert 301
and the 22 mobile `tar` alerts left the register on 2026-12-11 after #1769 landed on
main (glob 14.0.9 via openapi-generator-cli 2.44.1; tar 8.1.7 via node-gyp 13.2.0).
Alert 335 (glob 7.2.3 via license-checker) stays `wait_upstream`. css-what mobile
alerts 344–346 were dismissed `not_used` on 2026-12-10 (revisit 2027-02-08).
css-what 343 stays open.

Bruno `csv-parse` (alert 23) left the old table on 2026-12-08: dismissed `tolerable_risk` by
maintainer decision (#1732), reassess by **2027-03-08**. The fix is a major, and Bruno CLI is
test tooling that is not shipped. That date is now the register row, not a second table.

The date on a register row is the dev-tooling SLA counted from the oldest alert of the group
([`SECURITY_POSTURE.md`](../../../../docs/SECURITY_POSTURE.md) § *Remediation SLAs*). The published
`@usebruno/*` manifests declare dependencies that their public `main` does not, so read the npm
manifest (`npm view <package> dependencies`) as well as the repository.

Update the register when an alert closes. Do not add a waiting table back here.

Admin UI `minimatch` (GHSA-g3hv-75wg-m249, alerts 260 and 289) was removed on 2026-11-30: both alerts are fixed, so the override fallback for this Monday is moot (#1597).
SDK JS `minimatch` (alert 336) was removed on 2026-12-07: the alert is fixed after #1688 (2026-12-06). Bruno `@faker-js/faker` (alert 16, patched in 10.5.0) and `uuid` (alert 1, patched in 11.1.1) were removed the same day: both are dismissed (reassess 2027-02-11).

**Maven dependency graph:** Dependabot PR updates are separate from GitHub’s Insights dependency
graph. Ezkey submits the full transitive Maven graph via
[`.github/workflows/maven-dependency-submission.yml`](../../../../.github/workflows/maven-dependency-submission.yml)
(JDK 25 + `checkstyle-config` install; `main` / `workflow_dispatch` only — not `ci-gate`).
**Automatic dependency submission** is one repo-wide toggle (Settings → Advanced Security →
Dependency graph → Automatic dependency submission); set to **Disabled** (2026-10-08) so the
dedicated workflow feeds the graph. Details:
[`docs/DEVELOPMENT.md`](../../../../docs/DEVELOPMENT.md) § Continuous Integration.

Empty Dependabot queue for Maven, mobile, or Admin UI advisories ≠ stack current on Monday.
Authority: skill `dependabot-curated` §§ *Java BOM pulse*, *Mobile RN pulse*, *Admin UI advisory pulse*.

## Orval risk grid (pointer)

**Canonical table:** skill `dependabot-curated` § *Orval risk grid* (O0–O3). Do not duplicate the
full matrix elsewhere — pin lines in Admin UI / mobile `AGENTS.md` point here and to the skill.

Summary: generated-output diff is the **primary oracle**; O0 bit-identical and O1 additive/cosmetic
are autonomous (with proportional tests); O2 needs characterization tests against the old version
first; O3 (config/shim/behavior/major) stays HITL. Exact pin, Option B (`query: { version: 5 }`
only) and Node engines pre-flight always apply. The version lives in `package.json` only.

Evidence: 2026-10-05 Admin Orval 8.32→8.39 (#658) — empty codegen diff, 112 vitest green → O0.

**springdoc-openapi 3.2.0+:** live Admin `/api-docs` marks `PagedModel*` / `PageMetadata`
properties as `required`. After `./scripts/update-specs.sh` + Admin UI `npm run generate:api`,
list call sites that cast Orval envelope unions to `PagedModel*` hit TS2352 — use
`orvalPagedBody` / `asOrvalPagedBody` in `ezkey-admin-ui` (mutator returns the page JSON body).
Companion hygiene for Dependabot `#1055`: see the springdoc 3.2.0 companion PR (do not merge
`#1055` alone without that Admin UI + spec refresh). Mobile Auth Orval path stays **O0**.

## Crypto-adjacent and ecosystem gates

- **Crypto-adjacent** (e.g. `js-sha256`, keystore / crypto / proof-token): never autonomous on a
  **major**; route to security owner (Christophe). *If it ain't broken, don't fix it.*
- **react-native-keychain 11.0.0** migrated 2026-11-17 (Marc-approved dedicated lot; the app was
  already on React Native 0.88 New Architecture). Supersedes Dependabot `#1341`: v11's TurboModule
  import needed a shared Jest mock, and `Podfile.lock` had to be regenerated. Writes, reads, and
  resets pass `cloudSync: false` explicitly (iOS non-synchronizable; `accessible` unchanged).
- **Unchanged gates:** ESLint 10 mobile (RN lint plugins; `#1007` trial 2026-10-26 stopped —
  `eslint-plugin-react` + `eslint-plugin-react-native` still call removed ESLint 10 APIs; see
  [`ezkey_mobile/docs/MOBILE_ESLINT10_JEST30_UNBLOCK_MEMO.md`](../../../../ezkey_mobile/docs/MOBILE_ESLINT10_JEST30_UNBLOCK_MEMO.md)),
  TypeScript 7 (`deferred:later-train`), RN-core / vision-camera coupled slice → HITL / defer as
  today. **Babel 8 mobile:** `/ezkey_mobile` ignores semver-major `@babel/*` until React Native
  officially supports Babel 8; RN 0.88's Metro, jest, codegen and babel preset all run Babel 7, so
  the top-level 8.x pin (#208) was unused for transforms and only mixed `@babel/runtime` 8 into
  Babel 7 output (back on 7.x in #1425). **Jest 30 mobile:** gate lifted 2026-10-26 after green `yarn test` on RN 0.87.1 (Dependabot
  `#653` integrated via hygiene PR; preset still *declares* Jest 29 deps — trust runtime evidence).

**2026-11-17:** i18next 26 to 27 and react-i18next 17 to 18 moved together on Admin UI and mobile (react-i18next 18 requires i18next >= 27.0.1; replaces Dependabot #1375, #1376, #1378, and #1379).

## Majeures / Major upgrades

Platform / runtime / base-image **line** changes are tracked in
[`../major-upgrades/`](../major-upgrades/) (`registry.yaml`). They are reviewed on the full Monday
pass in January / April / July / October (not weekday light). Light path vs dedicated issue,
`security: true` opinion-only issue on light path, and test-plan floors: the major-upgrades lane
README. Crypto/auth **library** majors on npm/Maven stay in this
Dependabot lane (T4); Gradle-ecosystem libs Dependabot ignores (#712) live in the register.
Monthly endoflife.date check:
[`.github/workflows/endoflife-check.yml`](../../../../.github/workflows/endoflife-check.yml)
(see [`../major-upgrades/`](../major-upgrades/)).

## Contents

| Path | Role |
|------|------|
| [`TEMPLATE.md`](TEMPLATE.md) | Copy for each Monday (or full) campaign |
| [`daily-log.md`](daily-log.md) | Append-only weekday light entries (dated sections) |
| `YYYY-MM-DD-pass-N.md` | Dated Monday / full instance (lots table + validation evidence) |
| [`2026-12-14-pass-1.md`](2026-12-14-pass-1.md) | Monday full 2026-12-14 (propose-only; RN 0.89 GA lot) |
| [`2026-12-21-pass-1.md`](2026-12-21-pass-1.md) | Monday full 2026-12-21 (propose-only; Boot 4.2.1 + Admin UI semver advisory) |
| [`handoff-centralize-core-pins.md`](handoff-centralize-core-pins.md) | Implemented on `hygiene/java-dependency-pins`: Tink / ShedLock / ipaddress now parent-pinned |

## Standing deferrals (`deferred:*`)

PRs labeled **`deferred:later-train`** or **`deferred:rn-upgrade`** (any `deferred:*`) are **out of
routine lot HITL**. Cold agents list them once under *Already deferred — skip HITL*, then triage
only unlabeled (or non-deferred) Dependabot PRs. The peel skips **both** labels.

### `deferred:later-train`

| PRs | Topic | Re-evaluate when |
|-----|--------|------------------|
| `#337`, `#498`, `#347` | TypeScript 7 (SDK + Admin UI group + migration idea) | TS **7.1.2** is npm `latest` (GA); hold remains until **typescript-eslint** peers admit TS 7.x (still `<6.1.0` on 8.76.0). Not routine weekday/Monday lots — see [`2026-12-21-pass-1.md`](2026-12-21-pass-1.md) |

Note: Dependabot `#450` (Admin UI TS 7 group) was superseded/closed when `#498` opened; keep `#498`
in the standing set. See empty-queue pass [`2026-09-21-pass-1.md`](2026-09-21-pass-1.md).

Unlike the RN platform lot (versions can land outside Dependabot PRs), these **open PRs** remain
the visible backlog until the TypeScript 7 bump actually merges — do not replace them with an
issue while the Dependabot PRs stay open.

To park a new later-train disruptor: comment + `gh pr edit <n> --add-label deferred:later-train`.

### `deferred:rn-upgrade`

| Tracker | Topic | Status / re-evaluate when |
|---------|--------|---------------------------|
| `#627` | RN 0.87 platform lot closeout (ex-`#582`–`#585`) | **Closed 2026-11-06.** Versions had already landed. Pixel smoke recorded on the #1241 debug build (screen pass, admin.community re-enrollment, login) |

As of 2026-09-26: Dependabot PRs `#582`–`#585` were **closed without merge** (Dependabot
supersede 2026-09-22) after chantier F landed the versions otherwise. Residual human closeout is
**issue `#627`**, not those PRs — do not reopen them.
**2026-11-06:** Pixel smoke recorded on the #1241 debug build (Marc, Pixel 7 Pro): screen pass, admin.community re-enrollment, and login succeeded. `#627` closed. The "still pending" lines below are the notes from those earlier passes.
**2026-09-28 hebdo:** active Dependabot queue empty (only deferred `#337`/`#498`); `#627` Pixel
smoke still pending — see [`2026-09-28-pass-1.md`](2026-09-28-pass-1.md).
**2026-10-05 hebdo:** Lots A–D squash-merged (Maven + Admin/SDK + mobile tooling/runtime); held
`#647` (Admin Orval T4) and `#653` (Jest 30 / RN Jest 29 gate) comment-only; `#627` Pixel smoke
still pending (next Play AAB after `#650`/`#651`) — see [`2026-10-05-pass-1.md`](2026-10-05-pass-1.md).
**2026-10-12 Monday full (trial-week review):** merged `#732`/`#733`/`#734` + hygiene `#759`
(supersedes `#735` license-snapshot companion); held `#717`/`#718` (post-`#702`) and T4/gates;
`#627` Pixel smoke still pending — see [`2026-10-12-pass-1.md`](2026-10-12-pass-1.md).
**2026-10-26 Monday full:** merged `#1001`/`#1002`/`#1003`/`#1004` + hygiene `#1026`
(supersedes `#1005`/`#1006` license-snapshot companion); held `#1007` (eslint 10) and standing
T4/crypto/gates (`#870`/`#878`/`#929`/`#767`/`#653`); Boot 4.1.2 HITL; `#917` DRAFT residual;
`#627` Pixel smoke still pending — see [`2026-10-26-pass-1.md`](2026-10-26-pass-1.md).
**2026-10-26 Marc go (mobile tooling hygiene):** ESLint 10 (`#1007`) **stopped** — key plugins
`eslint-plugin-react` / `eslint-plugin-react-native` incompatible; Jest 30 + `@types/jest` 30
(`#653`) **landed** after 42/323 green without test rewrites — memo
[`MOBILE_ESLINT10_JEST30_UNBLOCK_MEMO.md`](../../../../ezkey_mobile/docs/MOBILE_ESLINT10_JEST30_UNBLOCK_MEMO.md).
**2026-11-02 Monday full:** Dependabot queue **empty** (0 open); no merges. Java BOM **4.1.2**
current; Mobile RN pulse observation-only (hold). **HITL Marc:** Dependabot version-update jobs
stopped since 2026-10-30 — see [`2026-11-02-pass-1.md`](2026-11-02-pass-1.md).
**2026-11-09 Monday full:** queue was live again (11 open at start). Merged `#1290` `#1291`
`#1293` `#1289` `#1304`. The 2026-10-30 blanket mobile hold is lifted for mobile tooling T1–T3;
RN-core, vision-camera, and crypto majors stay non-autonomous. `#1291` needed `gh pr merge --admin`
after an owner approval left the ruleset blocking the github-actions license commit — that
**bypassed** the ruleset; do not repeat without an explicit go. `#1288` (Conscrypt 2.9.0) is
ci-gate green at `c743b97c` and stays unmerged (Pixel smoke + Marc's go). See
[`2026-11-09-pass-1.md`](2026-11-09-pass-1.md).
**2026-11-16 Monday full:** started at 2 open (`#1341` keychain 11, `#1339` jsdom 31), both held.
During the pre-PR recheck Dependabot opened `#1372`–`#1378`; auto-merge squash-merged `#1373`
(`c8aadf7c`) and `#1372` (`657cedc27`). This pass merged nothing. Java BOM **4.1.2** still current.
Alerts API 403. See [`2026-11-16-pass-1.md`](2026-11-16-pass-1.md).

**2026-10-19 Monday full (rerun):** merged Maven #868/#853, Admin UI #869/#871/#873/#875/#855 + Orval #872 (O0) + #874/#876/#822/#885, mobile lot via hygiene #913 (supersedes #879–#884); held #870 (Tink → Christophe), #877 (react without react-dom), #878 (RN 0.88 line), #767, #717 (post-#702 decision), gates #779/#653; `#627` Pixel smoke still pending — see [`2026-10-19-pass-1.md`](2026-10-19-pass-1.md).

Routine peel still skips any PR labeled `deferred:rn-upgrade`. To park *future* RN-coupled mobile
deps until a line bump: comment + `gh pr edit <n> --add-label deferred:rn-upgrade`.
The semver-major ignore on `@react-native-community/cli*` in `/ezkey_mobile` (CLI 21 targets RN `^0.89`; reference `#1415`, closed unmerged) was lifted with the RN 0.89 migration block (`#1835`): `react-native`, CLI 21 and `@react-native/community-cli-plugin` (now an explicit devDependency, no longer auto-detected) move together in the `mobile-rn-core` group. **2026-12-14:** RN **0.89.0** was GA; the T4 HITL lot in `2026-12-14-pass-1` proposed that migration. **2026-12-15 / 2026-12-18:** `#1835` landed RN **0.89.0** and `#1917` landed **0.89.1** on `main` (vision-camera / nitro stayed at their then-latest; worklets has a new 0.14.2 patch in the 2026-12-21 pulse). Do not reopen `#1415`.

**Process rule:** when Dependabot closes a deferred lot (supersede / recreate) but human
validation remains, open a tracking **issue** (like `#627`) so residual work stays visible — open
PRs alone are not enough after supersede.

## Preferred posture (lots without duplication)

**Default apply path:** triage into risk lots, then **merge the existing Dependabot PRs** in that
lot (individually, after CI / local validation for the lot). That closes GitHub PRs as you go and
avoids duplicate open PRs.

**Hygiene-branch path** (re-apply bumps onto `hygiene/dependabot-…`): only when the operator wants
a single reviewable PR with companion fixes, or when Dependabot branches cannot merge cleanly.
After the hygiene PR lands on `main`, **close superseded Dependabot PRs** with a short
“already integrated via #NNN” comment — they will not auto-close.

**Autonomous validation:** weekday light defaults to autonomy on T1–T3 + Orval O0/O1. Monday full
remains HITL-by-default unless the operator opts in (skill § *Autonomous validation mode*).
Autonomy means the agent owns the closeout ladder and evidence; it does **not** mean inventing a
second integration path by default.

## Cursor Cloud — `GH_TOKEN` vs read-only `gh`

A cold Cloud Agent will see a harness line that `gh` is **read-only**. That refers to the default
agent identity (`cursor` / `ghs_`) and to creating *the agent's own* PRs (`ManagePullRequest`).
The operator PAT is a **separate** env var, `GH_TOKEN`, injected as a Cursor environment secret
(not in `.cursor/environment.json`). When it is present, `gh` authenticates as `mgagp` and **can**
squash-merge, comment, and close Dependabot PRs.

**Probe (agents, never print the value):** `test -n "${GH_TOKEN:-}" && gh auth status`

Do not treat a missing MCP GitHub server, or the harness read-only sentence, as “PAT absent.”
Campaign `2026-09-15-pass-1` stumbled on that: the secret was injected; the agent still opened a
hygiene branch and deferred Dependabot closeout.

### Operator kickoff (paste-ready)

Weekday light:

```text
dependabot-curated, weekday light, autonomous.
GH_TOKEN write authorized: squash-merge Dependabot PRs; comment/close superseded PRs after a hygiene PR lands.
```

Monday full (HITL default):

```text
dependabot-curated, Monday full.
GH_TOKEN write authorized: squash-merge Dependabot PRs; comment/close superseded PRs after a hygiene PR lands.
```

Monday full with autonomy waiver:

```text
dependabot-curated, Monday full, autonomous.
GH_TOKEN write authorized: squash-merge Dependabot PRs; comment/close superseded PRs after a hygiene PR lands.
```

The last sentence is the explicit write waiver the Cloud harness asks for. Without it, a cold
agent may still pick the hygiene-branch exception even though `GH_TOKEN` is in the environment.

## Java BOM pulse (Monday full, not optional)

Dependabot Maven updates **declared** POM versions. It does not inventory Boot-managed transitives
(Hibernate, Spring Framework, Spring Security, Flyway, …). Those move only with
`spring-boot.version`. An empty Maven PR queue is not proof that Java is current — the
`open-pull-requests-limit` is **5** per ecosystem.

On every Monday-full `dependabot-curated` pass the agent must:

1. Compare root `spring-boot.version` to the latest **same-minor** Boot release.
2. If newer and no Dependabot PR exists, propose a hygiene-branch lot (closeout as T3 runtime).
3. Do not restore the removed SEC-019 pins (`logback.version`, `jackson-bom.version`,
   `jackson-2-bom.version`). They were removed on 2026-11-13. `caffeine.version` was dropped
   on 2026-11-30 once Boot 4.2.0 managed the same 3.3.1. A new pin follows the rule under § *Active overrides*.
4. Check `google-java-format.version` (Spotless nested pin; Dependabot typically misses it).
   Bump only when Spotless, JDK compatibility, or a real formatter bug requires it (T2 tooling).
   **Current pin `2.0.0` (adopted 2026-11-02 hygiene trial):** keep cleanup default on; Spotless
   3.10.4 needs no bump for that pin; blame-ignore the mechanical reformat commit. Refs
   [#1136](https://github.com/mgagp/ezkey/pull/1136).

**Boot 4.1.2 (2026-10-26, replaces Dependabot [#1031](https://github.com/mgagp/ezkey/pull/1031)):**
dropped parent `postgresql.version` / `tomcat.version` SEC-019 overrides — Boot BOM already
manages **42.7.14** / **11.0.27**. Kept `logback` 1.6.5 (and jackson / caffeine ahead pins)
at that bump. Logback and both Jackson pins were removed on 2026-11-13. `caffeine.version` was dropped on 2026-11-30 when Boot 4.2.0 managed the same 3.3.1.
Dependabot `#1031` `backend` failed resolving Spotless plugin transitive
`commons-codec:1.22.1` (`PluginResolutionException`) — same Maven Central flake family as
[#939](https://github.com/mgagp/ezkey/issues/939); hygiene PR retries the bump without pinning
codec. Provenance: Monday pulse [`2026-10-26-pass-1.md`](2026-10-26-pass-1.md).

Do **not** add Docker image tags to this pulse unless the operator asks. Tink / ShedLock /
ipaddress now follow parent properties (see
[`handoff-centralize-core-pins.md`](handoff-centralize-core-pins.md)).
When Docker image PRs are in scope: **keep** the Maven image on `-eclipse-temurin-25` (project JDK =
25 LTS; Marc 2026-10-12). Dependabot docker `ignore.versions` for `maven` used (#764) Bundler
ranges `">= 3.9.26, < 3.9.29"` / `3.10.*` / `4.0.*` (JDK 26–28 on those Maven lines). Tag
`3.9-eclipse-temurin-N` maps to comparable `3.9.N` via dependabot-core
[tag.rb](https://github.com/dependabot/dependabot-core/blob/main/docker/lib/dependabot/docker/tag.rb)
`WORDS_WITH_BUILD` (see skill § Java BOM pulse). Fallback: close stray non-LTS Temurin PRs with
`@dependabot ignore this version`. Shell globs in docker `versions` fail the
`.github/dependabot.yml` check (#762). Widened after #1614 (JDK 25 LTS; `3.10.0-eclipse-temurin-27` folds to `3.10.0.27`, which is below #764's `>= 3.10.26`): each Maven slot is its own Bundler interval so the last segment is Temurin N>=26, kept to a short list after the exhaustive 1,163-range version failed Dependabot's config validation (#1626 follow-up): major-only 3, floating 3.9–3.12, patches 3.10.0–3.10.9 and 3.11.0–3.11.9; extend one line per new Maven line, `eclipse-temurin` uses `>= 26`, and Temurin 25 tags (including Maven 3.9.x/3.10.x) stay allowed. Align Playwright
`mcr.microsoft.com/playwright:vX.Y.Z-noble` with the Admin UI lockfile `@playwright/test`
version — do not jump the image ahead of npm. How: row *Admin UI Playwright* of the table above.

Authority: skill `dependabot-curated` § *Java BOM pulse*. Provenance: Boot 4.1.1 pass
[`2026-08-21-pass-1.md`](2026-08-21-pass-1.md) (hygiene branch; no Dependabot PR).

## Mobile RN pulse (Monday full — parity with Java BOM pulse)

Dependabot npm at `/ezkey_mobile` (Yarn 4) opens grouped PRs for declared bumps. It does not
replace the mobile stack inventory. Groups:

| Group | Intent |
|-------|--------|
| `mobile-tooling` | Prettier / Husky / lint-staged / TypeScript / Babel **only**. Excludes `eslint`, `eslint-*`, `@eslint/*`, `jest`, `@types/jest` so gated majors stay **ungrouped** (solo PRs). Provenance: #581 closed after HITL — that group had bundled ESLint 10 + Jest 30 with safe Babel patches. |
| `mobile-rn-core` | `react` / `react-native` / presets / CLI / test-renderer types |
| `mobile-vision-camera` | VisionCamera + worklets + nitro family (coupled with RN) |
| `mobile-navigation` | `@react-navigation/*` |

**`orval` is not grouped** — solo PRs, classified by the **Orval risk grid**, exact pin (no caret).

**Standing policy — mobile ESLint / Jest:** leave them ungrouped. ESLint 10 remains an
ecosystem gate (RN lint plugins; `#1007` stopped 2026-10-26). Jest 30 is landed on the app
(`#653`); keep Jest ungrouped so further majors stay visible — do not fold eslint/jest into
`mobile-tooling`.

On every Monday-full `dependabot-curated` pass the agent must:

1. Record declared `react` / `react-native` / key coupled libs from `ezkey_mobile/package.json`.
2. Run `yarn deps:monitor` (or `node scripts/dependency-monitor.mjs`) from `ezkey_mobile/` and
   capture actionable vs ecosystem-gated deferred (ESLint 10, Jest 30, TS7) plus high audit in
   the campaign note. Empty Dependabot mobile queue ≠ stack current.
3. Peel Dependabot mobile PRs under T1–T4 / Orval O0–O3. If no mobile PRs but the monitor shows
   actionable upgrades, propose lots from the pulse (hygiene-branch only when no PR exists).
4. Escalators: RN-core coupled slice = T3 minimum (major RN line → T4 HITL); vision-camera /
   worklets / nitro stay coupled with RN (never silent-batch with tooling); Orval = risk grid +
   generate + unit tests. Who merges: § *Merge lanes* (patches merge themselves, minors of
   RN-core / vision-camera wait for Marc).

Authority: skill `dependabot-curated` § *Mobile RN pulse*.

## Admin UI advisory pulse (Monday full)

Dependabot version updates at `/ezkey-admin-ui` move declared dependencies. A transitive module
stays put while its parents reject the patched range, so the PR queue can be empty while
`npm install` still prints a vulnerability count. That count lists every ancestor of the advisory.
`npm audit fix --force` will offer a downgrade when that is what clears the count.

On every Monday-full `dependabot-curated` pass the agent must:

1. From `ezkey-admin-ui/`, run `npm audit --json` and apply the skill § *npm audit reduction*:
   one row per GHSA + package. `package-lock.json` and `yarn.lock` for the same GHSA are one
   advisory and two manifests.
2. Match each row to a group in the vulnerability register. Record GHSA, package, manifests,
   severity, and the match (including the `next_recheck` date) or **new** in the campaign note.
3. Propose a lot only for a **new** GHSA or a group whose `next_recheck` date is this Monday.
   A date still ahead stays waiting. The ancestor count is not a lot.

Weekday light does not run this pulse. If the operator brings an `npm audit` count mid-week, apply
the same reduction and answer from the register.

Triage by **what ships**. A moderate advisory that lives only on the lint toolchain stays a
recorded register row until its `next_recheck` date. This pulse is not a CI gate.

Authority: skill `dependabot-curated` § *Admin UI advisory pulse*. Provenance: 2026-11-13,
`npm install` reported 10 moderate for GHSA-g3hv-75wg-m249 (`minimatch`), already waiting that
day (alerts 260 and 289, later fixed).

## Active overrides

Registry for the posture in
[`docs/SECURITY_POSTURE.md`](../../../../docs/SECURITY_POSTURE.md) § *Transitive dependency
overrides*. **2026-11-13, Marc:** an override is a dated exception. Upstream and a Dependabot
parent bump are the default. Patch or minor only. Expiry at most **90 days**. At most **5** per
manifest and **10** in the repo. Above either cap, Marc decides.

A pin only comes back with an advisory (GHSA), a reason and an issue number, never just to be
ahead of the BOM.

The Monday full pass reads this table even when no Boot bump landed: drop a row whose parent
has caught up, and flag a row with no expiry or a past expiry. A CI warning for a missing
expiry, a past expiry, or a cap breach is a follow-up. It is not implemented here.

**Cap check (2026-11-13, Marc; Admin UI count updated in #1348).** The cap stays **5** per
manifest and **10** in the repo. Pins that are not security pins sit outside it. The Admin UI
manifest has **0** active overrides: #1348 removed the six obsolete pins. SEC-019 (logback,
Jackson 3, Jackson 2) was removed on 2026-11-13 (#1349): Boot 4.1.2 covers the original CVEs,
and no active GHSA or OSV advisory applies to the Boot-managed versions. `caffeine.version`
was dropped on 2026-11-30 (Boot 4.2.0 manages 3.3.1).

Dismissal lines use the shape validated by Security review 2026-12-10 (owned by the posture doc):

```text
<Reason>: <fact path:line>; <why not exploitable or not shipped>; proof <sha256 sourcemap/bundle | commit | n/a>; revisit <YYYY-MM-DD>[ or <machine-observable condition>]; ref <triage YYYY-MM-DD / #NNN>
```

The date is mandatory and is the deadline. A condition must be machine-observable. For
`not_used`, proof is the sha256 of the release bundle or sourcemap plus the commit. Past
280 characters, the condition moves to the register and the date stays in the comment.

GHSA ids are from the GitHub Advisory Database (`gh api /advisories`, 2026-11-13). **none**
means no current advisory for that pin. Boot-managed versions cited below are the manifests on
`02f683b99`.

### Admin UI npm (`ezkey-admin-ui/package.json` `overrides`)

**0 active overrides.** #1348 (2026-11-13) removed the block. This file has no removed-overrides
history, so the six rows stay here with status **Removed**. They are not live pins and they do
not count toward the cap. `npm install` left `package-lock.json` unchanged; each resolved
version stayed at or above its advisory floor (`linkify-it` was already absent).

| Pin | GHSA | Blocking parent | Removal condition | Expiry | Status | Owner |
|---|---|---|---|---|---|---|
| `brace-expansion` 5.0.12 | [GHSA-q2hr-2g5m-vwhr](https://github.com/advisories/GHSA-q2hr-2g5m-vwhr) (`>= 4.0.0, < 5.0.12`) | `minimatch` `^5.0.8` already allows 5.0.12 | Parent range already includes the fix. | none | Removed (#1348) | Marc, `9f641bfba` (2026-08-10) |
| `fast-uri` 3.1.9 | [GHSA-333x-w4r6-6crp](https://github.com/advisories/GHSA-333x-w4r6-6crp) (`>= 3.0.0, < 3.1.9`) | `ajv` `^3.0.1` (production path). The range resolves to 3.1.9 | The parent range already resolves to the patched release. | none | Removed (#1348) | Marc, `9f641bfba` (2026-08-10) |
| `js-yaml` 4.3.2 | [GHSA-2883-xcg3-v3hh](https://github.com/advisories/GHSA-2883-xcg3-v3hh) (`>= 4.0.0, < 4.3.2`) | `orval` already depends on `js-yaml` 4.3.2 exactly | Override has no effect. First added as 4.2.0 in `470ccbf28` (2026-06-16, closes #220). | none | Removed (#1348) | Marc, `470ccbf28` |
| `linkify-it` 5.0.2 | [GHSA-v245-v573-v5vm](https://github.com/advisories/GHSA-v245-v573-v5vm) (`<= 5.0.1`). The package is no longer in the lockfile. | none — no `linkify-it` entry in `ezkey-admin-ui/package-lock.json` | Dead override. | none | Removed (#1348) | Marc, `9f641bfba` (2026-08-10) |
| `browserslist` 4.28.9 | none | `@babel/helper-compilation-targets` `^4.24.0` | Exact pin, not a security pin. | none | Removed (#1348) | Marc, `c5baf0d11` (2026-09-14) |
| `baseline-browser-mapping` 2.11.23 | [GHSA-w5vr-8v7q-w6rv](https://github.com/advisories/GHSA-w5vr-8v7q-w6rv) (`>= 2.0.0, < 2.11.0`) | `browserslist` `^2.11.20` already allows a patched release | Parent range already includes the fix. | none | Removed (#1348) | Marc, `c5baf0d11` (2026-09-14) |

### Pins ahead of Boot / compatibility (outside the cap)

No parent pin remains ahead of the Boot BOM. SEC-019
was the July 2026 security-challenge set (PostgreSQL, Logback, Jackson, Tomcat; see
[`docs/SECURITY_CHALLENGE_REPORT_2026-07.md`](../../../../docs/SECURITY_CHALLENGE_REPORT_2026-07.md)
§ SEC-019). PostgreSQL and Tomcat were dropped when Boot 4.1.2 already managed 42.7.14 and
11.0.27 (#1031, #939). **2026-11-13 (Marc):** logback, Jackson 3, and Jackson 2 were removed
(#1349). Boot 4.1.2 covers the original CVEs (CVE-2026-13006, CVE-2026-59889). No active GHSA
or OSV advisory applies to the Boot-managed versions (logback 1.5.38, Jackson 3 3.1.7, Jackson 2
2.21.7). **2026-11-30 (Marc):** dropped `caffeine.version` because Spring Boot 4.2.0 manages caffeine 3.3.1, so the parent pin was redundant (#1601).

| Pin | GHSA | Blocking parent | Removal condition | Expiry | Status | Owner |
|---|---|---|---|---|---|---|
| `logback.version` (removed; was 1.6.6 on `logback-classic` / `logback-core`) | none | Spring Boot BOM 4.1.2 manages 1.5.38 | Boot 4.1.2 covers the original CVEs; no active GHSA or OSV advisory on the Boot-managed versions. | none | Removed (#1349), 2026-11-13 | Marc, `0319fcd18` (2026-07-16) |
| `jackson-bom.version` (removed; was 3.3.0 on `tools.jackson` `jackson-bom`, `jackson-databind`, and `jackson-core`) | none | Spring Boot BOM 4.1.2 manages 3.1.7 | Boot 4.1.2 covers the original CVEs; no active GHSA or OSV advisory on the Boot-managed versions. | none | Removed (#1349), 2026-11-13 | Marc, `0319fcd18` (2026-07-16) |
| `jackson-2-bom.version` (removed; was 2.23.0 on `com.fasterxml.jackson` `jackson-bom`, `jackson-databind` 2.23.0, and `jackson-annotations` 2.23) | none | Spring Boot BOM 4.1.2 manages 2.21.7 (`jackson-annotations` 2.21) | Boot 4.1.2 covers the original CVEs; no active GHSA or OSV advisory on the Boot-managed versions. | none | Removed (#1349), 2026-11-13 | Marc, `0319fcd18` (2026-07-16) |
| `caffeine.version` (removed; was 3.3.1) | none | Spring Boot BOM 4.2.0 manages 3.3.1 | Boot 4.2.0 manages the same version the pin held, so the override was redundant. | none | Removed (#1601), 2026-11-30 | Marc, `cf4144f4b` (2025-10-03) |

## Related

- Hygiene index: [`../README.md`](../README.md)
- Keyword contract: root [`AGENTS.md`](../../../../AGENTS.md) § Dependabot curated
- Skill: [`.claude/skills/dependabot-curated/SKILL.md`](../../../../.claude/skills/dependabot-curated/SKILL.md)
- Dependabot config: [`.github/dependabot.yml`](../../../../.github/dependabot.yml)
- Hygiene vs program: [`../../methodology/decisions/2026-06-06-methodological-closeout-vs-code-hygiene.md`](../../methodology/decisions/2026-06-06-methodological-closeout-vs-code-hygiene.md)
- Sibling lanes: [`../react-doctor/`](../react-doctor/), [`../java-doctor/`](../java-doctor/)

## Closeout reminder (pins / install / codegen)

When a pass merges Orval or another **exact-pin** / codegen dependency, the campaign note or
daily-log section must cover Node engines pre-flight, exact pin preservation, `AGENTS.md` pin
sync, workspace install, and regenerate — see skill `dependabot-curated` § *Pin, install, and
codegen hygiene*. This is not part of `doctor-curated`.
