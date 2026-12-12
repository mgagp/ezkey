# Stabilization lessons

What the November 2026 stabilization around #1180 and #1259, and the #1321 gate, taught us about analysis, design, tests and code structure. Read this before you touch startup code, HA behaviour, an exposure rule, a test helper, a CI cache, or a CI failure that looks random.

Each lesson states a rule, the evidence behind it, and a check you can run. Candidates not yet reproduced are in #1267.

## The case in brief

- #1225 removed crypto material from the Admin and Integration APIs. Its unit tests and CI backend job were green, yet the rule was bypassed and a test tool was broken.
- `ha-smoke` failed on that PR for an unrelated reason, as it had on other branches. An earlier note blamed `start_period`. The real cause was two startup races (#1259, #1263).

## Analysis

**1. A red job is evidence, not a verdict.** Before rerunning or blaming the PR, compare the failure across branches and get the logs.
- Evidence: 3 of 115 `ha-smoke` runs shared one signature on unrelated branches. The `start_period` theory had no logs behind it.
- Check: `gh run list` and job logs across branches, then reproduce locally.
- Evidence: the 2026-11-12 gate NO-GO (#1321) was first blamed on #1301, which merged after the run. Before suspecting a commit, list `git log <last-green>..<tested-tip>` and confirm with `git merge-base --is-ancestor <suspect> <tested-tip>`.

**2. An inventory by reading is a hypothesis.** Prove "no consumer needs this field" by running the consumers.
- Evidence: the #1180 inventory said no consumer needed `integrationPublicKey`. `DemoDeviceEnrollmentWriter` read it from the Admin GET.
- Check: remove the field, run every consumer on a live stack, and look at what they wrote, not only whether they passed.

**3. A rule about a value applies to every exit of that value.** Search from the source getter, not from the DTO.
- Evidence: the JSON fix left the token in the QR PNG, and #1266 found it again in the admin onboarding endpoints.
- Check: `grep -rn 'getEnrollmentProofToken\|composePayload'`. Consider JSON, images, files, logs, and sibling endpoints.

**4. Keep measuring after the first fix.** A race can hide another one.
- Evidence: with the keyset race fixed, 2 of 25 cold starts crashed on the bootstrap lock, which the first race had been masking.

## Design

**5. Startup code runs on every instance.** Treat each `ApplicationReadyEvent` listener as concurrent and repeatable, and say how it behaves in HA.
- Evidence: two `admin-api` instances inserted the same keyset row on an empty database.
- Check: `grep -rl 'EventListener(ApplicationReadyEvent' --include='*.java' .`

**6. A lock must outlive the commit.** Open the transaction inside the lock, never around it.
- Evidence: `@Transactional` around `executeWithLock` released the lock before the commit, and the next holder failed on `ezkey_admin_username_key`. `LockingTaskExecutor` now owns the transaction.

**7. Catching a database error inside a transaction does not recover it.** Spring has marked the transaction rollback-only, and PostgreSQL rejects further statements. Recover outside, in a separate transaction. H2 can hide this, so prove recovery paths on PostgreSQL. A scheduled `@Transactional` job that catches, logs and returns must also mark its own transaction rollback-only (`ScheduledJobTransactions.markCurrentTransactionRollbackOnly()`), or the commit fails with a second, misleading `UnexpectedRollbackException` ERROR (#1537). A step whose failure must not stop the job (a check, an alert) runs in its own `REQUIRES_NEW` `TransactionTemplate` instead, so it never dooms the job transaction (`AuditChainScheduler` gap check, #1542).
- Evidence: the `catch` in `initializeKeysetSync` said "Don't throw", yet `UnexpectedRollbackException` ended startup.
- Check: look for `catch` of `DataAccessException`, `DataIntegrityViolationException` or `PersistenceException` inside `@Transactional` methods.
- Evidence: #1267 reproduced the same defect in `AlertService.raiseOrTouch` and `IntegrityAsyncJobService.start` (catch, then re-read in the aborted transaction). The rule for new code and newly observed cases is [ADR-0020](../../architecture-decisions.md#adr-0020--database-errors-reach-the-api-through-three-paths-not-a-code-table): settle expected races with `ON CONFLICT`, read for a refusal message in a fresh transaction, leave the rest to the global handlers.

**8. Name what happens on failure, and check that it is true.** See design principle §17. A comment claiming fail-open while the behaviour is fail-closed is a defect.

## Tests

**9. Prove a fix red first, for the right reason.** Read why it fails.
- Evidence: the first red of `KeyRotationServiceConcurrentSyncTest` was a Mockito error, not the race. Only the second reproduced `UnexpectedRollbackException`.

**10. A test helper must not hide bad data.** Avoid silent defaults such as `x != null ? x : ""`. Refuse the write.
- Evidence: the writer stored an empty key while the suite stayed green.
- Check: `grep -rnE '!= null \? .* : ""|Continuing despite' ezkey-tests/src/test`

**11. Green is not the same as usable afterwards.** Run the next consumer after a suite.
- Evidence: `ezkey-tests` passed, then Playwright login failed on the Demo Device the suite had just rewritten. CI does not run this sequence.

**12. To prove a race fix, count that the race happened.** Report occurrences and final database state, not only passes.
- Evidence: 0 crashes in 40 cold starts means something because the keyset race occurred 20 times in them, each ending with 1 admin, 1 enrollment and 1 key.
- Local rates can be far higher than CI (7 of 12 against about 2.6%), which makes reproducing cheap.

**13. A job that destroys its stack must print evidence first.** `ci-ha-lb-smoke.sh` now does. Scripts with teardown need the same.

**16. A shared fixture belongs to the whole suite.** A test that adds state to the Demo Device, the seed, or any resource other tests read must not change what they select. Before adding one, find who else reads that resource. Before closing, run the full suite in its default order on a clean-start, not the new test or a filtered subset.
- Evidence: #1271 added `admin-onboarding-bind-material.spec.ts`, which runs first alphabetically and binds more enrollments to the Demo Device. The login helper took the first row of the list, so the five `@device-backed` tests after it watched the wrong enrollment. The PR reported 6 of 6 while the suite had 8. CI does not run Playwright, so the weekly gate found it four days later (#1321). The helper now watches every row.
- Check: `grep -rn 'first()' ezkey-admin-ui/e2e/support`, then `./ezkey-admin-ui/scripts/run-ui-tests.sh` with no `--grep`.

## First Rootbeer agent session (#1789)

- **Check the execution session before asking for new credentials.** Git Bash, Docker Desktop, and `gh` worked in the interactive terminal. Codex had separate Bash startup, Docker pipe, and GitHub credential failures. Three small checks isolated them. The approved host calls worked without a PAT in the chat. See the [Rootbeer preflight](../../../../docs/DEVELOPMENT.md#rootbeer-preflight).
- **Record the code under test and wait for the right readiness signal.** A healthy stack returned 404 for a route absent from its deployed build. After rebuilding, the health endpoint was ready before the Demo Device seed. Verify the commit and bootstrap enrollment. Run checks that share one admin login sequentially. See the [browser validation baseline](../../../../docs/testing/AGENT_UI_VALIDATION.md#prerequisites-clean-start-baseline).
- **Prove the contract at its owner.** Check prohibited characters before trimming the audit reason. For server-owned facts such as the active-device User ID advisory, use an API and database test for the decision. Keep a browser test for the warning and the unchanged ability to submit. The client pagination test passed while preserving the wrong owner. The wider inventory is [#1800](https://github.com/mgagp/ezkey/issues/1800).
- **Separate device state from row visibility.** A pasted JSON invitation can verify successfully while the test still fails to find its row. First confirm the server status, then open the trust zone by URL. A Debug package also does not establish that the F2a test control is enabled. See the [Maestro enrollment and Home guidance](../../../../ezkey_mobile/maestro/README.md).

## CI infrastructure

**17. A green job proves nothing about a cache: read the restore and seed lines.** A CI runner starts cold every time; only what a cache step restores survives. Check that the cache was hit and how big it was, not only that the job passed. A restore that hit only a `restore-keys` fallback can be stale, and a seed copied from another job's repository holds what that job used, not what this one resolves: the cache a job consumes needs one owner and an exact key saved from a green warm step (#1820).
- Evidence: the first run of #1475 was green while `ha-smoke` logged "Cache not found" and seeded nothing. It passed only because Maven Central did not throttle that time. Two silent causes: the restore path was spelled `~/.m2/repository` while setup-java saves `/home/runner/.m2/repository` (the cache version is a hash of that string), and the `main` cache was 42 MB because `maven-dependency-submission` saved first under the same key (setup-java never overwrites a key). After both fixes: 730 MB restored, 288 MB seeded, and the image's `package` step made 4 requests to Central instead of all of them.
- Check: in the job log, `grep -E "Cache restored from|Cache not found|seeded:"`; list caches with `gh api repos/mgagp/ezkey/actions/caches` (key, ref, size). Docker builds keep their own cache (BuildKit `id=maven-cache`), apart from the runner's: `--no-cache` empties it. Details in [`docs/DEVELOPMENT.md`](../../../../docs/DEVELOPMENT.md) § Continuous Integration.
- Evidence (#1569): Claude Code cloud sessions hit the same class of failure (404 from Central through the session proxy instead of 429). `clean-start.sh` now runs the same seed script there, and the root POM pins every lifecycle plugin (`requirePluginVersions`): unpinned, the host Maven and the image's Maven picked different `maven-jar-plugin` versions, so no seed could be complete.

## Code structure

**14. Put an invariant in one place.** Prefer one owner over a convention each caller must remember.
- Evidence: moving the transaction into `LockingTaskExecutor` fixed every caller at once.
- Evidence: the rule "proof token only while `CREATED`" lived in three places, and #1266 would have added a fourth. Every Admin API exit now asks `EnrollmentBindMaterialPolicy`.

**15. Take secrets out of templates, not configuration.** `local.bru.example` lost its localhost URLs along with the secrets, which broke g4 on a fresh clone (#1264).
