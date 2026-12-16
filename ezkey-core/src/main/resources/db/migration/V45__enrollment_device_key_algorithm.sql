-- ============================================================================
-- Ezkey Migration V45: enrollment device_key_algorithm (#1165)
-- ============================================================================
-- Description: Persists the device key algorithm named by the signed verify request
--              (deviceKeyAlgorithm, first token 'ec-p256'). Pending and respond verify
--              the device signature with the routine this value selects.
--
--              Backfill: every row that already holds a device public key was verified
--              with EC P-256, the only algorithm the server ever accepted, so it gets
--              'ec-p256'. Rows without a device key (not yet VERIFIED) stay NULL.
--              The CHECKs list the supported tokens, and tie the algorithm to the key:
--              a row has both or neither (the admin reset clears both). A new algorithm
--              adds a token in a later migration.
--
--              ezkey_enrollment is an FK parent of partitioned tables: lock_timeout fails
--              fast instead of queueing (same pattern as V43). Flyway runs this script in
--              one transaction, so SET LOCAL ends with it.
--
-- Manual rollback:
--   ALTER TABLE ezkey_enrollment DROP CONSTRAINT IF EXISTS chk_enrollment_device_key_with_algorithm;
--   ALTER TABLE ezkey_enrollment DROP CONSTRAINT IF EXISTS chk_enrollment_device_key_algorithm;
--   ALTER TABLE ezkey_enrollment DROP COLUMN IF EXISTS device_key_algorithm;
-- ============================================================================

SET LOCAL lock_timeout = '2s';

ALTER TABLE ezkey_enrollment
    ADD COLUMN IF NOT EXISTS device_key_algorithm VARCHAR(32);

COMMENT ON COLUMN ezkey_enrollment.device_key_algorithm IS
    'Device key algorithm token from the signed verify request (ec-p256). Selects the device-signature verification routine on pending/respond. NULL until VERIFIED (#1165).';

UPDATE ezkey_enrollment
   SET device_key_algorithm = 'ec-p256'
 WHERE device_public_key IS NOT NULL
   AND device_key_algorithm IS NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_enrollment_device_key_algorithm'
    ) THEN
        ALTER TABLE ezkey_enrollment
            ADD CONSTRAINT chk_enrollment_device_key_algorithm
            CHECK (device_key_algorithm IS NULL OR device_key_algorithm IN ('ec-p256'));
    END IF;
END $$;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_enrollment_device_key_with_algorithm'
    ) THEN
        ALTER TABLE ezkey_enrollment
            ADD CONSTRAINT chk_enrollment_device_key_with_algorithm
            CHECK ((device_public_key IS NULL) = (device_key_algorithm IS NULL));
    END IF;
END $$;
