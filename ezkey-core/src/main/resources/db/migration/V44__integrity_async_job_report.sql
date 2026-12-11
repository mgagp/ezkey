-- ============================================================================
-- Ezkey Migration V44: Integrity async job — capped detailed report (#784)
-- ============================================================================
-- Description: A SUCCEEDED VERIFY_CHAIN_RANGE / VERIFY_ENTRY_HMAC_RANGE job keeps its detailed
--              report (violations, undeclared gaps) as capped JSON, so the Admin UI reads the
--              detail from the job and the synchronous report GETs can be retired.
--              The lists are capped by the writer (25 items) and carry their total counts.
--              NULL for every other job and for jobs finished before this migration.
-- ============================================================================

ALTER TABLE ezkey_integrity_async_job
    ADD COLUMN IF NOT EXISTS report_json TEXT;

COMMENT ON COLUMN ezkey_integrity_async_job.report_json IS
    'Capped detailed report (JSON) of a SUCCEEDED VERIFY_* job; NULL otherwise (#784).';
