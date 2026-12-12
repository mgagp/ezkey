# Critical review — 2026-12-12 — Enrollment row-lock freshness

- **Target:** [Issue #1793](https://github.com/mgagp/ezkey/issues/1793) at baseline `d6a774f29`
- **Related:** [PR #1789](https://github.com/mgagp/ezkey/pull/1789)
- **Reviewer:** GPT-5.6 Luna, high effort, fresh read-only session
- **Angle:** Lifecycle invariants, PostgreSQL locking, fail-closed decisions, and evidence
- **Verdict:** GO with amendments
- **Amend rate:** 4/5
- **Status:** Closed

| # | Finding | Severity | Decision | Notes |
| --- | --- | --- | --- | --- |
| 1 | Admin lifecycle concurrency extends beyond native locks | S1 | defer | Review the Admin write and audit boundaries in follow-up. The native-lock inventory explicitly accounts for revoke and delete. |
| 2 | Bind and verify read a managed enrollment before locking it | S1 | amend | Refresh under the existing lock. Verify retains the values used for proof before refresh. |
| 3 | A change to the SQL status predicate alone cannot prove field freshness | S2 | amend | Run live HTTP requests while a separate transaction commits an enrollment name and version change. Observe the lock wait in PostgreSQL and check the committed result. |
| 4 | Lock and refresh errors must abort the operation | S2 | amend | Propagate the error. Refuse changed proof or expiry without writing to the locked enrollment from a second transaction. |
| 5 | Record the transaction rule in the repo | S3 | amend | Keep the rule in [Lifecycle Governance](../../../../docs/LIFECYCLE_GOVERNANCE.md#enrollment-reads-under-native-row-locks). |

## Lessons

- A SQL predicate can establish the committed state required to lock a row while the ORM still supplies other fields from a managed instance.
- Record a measured lock wait and the resulting committed row when a test depends on transaction ordering.

## Follow-up

- Review Admin revoke, deactivate, reactivate, delete, bulk operations, and recovery as a lifecycle concurrency topic. Review the enrollment expiry persistence boundary with the same focus.
