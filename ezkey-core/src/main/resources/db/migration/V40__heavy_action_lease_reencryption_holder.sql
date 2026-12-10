-- ============================================================================
-- Ezkey Migration V40: heavy-action lease holder REENCRYPTION (#791)
-- ============================================================================
-- Description: Operator re-encryption triggers (create-batches, full trigger,
--              per-key) and the scheduled batch creation take the heavy-action
--              lease while they discover targets and count rows (#789, #791).
-- ============================================================================

ALTER TABLE ezkey_heavy_action_lease
    DROP CONSTRAINT IF EXISTS chk_heavy_action_lease_holder;

ALTER TABLE ezkey_heavy_action_lease
    ADD CONSTRAINT chk_heavy_action_lease_holder
        CHECK (holder IN ('NIGHTLY', 'REPORT_GET', 'SEAL_ARCHIVE', 'OPERATOR_JOB', 'REENCRYPTION'));
