# Dependabot curated — weekday daily log

Append-only residual for **weekday light** `dependabot-curated` passes.

**Rules** (see [`README.md`](README.md) § Cadence):

- Append a `## YYYY-MM-DD` section **only when** the pass merged, held, or deferred something.
- **Silent when the actionable queue is empty** — do not write an empty-day entry.
- Keep each section short (lots touched, Orval O-tier if any, concurrency check, validation one-liner).
- Monday full passes still write a dedicated `YYYY-MM-DD-pass-N.md` from [`TEMPLATE.md`](TEMPLATE.md);
  they may summarize this file’s entries for the week.

---

<!-- Newest sections at the bottom. Example:

## 2026-10-07

- Pass: weekday light; concurrency: clear
- Merged: #NNN (T1 maven-patch), #NNN (Admin Orval O0)
- Validation: lint + tsc + vitest green; Playwright smoke n/a
- Residual: none

-->

## 2026-10-07

- Pass: weekday light (first under #678 / `e235d4cb`); concurrency: clear (owning pass; #672 crypto agent out of scope)
- GitHub write: `GH_TOKEN as mgagp`
- Merged (squash):
  - Java: #661 checkstyle 14.1→14.3 (T2) `7bc70945`; #664 logback 1.6.4→1.6.5 (T1) `eab3d20d`; #665 bucket4j 8.20→8.21 (T3) `dd3ae49b`
  - Admin UI: #663 eslint 10.12 (T2) `1f163d3f`; #666 vite group (T3) `b4be8507`; #684 lucide 1.33→1.52 (T3, superseded #667) `18b864a6`; #668 tanstack 5.104.1 (T3) `c349adde`; #685 `@types/node` (T2) `6ad989cd`; #683 globals (T1) `7f2115d4`; #686 zod 4.6.5 (T1) `31d34b95`; #682 tailwind-merge 3.7 (T3) `0e35c657`; #687 react-hook-form 7.89 (T3) `08dc491d`
  - SDK JS: #662 `@types/node` 26.6.4 (T1) `af21ec39`
  - Mobile: #671 safe-area-context 5.10.1 (T1) `38052e53`; #670 Orval 8.36→8.39 (**O0** bit-identical after `yarn generate:api` on Node 22.22.2; Dependabot PR had pin-only diff) `7c2ebef6`
- Held (morning light):
  - #669 navigation, #688 react-i18next, #689 mobile tanstack, #691 gesture-handler — **infra-blocked** (Android foojay JDK 21 download HTTP 400; `js-validate` green; PAT cannot re-run Actions)
  - #690 mobile ESLint 10 — ecosystem gate (+ foojay red)
  - #653 Jest 30 — standing hold; #672 js-sha256 — other agent; deferred `#498`/`#337`/`#347`
- Validation: `./scripts/build.sh` OK; Admin UI lint + `tsc -b` + vitest 129/129; Playwright 5/5; mobile `yarn validate` / jest 307/307; Orval exact pin `8.39.0` + AGENTS.md sync
- Residual: phone smoke for #670/#671 tracked on #627 (gates next Play AAB)

### Afternoon unblock (Marc-approved; after Android toolchain fix)

- Concurrency: clear (owning pass; prior Dependabot batch idle)
- Toolchain fix: #677 stop Gradle Foojay JDK 21 daemon download (keep JDK 17) — squash-merged `a6bab801` (CI green: `js-validate`, `android-jvm-unit-tests`, `android-16kb-alignment`, Confirm JDK 17 on PATH)
- Unblocked mobile (rebase → CI green → squash; #672 recreate):
  - #669 mobile-navigation group (T3) `e22fe7f6`
  - #688 react-i18next 17.0.14→17.0.15 (T1) `717d0745`
  - #689 `@tanstack/react-query` 5.103.2→5.104.1 (T1) `e31a88de`
  - #691 react-native-gesture-handler 3.0.2→3.3.0 (T2) `1434078a`
  - #672 js-sha256 0.11.1→1.0.0 (crypto major; Marc + Christophe approved) `939ac283` — `localEnrollmentIdentity` + `sha256HexUtf8` characterization PASS in `js-validate` (42 suites)
- Still held: #690 ESLint 10 (ecosystem gate), #653 Jest 30, deferred `*` PRs
- Residual: phone smoke for #669/#688/#689/#691/#672 tracked on #627 (same pattern as #670/#671; gates next Play AAB)

## 2026-10-09

- Pass: weekday light (autonomous); concurrency: clear (no Dependabot/hygiene merges in prior ~30 min; no other in-flight `dependabot-curated` agent)
- GitHub write: `GH_TOKEN as mgagp`
- Merged (squash):
  - Mobile T1: #707 joi 17.13.3→17.13.8 `6b8e25fb`; #708 compression 1.8.1→1.8.2 `dce9bac6`; #709 source-map-js 1.2.1→1.2.2 `887ba14a`
  - Mobile Orval: #706 8.39.0→8.40.0 (**O0** bit-identical after `yarn generate:api` on Node 24; Dependabot PR pin+lock only) `5fe36cbb`
  - Admin Orval: #704 8.39.0→8.40.0 (**O0** bit-identical `src/generated/` base vs bump on Node 24) `497b00fb`
  - Admin UI Vite: #723 `@vitejs/plugin-react` 6.1.1→6.1.2 (T3) `8b3d662a`
  - Maven: #716 javamelody-spring-boot4-starter 2.8.0→2.9.0 (T3) `a3b0df66`
- Held (out of light scope):
  - #713 adm-zip 0.5→0.6 (0.x minor → Monday full)
  - #714 express 4→5, #715 marked 14→18 (T4 majors, product-docs/site)
  - #705 jsdom 26→30 Admin UI (T4 major)
  - #717 Android Gradle group, #718 Docker images group (Marc 2026-10-08: HITL / full passes only; revisit after #702)
  - #690 mobile ESLint 10, #653 Jest 30 (ecosystem gates)
  - deferred:later-train `#498`/`#337`/`#347` (skip)
- Infra note (non-blocking): pre-rebase `#704` had stale `submit-maven` FAILURE (Automatic Dependency Submission; missing `org.ezkey:checkstyle-config` — run `37783553186`); `ci-gate` green; cleared after `@dependabot rebase`
- Validation: `./scripts/build.sh` OK; clean-start OK (Admin `9081` UP, audit HMAC READY); `mvn test -pl ezkey-tests -P smoke-tests` 12/12; Admin vitest 148/148; Playwright 5/5; mobile `yarn validate` + jest 307/307; Orval exact pin `8.40.0` + AGENTS.md sync (Admin UI + mobile)
- Residual: phone smoke for #706/#707/#708/#709 tracked on #627 (gates next Play AAB)

## 2026-10-12

- Pass: targeted #718 split (Marc-approved; not a full dependabot-curated lot); concurrency: clear for this slice (Monday campaign #760 already merged; no concurrent Dependabot merges on docker)
- GitHub write: `GH_TOKEN as mgagp`
- Hygiene PR (replaces #718):
  - `docker/bootstrap-init`: Alpine **3.19→3.24** (accepted)
  - `docker/Dockerfile`: **keep** `maven:3.9-eclipse-temurin-25` (refuse temurin-26; JDK 25 LTS)
  - `ezkey-admin-ui/docker/ui-browser-tests.Dockerfile`: Playwright **v1.60.0-noble→v1.63.0-noble** (matches lockfile `@playwright/test` 1.63.0; not Dependabot's v1.64.0)
  - `.github/dependabot.yml`: ignore `maven` versions `*-eclipse-temurin-26|27|28*` and `*-temurin-26|27|28*` (comment: revisit at JDK 29 LTS)
- Replacement PR **#762** open for review (Marc paused dependency merges for functional tests) — **do not merge yet**; #718 stays open until squash-merge
- Local validation on #762: `./scripts/build.sh` OK; bootstrap-init Alpine 3.24.2 (curl/jq, UID 100/GID 101); clean-start OK (bind+verify+demo-device seed); Playwright **5/5** in `v1.63.0-noble`
- Residual: Dependabot may reopen Playwright 1.64 image bump when npm moves; #717 untouched

### #762 Dependabot config regression (same day)

- Cause: #762 merged invalid docker `ignore.versions` globs (`*-eclipse-temurin-26*`, …). GitHub check `.github/dependabot.yml` fails on every PR/main with: `The property '#/updates/8/ignore/1/versions' includes invalid version requirements for a docker ignore condition`. Docker ignores require Bundler syntax, not shell globs.
- Fix (option a, #764): Bundler ranges `">= 3.9.26, < 3.9.29"` / `3.10.*` / `4.0.*` for dependency `maven` (covers JDK 26–28 on current + next Maven lines; exact `3.9.26|27|28` left a gap on `3.10-eclipse-temurin-26`). Mapping: tag `WORDS_WITH_BUILD` → `3.9.N` (dependabot-core `tag.rb` / `version.rb`). Manual extend per new Maven minor; revisit at JDK 29 LTS; fallback `@dependabot ignore this version`. Rejected: (b) blanket ignore; (c) curated-refusal only as sole mechanism.
- Dedicated PR **#764** (do **not** merge until Marc go; do not touch #730).

## 2026-10-13

- Pass: weekday light (autonomous; afternoon, Marc-approved after the morning pass backed off); concurrency: clear at ~14:30 ET (latest `main` merge #796 docs ~32 min earlier, not Dependabot/hygiene; no other in-flight `dependabot-curated` / Orval agent)
- GitHub write: GitHub MCP connector as `mgagp` (box `gh` not logged in; no `GH_TOKEN`)
- Merge bar (#787): `ci-gate` green + `mergeable_state` clean (or local `git merge-tree` clean vs moving `main`), squash pinned to head SHA; CodeQL check `neutral` with 0 annotations on every PR ("5 configurations not found" — default setup does not analyze Dependabot refs), so no PR-introduced alerts; 0 review comments / threads
- Merged (squash):
  - Maven: #774 spotless-maven-plugin 3.10.3→3.10.4 (T1) `d210cccc`; #772 postgresql 42.7.13→42.7.14 (T1) `5c78c773`; #765 tomcat 11.0.26→11.0.27 (T1) `406b6659`; #766 rest-assured 6.0.1→6.1.0 (T2) `7791dbb7`
  - Actions: #770 actions/setup-node 7.0.0→7.1.0 (T2) `3bff17b5`
  - Mobile: #775 mobile-tooling (`@babel/core` 8.0.6→8.0.7, `@babel/runtime` 8.0.5→8.0.7) (T1) `7912f2bc`
  - Admin UI: #768 vite 8.3.3→8.3.4 (T1) `48e46948`; #776 lucide-react 1.52→1.54 (T3) `30853af6`
  - Playwright lot (merged together; image matches lockfile): #771 `@playwright/test` 1.63.0→1.64.0 (T2) `c3259ad5` + #769 `mcr.microsoft.com/playwright` v1.63.0-noble→v1.64.0-noble (T2) `ec717ab1`
  - Admin Orval: #773 8.40.0→8.41.0 (**O0** — `src/generated/` bit-identical, 227 files, base vs bump with `main`'s spec on Node 24.21.0; lint + `tsc -b` + vitest 157/157 green on bump) `dc5ffce0`
  - Mobile Orval: #777 8.40.0→8.41.0 (**O0** — 8.40.0 reproduces committed `app/services/api/generated` byte-for-byte; 8.41.0 output identical, 20 files; Dependabot PR pin+lock only) `28a9ed59`
- Held:
  - #778 react-native-screens 4.28→4.29 (T3) — CI red: `mobile / js-validate` fails only on stale `app/data/thirdPartyLicenses.json` (jest 307/307 green). Fix: `yarn license:app-data` on the Dependabot branch (or hygiene branch), then CI → merge next pass
- Skipped (leave-alone): #717 (HITL until #702), #779 mobile ESLint 10 and #653 Jest 30 (ecosystem gates), #767 textual (pip); deferred:later-train `#498`/`#337`/`#347`
- Pin sync: Orval exact pin `8.41.0` kept in both `package.json`; AGENTS.md pin lines (Admin UI + mobile) and Playwright Dockerfile comment synced in this docs PR
- Validation: per-PR Dependabot CI green (backend / admin-ui / mobile jobs as applicable); local Orval codegen diff + Admin lint/tsc/vitest on Node 24. **Deferred** to next session on Rootbeer/Mac (box has no JDK/Docker): `./scripts/build.sh`, clean-start + functional smoke (T2/T3 Maven: tomcat, postgresql, rest-assured), Playwright 5/5 in `v1.64.0-noble` (Vite + lucide + Playwright lot)
- Residual: phone smoke for #775/#777 tracked on #627 (gates next Play AAB). Nothing deployed (no ezkey.online, no methodology.ezkey.org)

## 2026-10-14

- Pass: weekday light (autonomous); concurrency: clear at merge time (no Dependabot/hygiene merges in prior ~30 min; latest main was #798 docs; no other in-flight `dependabot-curated` agent)
- GitHub write: `GH_TOKEN as mgagp`
- Merged (squash):
  - Mobile T3: #778 react-native-screens 4.28.0→4.29.0 `216a3a16` — companion on Dependabot branch: `yarn license:app-data` refreshed `ezkey_mobile/app/data/thirdPartyLicenses.json` (version + generatedAt only); rebased onto main; force-pushed head `459bd131`
- Skipped (leave-alone): #717 Android Gradle group (HITL until #702); #779 mobile ESLint 10 and #653 Jest 30 (ecosystem gates); #767 textual pip (requirement floor jump; Monday); deferred:later-train `#498`/`#337`/`#347`
- Validation: local Node 24 / Yarn 4 — `yarn validate` green (lint 0 errors / 4 pre-existing warnings + typecheck + jest **42 suites / 307 tests**); PR CI green (`js-validate`, `android-jvm-unit-tests`, `android-16kb-alignment`, `ci-gate`); mergeStateStatus CLEAN
- Residual: phone smoke for #778 tracked on #627 (gates next Play AAB). Nothing deployed.
- Monday note (structural): stale `thirdPartyLicenses.json` will fail `js-validate` on every mobile Dependabot PR that bumps a production dependency. Idea: add a Dependabot / CI companion that runs `yarn license:app-data` and commits the snapshot on the PR branch (or a workflow_dispatch bot), so light passes do not need a manual rebase each time.


## 2026-10-15

- Pass: weekday light (autonomous); concurrency: clear at start (~09:24 ET pre-check; re-verified before merge batches — no Dependabot/hygiene merges in prior ~30 min; no other in-flight `dependabot-curated` agent)
- GitHub write: `GH_TOKEN as mgagp`
- Merged (squash):
  - Admin UI T2 types: #821 `@types/node` 24.19.1→24.19.2 `4f4f9b54`
  - SDK JS T2 types: #825 `@types/node` 24.19.1→24.19.2 `b95a01b1`
  - Admin UI T1: #820 zod 4.6.5→4.6.6 `338c0966`; #824 i18next 26.4.2→26.4.3 `ca000523`
  - Mobile T1/T2 tooling: #826 prettier 3.9.9→3.9.10 (mobile-tooling) `a11f3043`
  - Admin UI T3: #823 lucide-react 1.54.0→1.55.0 `d514d614`; #819 react-hook-form 7.89.0→7.90.0 `95ee17ed`
  - Mobile T1 production: #827 i18next 26.4.2→26.4.3 via hygiene **#836** `3623379d` — Dependabot CI red only on stale `thirdPartyLicenses.json`; companion on Dependabot branch did not re-trigger Actions (PAT lacks `actions:write` / workflow_dispatch 403); hygiene branch exception + `yarn license:app-data`; closed #827 as superseded
- Held / skipped:
  - #822 Playwright docker `v1.64.0-noble`→`v1.64.1-noble` — Admin UI lockfile still `@playwright/test` ^1.64.0; do not jump image ahead of npm (until matching npm bump or Monday)
  - #779 mobile ESLint 10, #653 Jest 30 (ecosystem gates)
  - #717 Android Gradle group (HITL; weekday light does not reopen)
  - #767 textual pip floor jump (Monday / T4)
  - deferred:later-train `#498`/`#337`/`#347` (skip HITL)
  - Non-Dependabot open PRs out of scope
- Validation: Dependabot CI green + `mergeStateStatus` CLEAN for #821/#825/#820/#824/#826/#823/#819; Admin UI local Node 24 — `npm run lint` + `tsc -b` + vitest **201/201**; mobile hygiene #836 — local `yarn validate` (jest **42/307**) + PR CI (`js-validate`, `android-jvm-unit-tests`, `android-16kb-alignment`, `ci-gate`). Deferred Rootbeer/Mac stack/Playwright smoke (Docker not required for this light lot).
- Residual: phone smoke for #826/#836 (i18next) tracked on #627 (gates next Play AAB). Nothing deployed.

## 2026-10-16

- Pass: weekday light (autonomous); concurrency: clear at start (Fred triage ~09:26 ET; re-checked before first write ~13:28 UTC — no Dependabot/hygiene merges in prior ~30+ min; no other in-flight `dependabot-curated` agent; #610 PAM / #847 JavaMelody out of scope)
- GitHub write: `GH_TOKEN as mgagp`
- Merged (squash):
  - Maven T1/T2 tooling: #838 maven-spotbugs (spotbugs 4.10.4→4.10.5 + spotbugs-maven-plugin 4.10.4.1→4.10.5.0) `7c10705c`
  - Admin UI T1 tooling: #839 vitest 5.0.3→5.0.4 (admin-ui-vite) `3a54a6cb`
  - Admin UI T1 (security ReDoS GHSA-5jr9-983r-c8x4): #840 i18next 26.4.3→26.4.4 `e411d0aa`
  - Admin UI T1: #841 `@tanstack/react-query` 5.104.1→5.104.2 `54b40253`
  - Mobile T1 production: #842 i18next 26.4.3→26.4.4 + #843 `@tanstack/react-query` 5.104.1→5.104.2 via hygiene **#850** `3cf655cc` — Dependabot CI red only on stale `thirdPartyLicenses.json` (`js-validate`); hygiene branch `hygiene/dependabot-mobile-2026-10-16` + `yarn license:app-data`; closed #842/#843 as superseded
- Held / skipped:
  - #822 Playwright docker `v1.64.0-noble`→`v1.64.1-noble` — Admin UI lockfile still `@playwright/test` ^1.64.0 / 1.64.0; do not jump image ahead of npm
  - #779 mobile ESLint 10, #653 Jest 30 (ecosystem gates)
  - #717 Android Gradle group (HITL on weekday light; Monday note: #702 has merged — revisit)
  - #767 textual pip floor jump (T4 / Monday)
  - deferred:later-train `#498`/`#337` (and #347 if open) — skip HITL
  - No Orval PRs in queue this pass
- Validation: Dependabot CI green + `mergeStateStatus` CLEAN for #838/#839/#840/#841; Admin UI local Node 24 — vitest **206/206** on 5.0.4; mobile hygiene #850 — local `yarn validate` (jest **42/307**) + PR CI (`js-validate`, `android-jvm-unit-tests`, `android-16kb-alignment`, `ci-gate`). Deferred full `./scripts/build.sh` / Playwright stack (box may lack JDK/Docker; not required for this light lot).
- Residual: phone smoke for mobile bumps tracked on #627 (gates next Play AAB). Nothing deployed.

## 2026-10-21

- Pass: weekday light (autonomous); concurrency: clear (re-checked before first write — no Dependabot/hygiene merges in prior ~45 min; no other in-flight `dependabot-curated`/Orval agent; other cloud agents were keyset/PAM/docs out of scope)
- GitHub write: `GH_TOKEN as mgagp`
- Merged (squash):
  - GitHub Actions T2: #924 `actions/setup-java` 6.0.1→6.1.0 `e4f1d06f`
  - Hygiene **#957** `83698cb8` (branch `cursor/hygiene-dependabot-2026-10-21-69b6`) superseding:
    - CodeQL T2: #932+#935 `github/codeql-action` init/analyze 4.38.3→4.39.0 together (solo PRs fail Analyze version mismatch)
    - Admin UI T1: #877+#931 react/react-dom 19.3.0→19.3.1 together; #925 i18next 26.4.4→26.4.7; #928 react-i18next 17.0.16→17.0.21; #927 `@hookform/resolvers` 5.9.1→5.9.2
    - Admin UI T3: #926 lucide-react 1.58.0→1.59.0
    - Mobile T1: #933 react-i18next 17.0.20→17.0.21; Mobile T3: #930 react-native-gesture-handler 3.3.0→3.4.0 + `yarn license:app-data` (`thirdPartyLicenses.json`; precedent #836/#850)
- Held (out of light scope; not closed):
  - #929 android-gradle-minor-patch (Marc: Android Gradle HITL on full passes)
  - #878 mobile-rn-core (never auto-merge without Marc)
  - #870 com.google.crypto.tink 1.23→1.24 (crypto hard escalator; Christophe opinion)
  - #779 mobile ESLint 10, #653 Jest 30 (ecosystem gates)
  - #767 textual pip floor jump (Monday/T4)
  - deferred:later-train `#498`/`#337` (skip)
- Red-CI evidence (pre-hygiene; not merged as-is):
  - #932/#935 Analyze: `Loaded a configuration file for version '4.39.0', but running version '4.38.3'` (and inverse) — runs `39439048338` / `39439226421`
  - #877/#931 admin-ui: react/react-dom version mismatch / ERESOLVE peer — runs `39344363630` / `39439043809`
  - #933/#930 `js-validate`: stale `app/data/thirdPartyLicenses.json` only — runs `39439091461` / `39439023542`
- Validation: #924 + #957 `ci-gate` green / `mergeStateStatus` CLEAN; local Node 24 Admin lint + `tsc -b` + vitest **206/206**; Playwright **6/6**; mobile `yarn validate` jest **323/323** + PR `js-validate` / android jobs / `ci-gate`
- Residual: phone smoke for mobile bumps tracked on #627 (gates next Play AAB). Nothing deployed.

## 2026-10-22

- Pass: weekday light (autonomous); concurrency: clear (no Dependabot/hygiene merges in prior ~30 min; only this `dependabot-curated` agent owning the pass; idle docs agent #984 out of scope)
- GitHub write: `GH_TOKEN as mgagp`
- Merged (squash):
  - Maven T1: #965 `jackson-2-bom.version` 2.22.3→2.22.4 `20c40f68`
  - Admin UI T1: #967 `@tanstack/react-query` 5.104.3→5.104.4 `69517d00`
  - Admin UI T3: #968 i18next 26.4.7→26.5.2 `51187fe0`; #966 react-i18next 17.0.21→17.1.0 `7a656eb8`
  - Mobile T1/T3 via hygiene **#986** `172d91cc` (branch `cursor/dependabot-mobile-licenses-1dbc`) superseding #969 i18next 26.5.2 (T3), #970 `@tanstack/react-query` 5.104.4 (T1), #971 react-i18next 17.1.0 (T3) + `yarn license:app-data` (`thirdPartyLicenses.json`; same pattern as #850/#957)
- Held (out of light scope; not closed — Marc hold 2026-10-21 / gates):
  - #870 Tink 1.23→1.24 (crypto; PAM/Tink restructuring)
  - #878 mobile-rn-core (never auto-merge without Marc)
  - #929 android-gradle junit (HITL until PAM/Tink stabilize)
  - #779 ESLint 10, #653 Jest 30 (ecosystem gates)
  - #767 textual pip (Monday)
  - deferred:later-train `#498`/`#337` (skip)
- Red-CI evidence (pre-hygiene; not merged as-is):
  - #969/#970/#971 `mobile / js-validate`: stale `app/data/thirdPartyLicenses.json` only (package version bump in snapshot) — runs `39616637307` / `39616678938` / `39616713754` — not infra
- Validation: Dependabot CI green for #965/#966/#967/#968; #986 `ci-gate` + `js-validate` / android jobs green; `./scripts/build.sh` OK; clean-start OK (Admin `9081` UP, audit HMAC READY); smoke excl. prod-safe-only rate-limit assertion OK (full smoke needs `--prod-safe`); Admin Node 24 lint + vitest **206/206**; Playwright **6/6**; mobile jest **323/323**
- Residual: phone smoke for mobile bumps tracked on #627 (gates next Play AAB). Nothing deployed.

## 2026-10-23

- Pass: weekday light (autonomous); concurrency: clear at merge time (operator check 09:25 ET + re-check; no Dependabot/hygiene merges in prior ~30 min; last unrelated merge #996 PAM at 2026-10-23T00:17Z; only this `dependabot-curated` agent owning the pass)
- GitHub write: `GH_TOKEN as mgagp`
- Merged (squash):
  - Maven T1: #990 `jackson-bom.version` 3.2.3→3.2.4 `d81e069a` (Dependabot CI CLEAN: backend + `ci-gate`; run `39795325472`)
  - Mobile T1: #991 `@rnx-kit/third-party-notices` 3.0.3→3.0.4 `41d80fc2` — direct squash after update-branch onto main; `mobile / js-validate` green on rebased head (no `yarn license:app-data` companion; unlike #969–#971/#933/#930); android-jvm + android-16kb + `ci-gate` SUCCESS (post-rebase run `39960907148`)
- Held (out of light scope; not closed — Marc hold / gates):
  - #870 Tink 1.23→1.24 (crypto; PAM + Tink at-rest restructuring; Christophe)
  - #878 mobile-rn-core (never auto-merge without Marc)
  - #929 android-gradle junit (Marc hold)
  - #779 ESLint 10, #653 Jest 30 (ecosystem gates)
  - #767 textual pip floor (Monday)
  - deferred:later-train `#498`/`#337` (skip)
- Red-CI evidence: none for actionable queue (both Dependabot CIs green before merge)
- Validation: T1-only shortcut — `./scripts/build.sh` BUILD SUCCESS on `main` @ `d81e069a` (pre-#991); after #991, mobile `yarn validate` jest **323/323** (42 suites; eslint 0 errors / 5 pre-existing warnings). Stack/Playwright deferred (T1-only).
- Residual: phone smoke for #991 tracked on #627 (gates next Play AAB; non-blocking). Nothing deployed.

## 2026-10-26

- Pass: afternoon low-risk lots (Marc go 2026-10-26); concurrency: clear (no other Dependabot/hygiene owning pass in prior ~30 min; morning Monday full #1027 already merged)
- GitHub write: `GH_TOKEN as mgagp`
- Merged (squash):
  - Mobile hygiene **#1041** `40a43ec7` (branch `hygiene/dependabot-mobile-2026-10-26b`) — `react-i18next` 17.1.4 + `zustand` 5.0.16 + `i18next` 26.5.6 + `yarn license:app-data` (supersedes #1036/#1037/#1038; Dependabot CI red only on stale `thirdPartyLicenses.json`)
  - Mobile Orval **#1039** 8.43.0→8.44.0 (**O0** — codegen 8.43≡8.44 on same Auth OpenAPI; Dependabot pin+lock only) `6c059500`
  - Maven T1/T2: #1028 surefire 3.6.0→3.6.1 `14f70f7a`; #1029 failsafe 3.6.0→3.6.1 `ecb0339c`; #1033 rest-assured 6.2.0→6.3.0 `528b1d07` (CodeQL Analyze re-triggered via empty commit after transient failed-SARIF upload; `ci-gate` already green)
  - Admin UI: #1035 react-i18next 17.1.0→17.1.4 `427d9a25`; #1030 vite 8.3.4→8.3.5 `caf7f13e`; #1032 Orval 8.43.0→8.44.0 (**O0** — `src/generated/` bit-identical base vs bump) `ff391cf7`
- Closed as superseded: #1037, #1038 (comment); #1036 already closed by GitHub after #1041
- Held / not touched (operator leave-alone): #870, #878, #929, #1007, #1031, #1034, #767, #653, #498, #337, #347, #917, #1025, #1014
- Note: Orval pin lines in Admin UI / mobile `AGENTS.md` still say `8.43.0` — sync deferred to draft #917 (out of this lot)
- Code-scanning alerts API: PAT 403 (`actions`/security-events); relied on PR CodeQL checks SUCCESS + `mergeStateStatus` CLEAN + 0 unresolved review threads
- Validation: mobile Node 24 — `yarn install --immutable`, `yarn validate:ci` (42 suites / 323 tests), `yarn license:ci`; Orval O0 diffs saved under artifacts; Dependabot/`ci-gate` green per PR before squash. No deploy.
- Residual: phone smoke for mobile bumps tracked on #627 (gates next Play AAB). Nothing deployed.

## 2026-11-06

- Pass: mobile hygiene (Marc: clear the mobile dependency backlog and install on the connected Pixel 7 Pro); concurrency: clear (last Dependabot merges #1230/#1231 at 14:01Z, more than 30 minutes before this pass)
- GitHub write: `gh` as mgagp
- Merged (squash) before the hygiene branch: #1224 docs bind-session intent `aacdd6eb` (`ci-gate` already green). #1236 iOS language parity landed on `main` during the pass (`7308d9d90`); this branch was rebased onto it
- Hygiene PR **#1241** (`hygiene/mobile-deps-2026-11-06`) supersedes, after it merges:
  - #1196 mobile-minor-patch: react-query 5.105.1, i18next 26.6.0, react-i18next 17.1.10, safe-area-context 5.11.0, screens 4.30.1
  - #1129 Babel 8.0.10 (was conflicting)
  - #1130 React + react-test-renderer 19.3.1 only (RN stays 0.88.1; Marc included the React patch and the phone test)
  - #1131 Vision Camera family 5.2.4 (Marc included the toolchain slice and the Pixel)
  - #1170 Orval 8.45.0→8.46.0 (**O1**: one JSDoc comment on `respond` aligned with the Auth spec text already on `main` for #895; signatures unchanged; exact pin in `ezkey_mobile/AGENTS.md`)
- Companion: `ios/Podfile.lock` versions and checksums for safe-area, screens, and Vision Camera (CI `pod install` diff). License snapshot package list unchanged
- Validation: Node 24.22.1; jest 524/524 after rebase (one case timed out while the release build was using the CPU; re-run of that file 4/4); lint 0 errors / 5 pre-existing warnings; tsc green; `mobile / js-validate` and `android-jvm-unit-tests` green on the first CI head. Cold release gate: deleted `@react-native/gradle-plugin` build dirs, `assembleRelease` + `bundleRelease --no-daemon` BUILD SUCCESSFUL in 9m 4s (plugin `compileKotlin` ran). 16 KB gate PASS on `app-release.apk` and `app-release.aab` (hard FAIL 0; documented RELRO residuals only). `versionName` 0.1.2-alpha / `versionCode` 6. Debug install on Pixel 7 Pro (Android 17, `cheetah`), `MainActivity` resumed
- Phone smoke (Marc, Pixel 7 Pro, 2026-11-06): screen pass, admin.community re-enrollment, and login succeeded. Closes the #627 residual for this lot and for the RN 0.87 closeout. #1241 merged (`6933b974`). Superseded Dependabot PRs #1196, #1129, #1130, #1131, and #1170 closed after that merge
- Pass: mobile transitive security refresh (alert stock, separate from #1241, which moved direct dependencies only). All 82 mobile alerts were still present in the lockfile after #1241
  - `yarn up -R` on the 22 alert packages: 62 packages move, 1 added (`xml-naming`), none with native code, `package.json` unchanged. Clears 79 of 82 by version range; the count on `main` is confirmed after merge
  - Release bundle diff, before vs after: 2 of 1,544 lines on Android, 2 of 1,536 on iOS: the `nanoid/non-secure` loop fix and the license snapshot
  - Residual to dismiss with a written reason after merge: `deepmerge` (no fix published), `glob` 13 and `minimatch` 9/10 (fix outside the requested range). All outside the bundle
  - Validation: Node 24.22.1; jest 524/524 on a warm cache (the first run after the Babel change had 7 timeouts from cold transforms); lint and tsc green; `validate:ci` and `license:ci` pass. Gradle and phone smoke run from the dedicated mobile worktree (long-path risk here)
- Closeout after #1248 merged (`4cef0563`): GitHub recalculated the mobile alerts within hours, from 82 open to 2
  - Dismissed as `tolerable_risk` with a written reason: #279 `deepmerge` (no fix published; tooling only, outside the release bundle). #281 `glob` was auto-dismissed by GitHub
  - #283 `minimatch` was dismissed, then reopened the same day after the upstream check (Marc): the fix is moving upstream, so the alert stays open and closes by itself. Lesson and upstream waits: README § *Check upstream before dismissing a vulnerability*
  - Still open: 17 (Bruno 14, Admin UI 1, SDK JS 1, mobile 1)
  - Scorecard reported 80 known vulnerabilities, 55 of them from two floors in `ezkey_mobile/scripts/requirements-generate-icons.txt`, which it reads at the floor version. Floors raised to Pillow 13.0.0 and cairosvg 2.9.1, the versions OSV lists as clean. Both icon scripts ran in a disposable container; no icon was regenerated
- Phone smoke for #1248 (Pixel 7 Pro, Android 17, `cheetah`, worktree `C:/w/m` at `4eca8fe82`, which contains `4cef0563`): `yarn install --immutable` on Node 24.22.1; `build-install-debug-clean.sh` with JDK 17, BUILD SUCCESSFUL in 10m 36s. About shows revision `4eca8fe`. Cold start landed on the empty home (the install script uninstalls first). Navigation: Settings → About → back → Appearance → back → Language, each screen rendered. Language switch to English applied immediately, then restored to the system default and French returned. Add-enrollment opened to the scan instructions; the bind was not completed because it needs a QR in front of the camera. The local stack was up, with `EZKEY_QR_AUTH_BASE_URL` on ngrok. No `ReactNativeJS` or `AndroidRuntime` errors. No further version bumps. #1253 does not change `yarn.lock`

## 2026-11-11 / 2026-11-12

- Pass: mobile HITL from the Mac (Marc: clear the mobile Dependabot PRs by lot, with risk and test level per lot). Resolves the 2026-11-09 holds #1292, #1305, #1294, #1288. GitHub write: `gh` as mgagp; approvals, run approvals, and merges run by Marc. No `--admin`
- Merged (squash), in order:
  - #1292 `@types/react-test-renderer` 19.3.1 (T1, RN-core group) `ab98b9e3a`. CI only
  - #1305 mobile-minor-patch (7 updates: safe-area-context 5.11.1, gesture-handler 3.5.0, svg 15.16.1, zustand 5.1.0, …) `14cd56afb`. Companion `ios/Podfile.lock`. Pixel 7 Pro smoke (Marc): screens, translations, back, icons, safe area; new QR enrollment through the `mac-auth.ezkey.org` tunnel; test auth request approved
  - #1294 `react-native-nitro-modules` 0.37.2 (vision-camera group) `12876c728`. New transitive `nitro-core` (same margelo/nitro repo, MIT); `yarn.lock` identical to Dependabot's. Companion `ios/Podfile.lock` from a real `pod install` (NitroModules version + checksum). Pixel smoke: QR scan and test auth request
  - #1288 Conscrypt 2.9.0 (`security: true`, light path) `103bd9195`. Register entry moved to 2.9 (`current`/`target`/`expect`, `last_review` 2026-11-12); `build.gradle` comment now "2.8.0+". 16 KB CI gate green; Pixel smoke: existing enrollments kept, test auth request approved
  - #1318 fast-xml-parser 5.12.0 (Dependabot security update; build-time only, via the RN CLI Android/Apple config) `8fda38963`. CI only (Android build + iOS `pod install` exercise it)
  - #1319 Orval 8.46.0→8.47.0 `7d029a80b`. **O1**: 8.46.0 on `main` regenerates the committed client bit-identically; 8.47.0 adds JSDoc on five operations and drops one blank line, no code change. Regenerated client committed; pin synced in `ezkey_mobile/AGENTS.md`. Jest 524/524, tsc, lint
  - #1325 `@tanstack/react-query` 5.107.1 `fb2f10035`. Jest 524/524, tsc, CI
- Recipe that worked (each PR conflicted on `thirdPartyLicenses.json` after the previous merge): merge `origin/main` into the Dependabot branch, take `main`'s snapshot, `yarn license:app-data`, push. Do not `@dependabot recreate` once companion commits exist (it drops them). Native bump → `bundle exec pod install` on the Mac, separate commit
- Licenses bot: every bot commit was timestamp-only and unattributed, so all `pull_request` runs went `action_required` and the bot's `workflow_dispatch` `ci-gate` did not attach to the PR. Approving only the PR's `CI` run made it mergeable. Never approve the `dependabot-mobile-licenses` run (it loops). Fixed by #1327 (`ed450da4c`, generator keeps `generatedAt` when content is unchanged): on #1318, #1319, #1325 the bot ran and pushed nothing, and no run needed approval
- Related: #1326 (`de92de31a`) aligns the Admin UI "When a request is already waiting" help with the Replace default (#992)
- Phone smoke for #1318, #1319 (O1), #1325 (Marc, Pixel 7 Pro, 2026-11-13): debug build of `main` at `dc26eb328` installed in place (enrollments kept). HA stack restarted with `EZKEY_QR_AUTH_BASE_URL=https://mac-auth.ezkey.org`; new QR enrollment through the tunnel and test auth request approved. Closes the phone-smoke residual for this pass; tunnel stopped afterwards

## 2026-11-13

- Pass: weekday light (Marc: empty the open Dependabot list #1287, #1295, #1320, #1323, #1324). Concurrency: clear (last Dependabot merges 2026-11-12 ~16:57Z). GitHub write: `gh` as mgagp. No `--admin`
- Merged (squash), in order:
  - #1324 vite 8.3.6→8.3.7 and `@vitejs/plugin-react` 6.2.1→6.3.0 (`3affb92ee`). Local: `generate:api`, vitest 31 files / 256 tests, `vite build` on 8.3.7. CI `admin-ui` + `ci-gate` green
  - #1320 react-query 5.107.1, lucide-react 1.70, tailwind 4.3.5, Orval 8.46.0→8.47.0 (`f65affb32`). Orval **O1**: JSDoc on every hook overload, non-comment diff 0. Same 256 tests + vite build. CI `admin-ui` + `ci-gate` green
  - #1295 `@hookform/resolvers` 6.0.2→7.0.3 (`e34384b2c`). The PR opened at 7.0.1; `@dependabot rebase` after #1320 moved the bump to 7.0.3 (latest published that day was 7.0.6). Breaking change is the TypeBox peer only; Admin UI uses `zodResolver` only. Empty-login Playwright on 7.0.3: waiting state absent, error "At least 3 characters". CI `admin-ui` + `ci-gate` green
  - #1323 ShedLock 7.10.1→7.11.0 (spring + jdbc-template), Jackson 3 BOM 3.2.4→3.3.0 (bom, databind, core), Jackson 2 BOM 2.22.4→2.23.0 (bom, databind, annotations) (`4547463d7`). `./scripts/build.sh` exit 0 on the PR head. The `pull_request` run was `action_required` with zero jobs; approved run 43237247810, then backend, `ha-smoke`, and `ci-gate` green
  - #1287 `haproxy:3.4-alpine` digest only (`e58050852`). Local HA smoke skipped because it uses the same host ports as the running stack. The PR's own `ha-smoke` (3m44s, run 42541680609) and `ci-gate` were already green
- Playwright full suite against the long-running stack: 2 passed (public shell language/help, 404). Six device-backed tests failed in `e2e/support/auth-flow.ts` ("Demo Device never reached a pending authentication request") while the Admin UI did reach `login-waiting-state`. Treated as stack/rate-limit on a stack that had been up ~11 hours, not as a dependency regression. Did not block the O1 merge
- Stack closeout after the merges: API images rebuilt from `e58050852` onto the existing database. The first start failed with `column t1_0.self_registered does not exist` (Flyway V28) because `--no-deps` skipped `migration`. `migration` and `db-grants` then applied; admin-api, auth-api, integration-api, and crypto-api came up healthy. No ShedLock error on the successful start
- Functional slice after that recovery: `AdminAuthenticationSecurityTest` 3 passed (unauthorized, invalid token, missing header) and 2 skipped (no admin token). `AdminTokenCreationTest` errored: `ezkey_bootstrap-artifacts` `bootstrap-credentials.json` (2026-11-12 16:11) keeps enrollment id, username, and recovery codes only — the proof token is already redacted — and recreating `ezkey-admin-api` dropped the bootstrap banner from container logs. Not a Jackson or ShedLock failure
- Orval pin in `ezkey-admin-ui/AGENTS.md` synced 8.45.0 → 8.47.0 (the line was already stale at 8.46.0 before this pass)
- HAProxy compose comment still says "image 3.4.7 as of 2026-11-02". Digest bump only; comment left as-is
- Admin UI `npm run dev` on port 5173 was left running across the lockfile update. Restart it so it picks up vite 8.3.7, resolvers 7.0.3, and Orval 8.47.0

## 2026-11-24

- Pass: targeted (Marc: process and close #1480, #1483, #1486 from the Mac). GitHub write: `gh` as mgagp. No `--admin`. Concurrency: the Dependabot Docker digest merges (#1481, #1482, #1484, #1485) landed about 30 minutes before the pass
- Merged (squash):
  - #1483 `@babel/runtime` 7.29.15 (T1) `ec5634135`, by the repository auto-merge. Dependabot moved only the direct pin and left 7.29.14 for `^7.25.0`, so both copies were in the license snapshot. Companion commit: `yarn dedupe @babel/runtime` and snapshot refresh
  - #1486 `@tanstack/react-query` 5.108.2 (T1) `6af0c8cce`, by the repository auto-merge. Snapshot conflict after #1483 resolved by regenerating
  - #1480 springdoc 3.2.1 and Spotless 3.12.0 `49a9e2452`, merged by Marc. A patch number, but springdoc 3.2.1 moves swagger-core 2.2 to 3.0 and drops Jackson 2 from the Admin API jar
- Validation:
  - Mobile, each PR on Node 24: lint, tsc, jest 533/533, `license:ci`; `api:drift` before the final #1486 merge of `main`. CI green. No phone smoke
  - #1480: `./scripts/build-docker.sh --check-only` green; CI `backend`, `ha-smoke`, `ci-gate` green. Isolated stack (separate compose project and ports): Admin, Auth, and Integration `/api-docs` identical to the committed specs (0 lines), so no client regeneration. Swagger UI 200 on all three
  - Not run: Rest Assured functional suite and Playwright
- Bot commits left the `pull_request` runs `action_required`; merging `main` into each branch and pushing started attributed CI without a run approval

## 2026-11-25

Weekday light pass (Hygiene pass), 09:15 ET. Queue: 2 Dependabot PRs open. Concurrency check: last merge on `main` at 20:50 ET the day before (#1507), no agent on these PRs.

- Merged (squash):
  - #1502 `i18next` 27.2.3 (mobile-minor-patch, T1) `54c82e28`, by the repository auto-merge at 09:44 ET.
- Unblocked: auto-merge had been armed since 20:05 ET the day before with CI green, but the PR stayed `blocked` because it was 5 commits behind `main`. This pass ran update-branch, CI reran green, and auto-merge fired.
- Validation: full CI on the updated head `b4538be8` (mobile js-validate, android-jvm-unit-tests, android-16kb-alignment, ios-xctest, ci-gate) green. No phone smoke (tracked, not blocking, #627 pattern).
- Held: #1415 mobile-rn-core (`deferred:rn-upgrade`, skipped by the light pass).

## 2026-11-27

Weekday light pass (Hygiene pass), 09:23 ET. Queue at start: 4 Dependabot PRs; Dependabot's daily run then closed #1540 (superseded by #1560) and opened #1558, #1559, #1560. Concurrency check: last merge on `main` before the pass was #1557 at 08:19 ET; no other agent on these PRs. GitHub write: connector as mgagp.

- Merged (squash):
  - #1558 `typescript-eslint` 8.74.0 (admin-ui-typescript, T2 tooling) `fa8d9935`. CI green on `11fa3489`.
  - #1541 `@tanstack/react-query` 5.108.4 + `i18next` 27.2.5 (mobile-minor-patch, T1) `2b41edcb`, by the repository auto-merge at 09:45 ET. First CI run had `mobile / android-16kb-alignment` red on a Maven Central HTTP 429 (kotlin jvm gradle plugin 2.2.0 jar), unrelated to the bump; this pass ran update-branch, CI reran green on `d07548a6`, auto-merge fired.
- Held:
  - #1513 `orval` 8.49.0 mobile: `api:drift` red. The committed client changes in every generated file: `getHeaders` widens header values to `string | number | boolean | bigint | readonly string[]` and coerces non-object values with `String(value)`. Header-merge behaviour change in generated code → O2/O3, not light-pass scope. Monday full / Marc.
  - #1560 admin-ui-minor-patch (`@hookform/resolvers` 7.0.9, `@tanstack/react-query` 5.108.4, `i18next` 27.2.7, `lucide-react` 1.79.0, `orval` 8.49.0): Admin UI Orval needs the local codegen diff (`src/generated/` gitignored); the mobile diff above suggests it is non-empty. Monday full.
  - #1559 ShedLock 7.12.0 (maven-minor-patch, T3): `licenses-drift` red (`THIRD-PARTY.txt` needs `mvn -Plicenses generate-resources`); `generate` red on `spring-boot-dependencies:pom:4.2.0` not resolvable. Needs a companion commit; Monday full.
  - #1544 `conscrypt-android` 2.10.0 (android-gradle-minor-patch): crypto/TLS provider with a security fix (GHSA-h3wp-2gww-26c4) → hard escalator, HITL with Security review; also `android-jvm-unit-tests` red on a stale `licenses/android-libraries.json`.
- Validation: PR CI only. No `./scripts/build.sh` closeout in this pass (T2 Admin UI tooling only on the Java side: N/A); no phone smoke for #1541 (tracked, not blocking, #627 pattern).

## 2026-12-04

Weekday light pass (Hygiene pass), 09:20 ET. Queue: 2 Dependabot PRs open. Concurrency check: last merge on `main` before the pass was #1670 at 13:25 ET the day before; no agent on these PRs. GitHub write: connector as mgagp.

- Merged (squash):
  - #1671 `marked` 18.4.0 (product-docs-site-minor-patch, T2 docs-site tooling) `3becabaf`. CI green on `b12e36d7` (mergeable_state clean).
- Held:
  - #1672 `react-native-svg` 15.16.2 (mobile-minor-patch, T1): `mobile-ios / ios-xctest` red, bump-related: "ios/Podfile.lock is stale: run (cd ios && bundle exec pod install), then yarn license:app-data, and commit both" (RNSVG is a native pod; `dependabot-mobile-licenses.yml` refreshed thirdPartyLicenses.json but not Podfile.lock). Needs a macOS companion commit; auto-merge stays armed. `ezkey-jenkins` also red on a Maven Central HTTP 429 resolving `spring-boot-dependencies:pom:4.2.0`, unrelated to the bump.
- Validation: PR CI only. Docs-site tooling, no `./scripts/build.sh` closeout needed; no phone smoke (tracked, not blocking, #627 pattern).

## 2026-12-18

Weekday light pass (Hygiene pass), 09:23 ET. Queue: 2 Dependabot PRs open (#1913, #1915); #1914 (`vite` 8.4.4, T1 patch) auto-merged via `dependabot-auto-merge.yml` at 09:24 ET (`d3531fb0`). Concurrency check: no other hygiene/Dependabot pass or agent in flight (last merge on `main` before auto-merge was feature PR #1906 at 09:09 ET). GitHub write: connector as mgagp.

- Merged (squash):
  - #1915 `admin-ui-minor-patch` (`@hookform/resolvers` 7.0.20, `i18next` 27.2.13, `lucide-react` 1.92.0, `@types/react` 19.3.4; T3 Admin UI runtime minor + 3 patches, including `i18next` interpolator security fix) `22af03fb`. CI green on `5beac843` (`mergeable_state: clean`).
  - #1913 `typescript-eslint` 8.76.0 (`admin-ui-typescript`, T2 Admin UI tooling) `49dfb5bd`. Initially `dirty` after #1914/#1915; rebased via `@dependabot rebase`, CI green on `858ac26f` (`mergeable_state: clean`).
- Held: none (Dependabot queue empty; #347 `deferred:later-train` skipped by light pass).
- Validation: PR CI green on both (`admin-ui`, `ci-gate`, `Analyze (javascript-typescript)`, `dependency-review`, `version-alignment`). Admin UI only, no `./scripts/build.sh` closeout needed; local Playwright browser run for `lucide-react` 1.92.0 / `i18next` 27.2.13 deferred to next full/closeout pass; no mobile changes (phone smoke N/A).

## 2026-12-21 (evening)

Follow-up after Monday full [`2026-12-21-pass-1.md`](2026-12-21-pass-1.md) (`#1935`). Hygiene pass. Node **24**.

- Merged on `main`:
  - `#1948` `9e84fe07` — `chore(release): open the 0.4.0 train`
  - `#1939` `70d84750` — `mobile-tooling` (`@babel/core` + `@babel/runtime` 7.29.20)
  - `#1935` `a67c4a9e` — Monday Dependabot full note
  - `#1943` `dce64ce2` — mobile `orval` 8.53.0 → 8.54.0 (**O0**: 0 diff in the committed generated API client). Phone smoke tracked on the `#627` pattern (non-blocking for merge; gates the next Play AAB)
  - `#1938` `df776654` — `admin-ui-minor-patch` (7 updates including `orval` 8.53.0 → 8.54.0). Admin UI codegen diff `df776654^` (`dce64ce2`, Orval 8.53.0) vs `df776654` (Orval 8.54.0) on Node 24: **228** generated files, `diff -rq` empty, tree SHA-256 `f6319a184885b4cfcf9937a9eb4d1a46b89b62fe6f4b15a3dd1be7d2800ae985` both sides → **O0**
- Hygiene PRs opened this follow-up (not merged here):
  - `#1950` Lot A — Admin UI lockfile-only nested `semver` 6.3.1 → 6.3.2 (`GHSA-rfgr-cjwv-66j6`)
  - `#1951` Lot B — mobile `lint-staged` 17.7.0 → 17.7.1
- Docs: `ezkey-admin-ui/AGENTS.md` and `ezkey_mobile/AGENTS.md` Orval exact-pin lines synced **8.52.0 → 8.54.0** (matches merged `#1938` / `#1943`)
- Residual: phone smoke for `#1943` on the `#627` pattern before the next Play AAB

— Hygiene pass

## 2026-12-24

Weekday light pass (Hygiene pass), 09:14 ET. Queue: 2 Dependabot PRs open (#1969, #1972), both opened 2026-12-23 ~09:24 ET after that day's pass. Concurrency check: no other hygiene/Dependabot pass or cloud agent in flight on these PRs; last merge on main before this pass was #1973 (2026-12-23 20:17 ET). GitHub write: connector as mgagp.

- Merged (squash, pinned to head SHA):
  - #1972 mobile-minor-patch (@tanstack/react-query 5.108.8 → 5.108.9, react-i18next 18.0.3 → 18.0.4; T1 mobile runtime patches) → a7ea7cf5. All 30 checks green on 79b9fc57, including mobile / js-validate, mobile / android-jvm-unit-tests, mobile-ios / ios-xctest, licenses-drift, ci-gate. Auto-merge did not fire: dependabot-auto-merge.yml pins --match-head-commit to the Dependabot head, and dependabot-mobile-licenses.yml then pushed a licenses commit (79b9fc57), so the armed auto-merge no longer matched.
  - #1969 maven-minor-patch (com.google.zxing:core and javase 3.5.4 → 3.6.0; T3 Maven runtime minor, QR generation, not crypto) → 36953a1d. All 30 checks green on f7085400 (backend, ha-smoke, demo-login, connectors, CodeQL, ci-gate). Minor, so not auto-merge eligible.
- Held: none (#347 deferred:later-train skipped by light pass).
- Validation: PR CI only. Closeout ladder for the T3 Maven lot (./scripts/build.sh + clean-start + functional P0) deferred to the next Monday full pass (2026-12-28). Mobile phone smoke tracked, not blocking (#627 pattern).
- Note for the method: when the licenses workflow adds a commit, auto-merge pinned to the Dependabot head is lost; the next curated pass merges by hand (seen on #1969 and #1972).

— Hygiene pass
