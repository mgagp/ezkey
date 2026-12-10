-- Synced with V37__partition_lock_timeout_under_deadlock_timeout.sql.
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
