-- ============================================================================
-- Ezkey Migration V38: partition attach returns busy instead of lock timeout (#1656)
-- ============================================================================
-- Description: Replaces create_monthly_partition again. V37 is unchanged
--              (an applied migration is immutable). V37's lock_timeout of 500ms
--              cancels the conflicting ATTACH, and PostgreSQL logs
--              "canceling statement due to lock timeout" for every collision.
--              The quality-gate rule containers.postgresLockWait (#1662) is red
--              on a single such line. This body catches SQLSTATE 55P03
--              (lock_not_available) and returns NULL. The scheduler treats NULL
--              as busy and backs off outside the transaction.
--
--              lock_timeout is least(500ms, deadlock_timeout / 2). A fixed 500ms
--              is above a 400ms deadlock_timeout, and the deadlock detector
--              then raises 40P01 before the lock timer. Half of the session
--              value stays strictly under it. Integer division means a
--              deadlock_timeout under 2 ms leaves no positive lock_timeout
--              strictly under it. The function then raises 22023
--              (invalid_parameter_value) instead of disabling lock_timeout.
--              That refusal is fail-closed.
--
--              Attaching an ezkey_auth_attempt month takes SHARE ROW EXCLUSIVE
--              on ezkey_audit_log, so audit writes stall up to the lock timeout
--              per attempt; this wait is accepted (#1656).
--
--              statement_timeout is not set in this body. PostgreSQL arms that
--              timer when the client statement starts, so SET LOCAL here would
--              not bound this call. The caller applies
--              PartitionSchedulerService.STATEMENT_TIMEOUT with set_config in
--              the same transaction before the call. is_local is true, so the
--              setting ends with the transaction. A 57014 (query_canceled) is
--              not caught here and is not retried: that target is recorded
--              FAILED (fail-closed). lock_timeout bounds one lock wait, not
--              the call. The scheduler's worst case is attempts times
--              (statement_timeout + backoff) times every target, and that
--              product stays under ShedLock lockAtMostFor PT10M.
--
--              The advisory lock, the exists-check, and standalone CREATE plus
--              ATTACH are unchanged. LIKE still omits INCLUDING IDENTITY.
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
    deadlock_ms integer;
    lock_ms integer;
BEGIN
    -- Reject bad names before waiting on the advisory lock.
    IF p_table_name NOT IN ('ezkey_auth_attempt', 'ezkey_audit_log') THEN
        RAISE EXCEPTION 'Invalid table name: %. Only ezkey_auth_attempt and ezkey_audit_log are allowed.', p_table_name;
    END IF;

    IF p_partition_name !~ '^ezkey_(auth_attempt|audit_log)_\d{4}_\d{2}$' THEN
        RAISE EXCEPTION 'Invalid partition name format: %. Expected format: ezkey_<table>_YYYY_MM', p_partition_name;
    END IF;

    -- statement_timeout is not set here. PostgreSQL arms that timer when the
    -- client statement starts, so SET LOCAL in this body would not bound the
    -- call. The scheduler runs set_config('statement_timeout', ..., true) in
    -- the same transaction before this statement (#1656).

    -- least(500ms, deadlock_timeout / 2). The text of an interval is not a legal
    -- lock_timeout value, so the half is taken in milliseconds (#1656).
    deadlock_ms := (
        SELECT round(EXTRACT(EPOCH FROM current_setting('deadlock_timeout')::interval) * 1000)::integer
    );
    lock_ms := LEAST(500, deadlock_ms / 2);
    IF lock_ms IS NULL OR lock_ms < 1 OR lock_ms >= deadlock_ms THEN
        RAISE EXCEPTION 'deadlock_timeout of % ms leaves no positive lock_timeout strictly under it', deadlock_ms
            USING ERRCODE = '22023';
    END IF;
    PERFORM set_config('lock_timeout', lock_ms::text || 'ms', true);

    -- Caught here, 55P03 does not reach the client and is not logged as a
    -- cancelled statement. NULL means busy. Anything else, including 40P01,
    -- still propagates. The block starts at the advisory lock so that wait is
    -- covered too.
    BEGIN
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
    EXCEPTION
        WHEN lock_not_available THEN
            RETURN NULL;
    END;
END;
$$;

-- CREATE OR REPLACE keeps existing EXECUTE grants. Repeat the revoke so a
-- database that somehow still grants PUBLIC loses it. apply-grants.sql owns
-- the ezkey_admin EXECUTE grant.
REVOKE EXECUTE ON FUNCTION create_monthly_partition(TEXT, TEXT, TIMESTAMPTZ, TIMESTAMPTZ) FROM PUBLIC;

COMMENT ON FUNCTION create_monthly_partition IS
'Creates a monthly partition for ezkey_auth_attempt (one partition) or ezkey_audit_log (month plus LIST(api_name) sub-partitions _admin, _auth, _integration). '
'SECURITY DEFINER. Idempotent (true if created, false if it already existed) does not mean concurrency-safe (#1656): '
'pg_advisory_xact_lock serializes callers. lock_timeout is least(500ms, deadlock_timeout / 2), so a lock cycle is lock_not_available rather than 40P01 even when the server deadlock_timeout is below 1s. '
'A deadlock_timeout under 2 ms leaves no positive lock_timeout strictly under it, and the function raises 22023 instead of disabling the lock timer (fail-closed). '
'The function catches lock_not_available and returns NULL (busy) so PostgreSQL does not log a cancelled statement. The scheduler backs off outside the transaction and retries. '
'statement_timeout is set by the caller, in the same transaction, before this statement. A SET LOCAL inside this body would not bound the call. '
'The table is created standalone then ATTACH PARTITION. Signature and bounds are unchanged (#1359 is a later change).';
