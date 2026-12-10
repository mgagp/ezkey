-- ============================================================================
-- Ezkey Migration V39: partition bounds are UTC months (#1359)
-- ============================================================================
-- Description: Replaces create_monthly_partition again (V38 is unchanged: an
--              applied migration is immutable), then audits the month
--              partitions that already exist.
--
--              Rule: every month partition of ezkey_auth_attempt and
--              ezkey_audit_log spans [first instant of a UTC month, first
--              instant of the next UTC month) and is named after that month.
--              The scheduler used to send zone-less bounds, which PostgreSQL
--              read in the session zone (the JVM zone through PgJDBC). Under a
--              JVM west of UTC that left a gap at the start of each month
--              (sign-ins fail, audit rows are lost); east of UTC it overlapped
--              the previous month and the CREATE failed.
--
--              Function: the body is V38's, plus a check before the advisory
--              lock. Bounds that are not exactly one UTC month, or a name whose
--              YYYY_MM is not that month, raise 22023 (invalid_parameter_value).
--              Fail-closed: a wrong bound must not be created silently.
--              Signature, return values and locking are unchanged.
--
--              Audit: a month partition with any other bounds was created
--              under a non-UTC session (V4 under a non-UTC Flyway session, or
--              the scheduler under a non-UTC JVM). An empty one is detached,
--              dropped and recreated with the UTC bounds of the month in its
--              name. One that holds rows stops this migration with the list of
--              names: moving MFA and audit rows between months is an operator
--              decision, not a silent side effect. The Docker images set no TZ
--              and run in UTC, so a database that only ever ran them is
--              expected to have nothing to fix.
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
    utc_month timestamp;
BEGIN
    -- Reject bad names before waiting on the advisory lock.
    IF p_table_name NOT IN ('ezkey_auth_attempt', 'ezkey_audit_log') THEN
        RAISE EXCEPTION 'Invalid table name: %. Only ezkey_auth_attempt and ezkey_audit_log are allowed.', p_table_name;
    END IF;

    IF p_partition_name !~ '^ezkey_(auth_attempt|audit_log)_\d{4}_\d{2}$' THEN
        RAISE EXCEPTION 'Invalid partition name format: %. Expected format: ezkey_<table>_YYYY_MM', p_partition_name;
    END IF;

    -- Bounds are one UTC month, named after that month (#1359). Anything else
    -- would leave a gap (inserts fail, audit rows are lost) or an overlap next
    -- to the existing UTC months, so it is refused before the advisory lock.
    IF p_start_date IS NULL OR p_end_date IS NULL THEN
        RAISE EXCEPTION 'Partition bounds must not be NULL' USING ERRCODE = '22023';
    END IF;
    utc_month := date_trunc('month', p_start_date AT TIME ZONE 'UTC');
    IF (p_start_date AT TIME ZONE 'UTC') <> utc_month
        OR (p_end_date AT TIME ZONE 'UTC') <> utc_month + INTERVAL '1 month'
        OR right(p_partition_name, 7) <> to_char(utc_month, 'YYYY_MM') THEN
        RAISE EXCEPTION 'Partition % needs bounds [first instant of its UTC month, next UTC month); got [%, %) at UTC',
            p_partition_name, p_start_date AT TIME ZONE 'UTC', p_end_date AT TIME ZONE 'UTC'
            USING ERRCODE = '22023';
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
'Bounds must be exactly one UTC month and the name must carry that month as YYYY_MM; anything else raises 22023 before any lock (#1359). '
'SECURITY DEFINER. Idempotent (true if created, false if it already existed) does not mean concurrency-safe (#1656): '
'pg_advisory_xact_lock serializes callers. lock_timeout is least(500ms, deadlock_timeout / 2), so a lock cycle is lock_not_available rather than 40P01 even when the server deadlock_timeout is below 1s. '
'A deadlock_timeout under 2 ms leaves no positive lock_timeout strictly under it, and the function raises 22023 instead of disabling the lock timer (fail-closed). '
'The function catches lock_not_available and returns NULL (busy) so PostgreSQL does not log a cancelled statement. The scheduler backs off outside the transaction and retries. '
'statement_timeout is set by the caller, in the same transaction, before this statement. A SET LOCAL inside this body would not bound the call. '
'The table is created standalone then ATTACH PARTITION.';

-- Audit of existing month partitions (#1359). Reads each direct child's bounds
-- back as instants; the literals in pg_get_expr carry their offset.
DO $$
DECLARE
    part record;
    utc_month timestamp;
    has_rows boolean;
    with_rows text[] := ARRAY[]::text[];
    to_rebuild text[] := ARRAY[]::text[];
    parents text[] := ARRAY[]::text[];
    i integer;
    created boolean;
BEGIN
    FOR part IN
        SELECT p.relname AS parent,
               c.relname AS name,
               (regexp_match(pg_get_expr(c.relpartbound, c.oid), 'FROM \(''([^'']+)''\) TO'))[1]::timestamptz AS lo,
               (regexp_match(pg_get_expr(c.relpartbound, c.oid), 'TO \(''([^'']+)''\)'))[1]::timestamptz AS hi
        FROM pg_inherits i
        JOIN pg_class c ON c.oid = i.inhrelid
        JOIN pg_class p ON p.oid = i.inhparent
        JOIN pg_namespace n ON n.oid = p.relnamespace
        WHERE n.nspname = 'public'
          AND p.relname IN ('ezkey_auth_attempt', 'ezkey_audit_log')
        ORDER BY p.relname, c.relname
    LOOP
        IF part.name !~ '^ezkey_(auth_attempt|audit_log)_\d{4}_\d{2}$' OR part.lo IS NULL OR part.hi IS NULL THEN
            RAISE EXCEPTION 'Partition % of % is not a named month partition; check it by hand (#1359)', part.name, part.parent
                USING ERRCODE = '22023';
        END IF;
        utc_month := make_timestamp(substr(part.name, length(part.name) - 6, 4)::integer, right(part.name, 2)::integer, 1, 0, 0, 0);
        IF (part.lo AT TIME ZONE 'UTC') = utc_month
            AND (part.hi AT TIME ZONE 'UTC') = utc_month + INTERVAL '1 month' THEN
            CONTINUE;
        END IF;
        EXECUTE format('SELECT EXISTS (SELECT 1 FROM %I)', part.name) INTO has_rows;
        IF has_rows THEN
            with_rows := with_rows || part.name;
        ELSE
            to_rebuild := to_rebuild || part.name;
            parents := parents || part.parent::text;
        END IF;
    END LOOP;

    IF cardinality(with_rows) > 0 THEN
        RAISE EXCEPTION 'Month partitions with rows are not aligned on UTC months: %', array_to_string(with_rows, ', ')
            USING ERRCODE = '22023',
                  HINT = 'They were created under a non-UTC session. Move their rows to UTC-aligned partitions by hand, then rerun the migration (docs/DATABASE_PARTITIONING_IMPLEMENTATION.md, #1359).';
    END IF;

    -- Drop every misaligned month first: a rebuilt month could overlap a
    -- neighbour that is not dropped yet.
    FOR i IN 1 .. cardinality(to_rebuild) LOOP
        EXECUTE format('ALTER TABLE %I DETACH PARTITION %I', parents[i], to_rebuild[i]);
        EXECUTE format('DROP TABLE %I', to_rebuild[i]);
    END LOOP;

    FOR i IN 1 .. cardinality(to_rebuild) LOOP
        utc_month := make_timestamp(substr(to_rebuild[i], length(to_rebuild[i]) - 6, 4)::integer, right(to_rebuild[i], 2)::integer, 1, 0, 0, 0);
        created := create_monthly_partition(
            parents[i],
            to_rebuild[i],
            utc_month AT TIME ZONE 'UTC',
            (utc_month + INTERVAL '1 month') AT TIME ZONE 'UTC');
        IF created IS NOT TRUE THEN
            RAISE EXCEPTION 'Could not recreate partition % on its UTC month (result %)', to_rebuild[i], created;
        END IF;
        RAISE NOTICE 'Recreated empty partition % on its UTC month (#1359)', to_rebuild[i];
    END LOOP;
END;
$$;
