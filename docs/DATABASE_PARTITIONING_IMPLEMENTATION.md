# Database Partitioning Implementation Summary

## Overview

This document summarizes the implementation of database table partitioning for EZKEY, focusing on high-volume tables that benefit from monthly range partitioning.

**Implementation Date:** January 2025  
**Status:** ✅ Completed  
**Tables Partitioned:** 2 (`ezkey_auth_attempt`, `ezkey_audit_log`)

---

## Implementation Summary

### Tables Partitioned

#### 1. ezkey_auth_attempt

- **Partitioning Strategy:** Monthly range partitioning by `created_at`
- **Migration:** V23__partition_auth_attempt_by_month.sql
- **Partition Naming:** `ezkey_auth_attempt_YYYY_MM` (e.g., `ezkey_auth_attempt_2025_01`)
- **Indexes Created:**
  - `idx_auth_attempt_enrollment_created` - for enrollment queries with created_at
  - `idx_auth_attempt_expires_at` - for expiration cleanup jobs
  - `idx_auth_attempt_status` - for status filtering

#### 2. ezkey_audit_log

- **Partitioning Strategy:** Composite: RANGE by `created_at` (monthly), then LIST by `api_name` per month (ADMIN_API, AUTH_API, INTEGRATION_API)
- **Migration:** V24__partition_audit_log_by_month.sql
- **Partition Naming:** `ezkey_audit_log_YYYY_MM` (monthly parent), then `ezkey_audit_log_YYYY_MM_admin`, `_auth`, `_integration` (sub-partitions)
- **Indexes Created:**
  - `idx_audit_log_event_type` - for event type queries
  - `idx_audit_log_status` - for status queries
  - `idx_audit_log_ip_address` - for IP address queries
  - `idx_audit_log_created_at` - for date range queries
  - `idx_audit_log_api_event` - for API + event type queries
  - `idx_audit_log_enrollment` - for enrollment tracking
  - `idx_audit_log_admin` - for admin tracking

---

## Automatic Partition Creation

### Security Design: SECURITY DEFINER Function

