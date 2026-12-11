-- Synced with V39__partition_bounds_utc_months.sql.
-- PartitionSchedulerPostgresTest re-applies this file before each test.
-- The concurrency proof loads the Flyway migration, not this copy.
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
