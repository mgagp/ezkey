-- ============================================================================
-- Ezkey Migration V37: lock_timeout under deadlock_timeout (#1656)
-- ============================================================================
-- Description: Replaces create_monthly_partition again. V33 is unchanged
--              (an applied migration is immutable). V33's ATTACH PARTITION
--              still locks foreign-key targets one at a time. MFA bootstrap
--              holds ezkey_enrollment and then updates ezkey_admin, the
--              opposite order. V33's lock_timeout of 2s is above PostgreSQL's
--              default deadlock_timeout of 1s, so the deadlock detector raises
--              40P01 before the lock timer raises 55P03, and the scheduler's
--              55P03 retry never runs.
--
--              This body is V33 with lock_timeout set to 500ms, strictly under
--              that 1s deadlock_timeout. The conflicting statement is cancelled
--              (55P03) and its locks are released. PartitionSchedulerService
--              retries after a backoff that holds no connection. The advisory
--              lock, the exists-check, and standalone CREATE plus ATTACH are
--              unchanged. LIKE still omits INCLUDING IDENTITY.
--
--              Signature and bound handling are unchanged. #1359 stays a later
--              change to this same function.
--
-- Author: Ezkey contributors
-- Date: 2026-12
-- ============================================================================

CREATE OR REPLACE FUNCTION create_monthly_partition(
    p_table_name TEXT,
    p_partition_name TEXT,
    p_start_date TIMESTAMPTZ,
    p_end_date TIMESTAMPTZ
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    spec record;
    leaf text;
    range_chk text;
    list_chk text;
BEGIN
    -- Reject bad names before waiting on the advisory lock.
    IF p_table_name NOT IN ('ezkey_auth_attempt', 'ezkey_audit_log') THEN
        RAISE EXCEPTION 'Invalid table name: %. Only ezkey_auth_attempt and ezkey_audit_log are allowed.', p_table_name;
    END IF;

    IF p_partition_name !~ '^ezkey_(auth_attempt|audit_log)_\d{4}_\d{2}$' THEN
        RAISE EXCEPTION 'Invalid partition name format: %. Expected format: ezkey_<table>_YYYY_MM', p_partition_name;
    END IF;

    -- Bound every lock this function takes, including the advisory lock.
    -- 500ms is under PostgreSQL's default deadlock_timeout (1s), so a cycle
    -- with MFA bootstrap becomes 55P03 instead of 40P01. The scheduler retries
    -- 55P03. Both ezkey_audit_log and ezkey_auth_attempt use this setting (#1656).
    PERFORM set_config('lock_timeout', '500ms', true);

    -- One transaction-scoped lock for every caller, before the exists-check,
    -- so two nodes cannot both decide the partition is missing. Constant key
    -- (not per month): the parent locks are cluster-wide anyway.
    PERFORM pg_advisory_xact_lock(hashtext('ezkey.create_monthly_partition')::bigint);

    -- relkind 'r' = regular table (ezkey_auth_attempt month), 'p' = partitioned
    -- table (ezkey_audit_log month, itself LIST-partitioned by api_name).
    IF EXISTS (SELECT 1 FROM pg_class WHERE relname = p_partition_name AND relkind IN ('r', 'p')) THEN
        RAISE NOTICE 'Partition % already exists, skipping creation', p_partition_name;
        RETURN false;
    END IF;

    range_chk := p_partition_name || '_range_chk';

    IF p_table_name = 'ezkey_audit_log' THEN
        -- Standalone partitioned table, then ATTACH. Not a direct child of the parent.
        EXECUTE format(
            'CREATE TABLE %I (LIKE ezkey_audit_log INCLUDING DEFAULTS INCLUDING CONSTRAINTS INCLUDING GENERATED INCLUDING INDEXES) PARTITION BY LIST (api_name)',
            p_partition_name
        );
        EXECUTE format(
            'ALTER TABLE %I ADD CONSTRAINT %I CHECK (created_at >= %L::timestamptz AND created_at < %L::timestamptz)',
            p_partition_name,
            range_chk,
            p_start_date,
            p_end_date
        );
        EXECUTE format(
            'ALTER TABLE ezkey_audit_log ATTACH PARTITION %I FOR VALUES FROM (%L) TO (%L)',
            p_partition_name,
            p_start_date,
            p_end_date
        );
        EXECUTE format('ALTER TABLE %I DROP CONSTRAINT %I', p_partition_name, range_chk);

        -- Leaves too: standalone then ATTACH, same lock shape as the month.
        FOR spec IN
            SELECT * FROM (VALUES
                ('ADMIN_API'::text, '_admin'::text),
                ('AUTH_API', '_auth'),
                ('INTEGRATION_API', '_integration')
            ) AS t(api_value, suffix)
        LOOP
            leaf := p_partition_name || spec.suffix;
            list_chk := leaf || '_list_chk';
            EXECUTE format(
                'CREATE TABLE %I (LIKE %I INCLUDING DEFAULTS INCLUDING CONSTRAINTS INCLUDING GENERATED INCLUDING INDEXES)',
                leaf,
                p_partition_name
            );
            EXECUTE format(
                'ALTER TABLE %I ADD CONSTRAINT %I CHECK (api_name = %L)',
                leaf,
                list_chk,
                spec.api_value
            );
            EXECUTE format(
                'ALTER TABLE %I ATTACH PARTITION %I FOR VALUES IN (%L)',
                p_partition_name,
                leaf,
                spec.api_value
            );
            EXECUTE format('ALTER TABLE %I DROP CONSTRAINT %I', leaf, list_chk);
        END LOOP;

        RAISE NOTICE 'Created partition % and sub-partitions _admin, _auth, _integration for table ezkey_audit_log', p_partition_name;
    ELSE
        EXECUTE format(
            'CREATE TABLE %I (LIKE %I INCLUDING DEFAULTS INCLUDING CONSTRAINTS INCLUDING GENERATED INCLUDING INDEXES)',
            p_partition_name,
            p_table_name
        );
        EXECUTE format(
            'ALTER TABLE %I ADD CONSTRAINT %I CHECK (created_at >= %L::timestamptz AND created_at < %L::timestamptz)',
            p_partition_name,
            range_chk,
            p_start_date,
            p_end_date
        );
        EXECUTE format(
            'ALTER TABLE %I ATTACH PARTITION %I FOR VALUES FROM (%L) TO (%L)',
            p_table_name,
            p_partition_name,
            p_start_date,
            p_end_date
        );
        EXECUTE format('ALTER TABLE %I DROP CONSTRAINT %I', p_partition_name, range_chk);
        RAISE NOTICE 'Created partition: % for table: %', p_partition_name, p_table_name;
    END IF;
    RETURN true;
END;
$$;

-- CREATE OR REPLACE keeps existing EXECUTE grants. Repeat the revoke so a
-- database that somehow still grants PUBLIC loses it. apply-grants.sql owns
-- the ezkey_admin EXECUTE grant.
REVOKE EXECUTE ON FUNCTION create_monthly_partition(TEXT, TEXT, TIMESTAMPTZ, TIMESTAMPTZ) FROM PUBLIC;

COMMENT ON FUNCTION create_monthly_partition IS
'Creates a monthly partition for ezkey_auth_attempt (one partition) or ezkey_audit_log (month plus LIST(api_name) sub-partitions _admin, _auth, _integration). '
'SECURITY DEFINER. Idempotent (true if created, false if it already existed) does not mean concurrency-safe (#1656): '
'pg_advisory_xact_lock serializes callers, lock_timeout is 500ms (under deadlock_timeout, so a lock cycle is 55P03 rather than 40P01, #1656), and the table is created standalone then ATTACH PARTITION. '
'Signature and bounds are unchanged (#1359 is a later change).';