**Migration:** `V4__partitioning_auth_audit_and_function.sql` creates the function. `V33__partition_attach_without_writer_deadlock.sql` replaces the body. `V37__partition_lock_timeout_under_deadlock_timeout.sql` sets a 500ms `lock_timeout` ceiling. `V38__partition_attach_busy_instead_of_lock_timeout.sql` sets `lock_timeout` to `least(500ms, deadlock_timeout / 2)` and returns NULL when the attach is busy (#1656). Signature unchanged. `V39__partition_bounds_utc_months.sql` fixes the bounds (#1359): see *Time-zone rule* below. Attaching an `ezkey_auth_attempt` month takes `SHARE ROW EXCLUSIVE` on `ezkey_audit_log`, so audit writes stall up to the lock timeout per attempt; this wait is accepted (#1656). A `deadlock_timeout` under 2 ms fails closed with `22023`. The caller sets `statement_timeout` from `PartitionSchedulerService.STATEMENT_TIMEOUT` with `set_config` in the same transaction before the call (`is_local` true); a `SET LOCAL` inside the function does not bound that statement. A `57014` is not retried and that target is recorded FAILED. The worst case is attempts × (statement_timeout + backoff) × every target at the 12-month cap, and that product stays under ShedLock `lockAtMostFor` PT10M; `worstCaseLockTimeoutStaysInsideShedLock` checks it. The opposite-lock proof is `PartitionAttachOppositeLockPostgresTest`; the 300-run stress proof is gated by `EZKEY_PARTITION_DEADLOCK_RUNS`.

**Bootstrap side of the cycle (#1766).** When the MFA bootstrap is the `40P01`/`55P03` victim instead of the DDL, its transaction rolls back completely and `AdminBootstrapService` retries it (3 attempts, then startup fails visibly). Decision and reason: [`HA-JOB-COORDINATION.md`](HA-JOB-COORDINATION.md). Proof: `AdminBootstrapVictimPostgresTest` (real `40P01`, rollback, Spring translation) and `AdminBootstrapLockConflictTest` (retry, exhaustion, no credential emitted).

**Approach:** Uses PostgreSQL `SECURITY DEFINER` function to maintain role separation:

- **Function:** `create_monthly_partition()` owned by owner role (EZKEY_owner)
- **Application Role:** Only needs EXECUTE privilege (not CREATE TABLE)
- **Security:** Function executes with owner privileges, maintaining separation of duties

**Why This Approach:**
- ✅ Maintains security best practices (principle of least privilege)
- ✅ Supports operator-visible audit (separation of DDL vs DML privileges)
- ✅ Application role doesn't need DDL privileges
- ✅ Function validates inputs to prevent SQL injection

### PartitionSchedulerService

**Location:** `ezkey-core/src/main/java/org/ezkey/database/service/PartitionSchedulerService.java`

**Functionality:**
- Creates or verifies the current month on the platform clock (UTC in production) and the next `months-ahead` months (default 3) for both partitioned tables. Only that month selection uses the clock. The bounds passed to `create_monthly_partition` are UTC month starts, whatever the JVM or JDBC session time zone (*Time-zone rule* below)
- Runs at Admin API startup and daily at 1 AM (configurable)
- Uses SECURITY DEFINER function (no DDL privileges needed)
- Idempotent — the function returns false when the partition already exists, and NULL when the attach is busy. Idempotent does not mean concurrency-safe (#1656): the body takes `pg_advisory_xact_lock` and uses `ATTACH PARTITION`. `lock_timeout` is `least(500ms, deadlock_timeout / 2)`, so the opposite lock order from MFA bootstrap is `lock_not_available` rather than `40P01`. The function catches that error and returns NULL; the scheduler backs off outside the transaction and retries
- For `ezkey_auth_attempt`: one monthly partition
- For `ezkey_audit_log`: one monthly partition plus three LIST(api_name) sub-partitions (_admin, _auth, _integration)
- On any failure: `ezkey_scheduled_job_last_run` row `PARTITION_CREATION` becomes `FAILED` (exception class name only) and alert `PARTITION_CREATION_FAILED` is raised. A later clean run records `SUCCESS` and resolves the alert with `PARTITION_HORIZON_RESTORED`
- No DEFAULT partition. Rows outside the horizon must fail so purge and archive stay month-shaped

**Why three months ahead:** the daily job can fail for a whole month (grants drift is the example). Creating only the next month means December is missing on 1 December if November's runs all failed. Three future months means a month of failures still leaves the next two months already created, and the alert is open the whole time.

**Configuration Properties:**
```properties
# Enable/disable partition scheduler (default: true)
ezkey.database.partition.scheduler.enabled=true

# Cron expression for schedule (default: 0 0 1 * * ? - daily at 1 AM)
ezkey.database.partition.scheduler.cron=0 0 1 * * ?

# Future months beyond the month selected by the platform clock (default: 3, clamped to 1-12)
ezkey.database.partition.scheduler.months-ahead=3

# Create or verify the horizon when Admin API is ready (default: true)
ezkey.database.partition.scheduler.startup-enabled=true
```

**Time-zone rule (#1359):** every month partition of `ezkey_auth_attempt` and `ezkey_audit_log` spans [first instant of a UTC month, first instant of the next UTC month) and carries that month as `YYYY_MM` in its name, whatever the JVM, JDBC or database time zone. Before V39 the scheduler sent zone-less bounds that PostgreSQL read in the session zone (PgJDBC sets it from the JVM zone): west of UTC that left a gap at the start of each month (sign-ins fail, audit rows are lost), east of UTC the partition overlapped the previous month and was refused. Since V39 the scheduler sends `OffsetDateTime` at UTC and `create_monthly_partition` refuses any other bound or name with `22023` before taking its lock (fail-closed). V39 also audits existing months, under the function's advisory lock so a running scheduler cannot interleave. An empty misaligned month is dropped and rebuilt on its UTC month. A misaligned month that holds rows (for example an install that ran with `TZ=America/Toronto` in `docker/.env`) is kept on its local bounds, because MFA and audit rows are never moved across partitions; the month after it is created from its upper bound to the end of that UTC month, so the scheduler's next exact UTC month abuts it. V39 also ensures the current and next UTC months. Such a kept month stays until it is purged; every later month is UTC. The scheduler month is selected from the injected UTC clock (`EzkeyClockConfiguration`), not the JVM default zone, so a far-east or far-west host that has already crossed (or not yet crossed) the month boundary still gets the UTC month. Proofs: `PartitionBoundsTimeZonePostgresTest` (scheduler under Toronto and Tokyo), `PartitionBoundsUtcMigrationPostgresTest` (fixed-instant local months including December→January splits for Tokyo, Kiritimati and Pago_Pago, then V39), `PartitionSchedulerServiceTest` month-boundary horizon cases.

**How It Works:**
1. At startup, one instance takes ShedLock `DB_PARTITION_CREATION` (same name as the daily job). If another instance holds it, startup skips and does not record a failure
2. Selects the current month from the platform clock (UTC in production) through `months-ahead` future months. The function bounds are UTC month starts (`OffsetDateTime` at UTC)
3. Calls `create_monthly_partition()` for `ezkey_auth_attempt` and `ezkey_audit_log`. Each call commits on its own. Idempotent does not mean concurrency-safe: the function locks with `pg_advisory_xact_lock` before the exists-check, sets `lock_timeout` to `least(500ms, deadlock_timeout / 2)` (so a lock cycle is `lock_not_available` rather than `40P01`), catches that error and returns NULL, and creates the table standalone before `ATTACH PARTITION` (#1656). A busy result, and a raised `55P03` if that catch is absent, is retried with a backoff that holds no connection, a bounded number of times, before the horizon is recorded FAILED. A `57014` is not retried and that target is recorded FAILED
4. Records SUCCESS, or FAILED plus the operator alert
5. The daily job repeats the same horizon under `@SchedulerLock`

ShedLock behaviour of the daily job is unchanged. See `docs/HA-JOB-COORDINATION.md`.

---

## Migration Steps Executed

### V23: Partition ezkey_auth_attempt

1. ✅ Created partitioned table structure (`ezkey_auth_attempt_partitioned`)
2. ✅ Created initial partitions for current month and next month
3. ✅ Migrated existing data from old table
4. ✅ Created indexes on partitioned table
5. ✅ Swapped tables (renamed old to backup, new to original name)
6. ✅ Dropped old table

### V24: Partition ezkey_audit_log (composite)

1. ✅ Created partitioned table structure (RANGE by created_at)
2. ✅ Created initial monthly partitions for current month and next month, each with LIST(api_name) sub-partitions (_admin, _auth, _integration)
3. ✅ Created indexes on partitioned table (propagated to all sub-partitions)

---

## Verification Steps

### 1. Verify Partition Creation

```sql
-- Check partitions for ezkey_auth_attempt
SELECT 
    schemaname,
    tablename,
    pg_size_pretty(pg_total_relation_size(schemaname||'.'||tablename)) AS size
FROM pg_tables
WHERE tablename LIKE 'ezkey_auth_attempt_%'
ORDER BY tablename;

-- Check partitions for ezkey_audit_log (monthly parents and api_name sub-partitions)
SELECT 
    schemaname,
    tablename,
    pg_size_pretty(pg_total_relation_size(schemaname||'.'||tablename)) AS size
FROM pg_tables
WHERE tablename LIKE 'ezkey_audit_log_%'
ORDER BY tablename;
-- Expect: ezkey_audit_log_YYYY_MM, ezkey_audit_log_YYYY_MM_admin, _auth, _integration per month
```

### 2. Verify Partition Pruning

```sql
-- ezkey_auth_attempt: prune by created_at
EXPLAIN (ANALYZE, COSTS OFF)
SELECT * FROM ezkey_auth_attempt
WHERE created_at >= '2025-01-01' AND created_at < '2025-02-01';
-- Expect: Partition Pruning in plan, only the matching monthly partition scanned

-- ezkey_audit_log: prune by created_at and api_name (sub-partition pruning)
EXPLAIN (ANALYZE, COSTS OFF)
SELECT * FROM ezkey_audit_log
WHERE created_at >= '2025-01-01' AND created_at < '2025-02-01'
  AND api_name = 'AUTH_API';
-- Expect: Only the ezkey_audit_log_YYYY_MM_auth sub-partition scanned (month + api_name pruning)
```

### 3. Verify Data Integrity

```sql
-- Compare record counts (should match)
SELECT COUNT(*) FROM ezkey_auth_attempt;
SELECT COUNT(*) FROM ezkey_audit_log;

-- Verify data distribution across partitions
SELECT 
    TO_CHAR(created_at, 'YYYY-MM') AS month,
    COUNT(*) AS record_count
FROM ezkey_auth_attempt
GROUP BY TO_CHAR(created_at, 'YYYY-MM')
ORDER BY month;
```

---

## Performance Benefits

### Query Performance

- **Partition Pruning:** Queries with `created_at` filters automatically exclude irrelevant partitions
- **Smaller Indexes:** Indexes are local to each partition, improving maintenance and query performance
- **Parallel Queries:** PostgreSQL can scan multiple partitions in parallel when needed

### Data Lifecycle Management

- **Efficient Archival:** Old partitions can be archived/dropped as a unit
- **Reduced Storage Costs:** Old data can be moved to cheaper storage
- **Simplified Retention:** Enforces retention policies at partition level

---

## Maintenance Procedures

### Creating Partitions Manually

If needed, partitions can be created manually:

```sql
-- ezkey_auth_attempt: single monthly partition
CREATE TABLE ezkey_auth_attempt_2025_03
PARTITION OF ezkey_auth_attempt
FOR VALUES FROM ('2025-03-01') TO ('2025-04-01');

-- ezkey_audit_log: monthly partition + LIST(api_name) sub-partitions
CREATE TABLE ezkey_audit_log_2025_03
PARTITION OF ezkey_audit_log
FOR VALUES FROM ('2025-03-01') TO ('2025-04-01')
PARTITION BY LIST (api_name);
CREATE TABLE ezkey_audit_log_2025_03_admin PARTITION OF ezkey_audit_log_2025_03 FOR VALUES IN ('ADMIN_API');
CREATE TABLE ezkey_audit_log_2025_03_auth PARTITION OF ezkey_audit_log_2025_03 FOR VALUES IN ('AUTH_API');
CREATE TABLE ezkey_audit_log_2025_03_integration PARTITION OF ezkey_audit_log_2025_03 FOR VALUES IN ('INTEGRATION_API');
```

### Archiving Old Partitions

For operator-visible audit (7-year retention for audit logs):

```sql
-- Example: Archive partition older than retention period
-- This would be part of a scheduled cleanup job
-- Note: Actual archival depends on your backup/archival system
```

### Monitoring Partition Sizes

```sql
-- Monitor partition sizes
SELECT 
    schemaname,
    tablename,
    pg_size_pretty(pg_total_relation_size(schemaname||'.'||tablename)) AS size,
    pg_size_pretty(pg_relation_size(schemaname||'.'||tablename)) AS table_size,
    pg_size_pretty(pg_total_relation_size(schemaname||'.'||tablename) - pg_relation_size(schemaname||'.'||tablename)) AS indexes_size
FROM pg_tables
WHERE tablename LIKE 'ezkey_audit_log_%' OR tablename LIKE 'ezkey_auth_attempt_%'
ORDER BY pg_total_relation_size(schemaname||'.'||tablename) DESC;
```

---

## Configuration

### Application Properties

Add to `application.properties`:

```properties
# Partition Scheduler Configuration
ezkey.database.partition.scheduler.enabled=true
ezkey.database.partition.scheduler.cron=0 0 1 * * ?
```

### Production Setup: Database Roles

**Important:** In production environments with separated database roles:

1. **Function Ownership:**
   ```sql
   -- Function must be owned by owner role
   ALTER FUNCTION create_monthly_partition(TEXT, TEXT, TIMESTAMPTZ, TIMESTAMPTZ) 
   OWNER TO EZKEY_owner;
   ```

2. **Application Role Permissions:**
   ```sql
   -- Grant EXECUTE to application role (no CREATE TABLE needed)
   GRANT EXECUTE ON FUNCTION create_monthly_partition(TEXT, TEXT, TIMESTAMPTZ, TIMESTAMPTZ) 
   TO EZKEY_app;
   ```

3. **Security:**
   - Function uses `SECURITY DEFINER` to execute with owner privileges
   - Application role only needs EXECUTE privilege
   - Function validates inputs to prevent SQL injection

### Disabling Partition Scheduler

If you need to disable automatic partition creation:

```properties
ezkey.database.partition.scheduler.enabled=false
```

**Note:** Partitions must be created manually if scheduler is disabled. In production, consider using pg_cron or external scheduler instead.

---

## Troubleshooting

### Partition Creation Fails

**Symptoms:** Dashboard operational job `PARTITION_CREATION` is `FAILED`, and alert `PARTITION_CREATION_FAILED` is open (Alerts page, Global Admin). Inserts into `ezkey_auth_attempt` or `ezkey_audit_log` fail at a month boundary with `no partition of relation ... found` if the horizon was not created in time.

**Possible Causes:**
- `ezkey_admin` lost EXECUTE on `create_monthly_partition` (grants drift)
- Function owner is not the migrate role, so SECURITY DEFINER cannot create the child table
- Invalid date range rejected by the function

**Solution:**
- Read `last_error_summary` on `ezkey_scheduled_job_last_run` (exception class name) and the API log for the stack
- Restore EXECUTE for the application role (`scripts/db/apply-grants.sql`). The role does not need CREATE TABLE
- Restart Admin API or wait for the next daily run. A clean run resolves the alert

There is no DEFAULT partition to catch the uncovered month. Add one only if you accept rows that month-based purge cannot see.

### Partition Pruning Not Working

**Symptoms:** Queries scan all partitions even with date (or api_name) filters

**Possible Causes:**
- Query doesn't include `created_at` filter (required for both tables)
- For audit_log: adding `api_name` filter prunes to a single sub-partition per month
- Date filter uses wrong format or partition boundaries don't match query range

**Solution:**
- Ensure queries include `created_at` filter; for audit_log, add `api_name` when filtering by API
- Use `EXPLAIN (ANALYZE, COSTS OFF)` to verify partition pruning in the plan

---

## Future Considerations

### Sub-Partitioning

- **ezkey_audit_log:** ✅ Implemented. Each month is sub-partitioned by LIST(api_name) into _admin, _auth, _integration for partition pruning when filtering by API.
- **ezkey_auth_attempt:** Sub-partition by `enrollment_id` (hash) only if >100M records/month; not needed initially.

### Tenant-Based Partitioning

For multi-tenant SaaS deployments:

- Partition by `tenant_id` for complete tenant isolation
- Requires application-level routing

**Status:** Documented for future evaluation, not needed initially

---

## Flyway greenfield patterns (pre-production)

Ezkey has **no production database** yet. Each new Flyway migration should read as if the schema
were designed **once, correctly**, rather than as a minimal patch on an earlier gap.

### Partitioned table identity

| Table | Partition key | Row identity / FK target |
|-------|---------------|----------------------------|
| `ezkey_auth_attempt` | `created_at` (RANGE) | `(auth_attempt_id, created_at)` — PK in V4 |
| `ezkey_audit_log` | `created_at` (RANGE) + `api_name` (LIST) | `(audit_log_id, created_at, api_name)` if a FK is ever needed; **no PK on parent today** |

PostgreSQL requires unique constraints on partitioned parents to **include all partition key
columns** at every level. `auth_attempt` needs only `created_at`; `audit_log` also requires
`api_name`. A naive `PRIMARY KEY (audit_log_id, created_at)` fails at migrate time (`SQLSTATE 0A000`).

### Referencing audit entries from other tables

**Pattern A — live FK while target row must exist:** composite columns matching the full partition
key. Example: audit log → auth attempt uses `(auth_attempt_id, auth_attempt_created_at)` (RANGE
only). A hypothetical FK to audit log would need `(audit_log_id, created_at, api_name)`.

**Pattern B — durable operational overlay (survives purge):** store immutable snapshot
`(audit_log_id, audit_log_created_at)` **without FK**. Used by
`ezkey_audit_entry_integrity_conciliation` (B2.6): the operator act must persist after
archive-sealed audit partitions are physically deleted. `audit_log_id` is globally unique; the
snapshot is sufficient for lookup and operator-visible narrative without encoding `api_name`.

Do **not** assume audit rows are permanent. Lifecycle progression
(`ACTIVE → SEALED → [EXPORTED] → PURGEABLE → PURGED`) authorizes physical deletion via
`AuditLogService.purgeLifecycleEligibleLogs()` once covering checkpoints are `PURGEABLE`.
A FK without `ON DELETE` semantics would block purge; `CASCADE` would destroy operator-visible narrative.

### Agent rule of thumb

1. Check whether the target table is partitioned (`V4` migrations) and whether it uses LIST
   sub-partitioning (`api_name` on audit log).
2. If RANGE-only (auth attempt): composite `(id, created_at)` for FK targets.
3. If RANGE+LIST (audit log): FK target shape is `(audit_log_id, created_at, api_name)` — prefer
   snapshot-without-FK when the row must outlive purge.
4. Ask whether the referencing row must **outlive** audit partition purge → snapshot without FK.

See also: `ezkey-core/AGENTS.md` (§ Partitioned tables and Flyway).

---

## Security and Compliance

### Role Separation

**Production Best Practice:**
- **EZKEY_owner:** DDL privileges (CREATE TABLE, ALTER TABLE) - used by Flyway
- **EZKEY_app:** DML privileges only (SELECT, INSERT, UPDATE, DELETE) - used by application

**Implementation:**
- Partition creation uses `SECURITY DEFINER` function
- Application role only needs EXECUTE privilege (not CREATE TABLE)
- Maintains operator-visible audit (separation of duties)

**See:** `docs/DATABASE_PARTITIONING_SECURITY_ANALYSIS.md` for detailed security analysis

## References

- **Partitioning Plan:** See main partitioning analysis document
- **Compliance Considerations:** `docs/DATABASE_PARTITIONING_COMPLIANCE_CONSIDERATIONS.md`
- **Security Analysis:** `docs/DATABASE_PARTITIONING_SECURITY_ANALYSIS.md`
- **PostgreSQL Partitioning:** https://www.postgresql.org/docs/current/ddl-partitioning.html
- **PostgreSQL SECURITY DEFINER:** https://www.postgresql.org/docs/current/sql-createfunction.html
- **Migration Files:**
  - `ezkey-core/src/main/resources/db/migration/V4__partitioning_auth_audit_and_function.sql`
    (partitioned tables + `create_monthly_partition`)
- **Service Implementation:**
  - `ezkey-core/src/main/java/org/ezkey/database/service/PartitionSchedulerService.java`

---

**Document Version:** 1.1  
**Last Updated:** March 2025  
**Status:** Implementation Complete (audit_log composite RANGE+LIST(api_name))  
**Next Review:** After production deployment

