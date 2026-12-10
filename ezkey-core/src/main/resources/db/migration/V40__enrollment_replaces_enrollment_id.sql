-- ============================================================================
-- Ezkey Migration V40: enrollment replaces_enrollment_id (#1788)
-- ============================================================================
-- Description: Links a re-enrolled invitation to the REVOKED enrollment it
--              replaces. Revocation stays irreversible: the new row has its
--              own proof token, key pair and challenge. The column is the
--              live relation. The audit row keeps the event-time fact if a
--              later delete clears the column (ON DELETE SET NULL).
--
--              No backfill. Existing rows stay NULL.
--
--              ezkey_enrollment is an FK parent of the partitioned
--              ezkey_auth_attempt and ezkey_audit_log tables, so ADD COLUMN
--              needs a lock those writers also take. lock_timeout fails the
--              migration fast instead of queueing behind them (same lock
--              family as the 9 December 40P01). Flyway runs this script in
--              one transaction, so SET LOCAL ends with that transaction.
--
-- Manual rollback:
--   ALTER TABLE ezkey_enrollment DROP CONSTRAINT IF EXISTS chk_enrollment_replaces_enrollment_id;
--   ALTER TABLE ezkey_enrollment DROP CONSTRAINT IF EXISTS fk_enrollment_replaces_enrollment;
--   DROP INDEX IF EXISTS idx_enrollment_replaces_enrollment_id;
--   ALTER TABLE ezkey_enrollment DROP COLUMN IF EXISTS replaces_enrollment_id;
-- ============================================================================

SET LOCAL lock_timeout = '2s';

ALTER TABLE ezkey_enrollment
    ADD COLUMN IF NOT EXISTS replaces_enrollment_id INTEGER;

COMMENT ON COLUMN ezkey_enrollment.replaces_enrollment_id IS
    'Source enrollment this row replaces. Set only by POST /enrollments/{id}/reenroll. NULL after the source is deleted (#1788).';

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'fk_enrollment_replaces_enrollment'
    ) THEN
        ALTER TABLE ezkey_enrollment
            ADD CONSTRAINT fk_enrollment_replaces_enrollment
            FOREIGN KEY (replaces_enrollment_id)
            REFERENCES ezkey_enrollment (enrollment_id)
            ON DELETE SET NULL;
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_enrollment_replaces_enrollment_id
    ON ezkey_enrollment (replaces_enrollment_id)
    WHERE replaces_enrollment_id IS NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_enrollment_replaces_enrollment_id'
    ) THEN
        ALTER TABLE ezkey_enrollment
            ADD CONSTRAINT chk_enrollment_replaces_enrollment_id
            CHECK (
                replaces_enrollment_id IS NULL
                OR replaces_enrollment_id < enrollment_id
            );
    END IF;
END $$;
