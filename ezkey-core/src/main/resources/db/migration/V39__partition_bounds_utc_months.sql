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
--              Audit and repair: a month partition with other bounds was
--              created under a non-UTC session (V4 under a non-UTC Flyway
--              session, or the scheduler under a non-UTC JVM, for example with
--              the documented docker/.env TZ). An empty one is dropped and
--              rebuilt on its UTC month. One that holds rows is kept on its
--              local bounds (rows are never moved) and the month after it is
--              created from its upper bound to the end of that UTC month, so
--              the next scheduler month (exact UTC) abuts it. The current and
--              next UTC months are ensured as well, so a fresh install
--              migrated east of UTC near a month end is not left without the
--              current month. The block takes the function's advisory lock
--              first, so a scheduler cannot hold it between the DETACH and the
--              rebuild.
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

-- Audit and repair of existing month partitions (#1359). Rows are never moved.
DO $$
DECLARE
    parent_name text;
    part record;
    month_start timestamp;
    month_end timestamp;
    lo timestamptz;
    hi timestamptz;
    has_rows boolean;
    months timestamp[];
    m timestamp;
    month_name text;
    spec record;
BEGIN
    -- Same key as create_monthly_partition, taken before any DETACH: a
    -- scheduler that already holds it and waits on a parent would otherwise
    -- close a lock cycle with this block.
    PERFORM pg_advisory_xact_lock(hashtext('ezkey.create_monthly_partition')::bigint);

    CREATE TEMP TABLE v39_bounds (parent text, name text, lo timestamptz, hi timestamptz) ON COMMIT DROP;

    FOREACH parent_name IN ARRAY ARRAY['ezkey_auth_attempt', 'ezkey_audit_log'] LOOP
        -- Current and next UTC month: a fresh install migrated east of UTC
        -- near a month end would otherwise start without the current month.
        months := ARRAY[
            date_trunc('month', now() AT TIME ZONE 'UTC'),
            date_trunc('month', now() AT TIME ZONE 'UTC') + INTERVAL '1 month'];

        TRUNCATE v39_bounds;
        INSERT INTO v39_bounds
        SELECT parent_name, c.relname,
               (regexp_match(pg_get_expr(c.relpartbound, c.oid), 'FROM \(''([^'']+)''\) TO'))[1]::timestamptz,
               (regexp_match(pg_get_expr(c.relpartbound, c.oid), 'TO \(''([^'']+)''\)'))[1]::timestamptz
        FROM pg_inherits i
        JOIN pg_class c ON c.oid = i.inhrelid
        WHERE i.inhparent = format('public.%I', parent_name)::regclass;

        FOR part IN SELECT * FROM v39_bounds ORDER BY lo LOOP
            IF part.name !~ '^ezkey_(auth_attempt|audit_log)_\d{4}_\d{2}$' OR part.lo IS NULL OR part.hi IS NULL THEN
                RAISE EXCEPTION 'Partition % of % is not a named month partition; check it by hand (#1359)', part.name, parent_name
                    USING ERRCODE = '22023';
            END IF;
            month_start := make_timestamp(substr(part.name, length(part.name) - 6, 4)::integer, right(part.name, 2)::integer, 1, 0, 0, 0);
            IF (part.lo AT TIME ZONE 'UTC') = month_start
                AND (part.hi AT TIME ZONE 'UTC') = month_start + INTERVAL '1 month' THEN
                CONTINUE;
            END IF;
            EXECUTE format('SELECT EXISTS (SELECT 1 FROM %I)', part.name) INTO has_rows;
            IF has_rows THEN
                -- Kept on its local bounds. The month after it is rebuilt
                -- from its upper bound, so there is no gap and no overlap.
                months := months || (month_start + INTERVAL '1 month');
                RAISE NOTICE 'Kept partition % with rows on its non-UTC bounds (#1359)', part.name;
            ELSE
                months := months || month_start;
                EXECUTE format('ALTER TABLE %I DETACH PARTITION %I', parent_name, part.name);
                EXECUTE format('DROP TABLE %I', part.name);
                DELETE FROM v39_bounds WHERE name = part.name;
                RAISE NOTICE 'Dropped empty partition % to rebuild it on its UTC month (#1359)', part.name;
            END IF;
        END LOOP;

        FOREACH m IN ARRAY (SELECT array_agg(DISTINCT x ORDER BY x) FROM unnest(months) AS x) LOOP
            month_name := parent_name || '_' || to_char(m, 'YYYY_MM');
            CONTINUE WHEN EXISTS (SELECT 1 FROM v39_bounds WHERE name = month_name);
            month_end := m + INTERVAL '1 month';
            -- The UTC month, stretched or clipped by at most a day so it
            -- meets a kept neighbour exactly. With no kept neighbour it is
            -- the exact UTC month the scheduler would create.
            lo := COALESCE(
                (SELECT max(b.hi) FROM v39_bounds b
                 WHERE b.hi > (m - INTERVAL '1 day') AT TIME ZONE 'UTC'
                   AND b.hi <= (m + INTERVAL '1 day') AT TIME ZONE 'UTC'),
                m AT TIME ZONE 'UTC');
            hi := COALESCE(
                (SELECT min(b.lo) FROM v39_bounds b
                 WHERE b.lo >= (month_end - INTERVAL '1 day') AT TIME ZONE 'UTC'
                   AND b.lo < (month_end + INTERVAL '1 day') AT TIME ZONE 'UTC'),
                month_end AT TIME ZONE 'UTC');
            IF lo >= hi THEN
                CONTINUE;
            END IF;
            -- Owner DDL, not create_monthly_partition: a stretched or clipped
            -- month is exactly what the function refuses.
            IF parent_name = 'ezkey_audit_log' THEN
                EXECUTE format('CREATE TABLE %I PARTITION OF ezkey_audit_log FOR VALUES FROM (%L) TO (%L) PARTITION BY LIST (api_name)',
                    month_name, lo, hi);
                FOR spec IN
                    SELECT * FROM (VALUES
                        ('ADMIN_API'::text, '_admin'::text),
                        ('AUTH_API', '_auth'),
                        ('INTEGRATION_API', '_integration')
                    ) AS t(api_value, suffix)
                LOOP
                    EXECUTE format('CREATE TABLE %I PARTITION OF %I FOR VALUES IN (%L)',
                        month_name || spec.suffix, month_name, spec.api_value);
                END LOOP;
            ELSE
                EXECUTE format('CREATE TABLE %I PARTITION OF ezkey_auth_attempt FOR VALUES FROM (%L) TO (%L)',
                    month_name, lo, hi);
            END IF;
            INSERT INTO v39_bounds VALUES (parent_name, month_name, lo, hi);
            RAISE NOTICE 'Created partition % [%, %) at UTC (#1359)', month_name, lo AT TIME ZONE 'UTC', hi AT TIME ZONE 'UTC';
        END LOOP;
    END LOOP;
END;
$$;
