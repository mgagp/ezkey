-- ============================================================================
-- Ezkey Migration V46: QR sign-in selector and auto-accept (#1892, slice 1)
-- ============================================================================
-- Description: Columns for the QR sign-in with an opt-in fluid path
--              (TB-2026-12-17-qr-sign-in-fluid-path, ADR-0021 amendment).
--
--              ezkey_auth_attempt:
--                auth_attempt_selector_hash        SHA-256 (hex) of the 22-character
--                                                  selector carried by the QR. NULL for
--                                                  rows created before this migration:
--                                                  such a row can never match a scanned
--                                                  pull.
--                auth_attempt_known_browser        the integration said the browser is
--                                                  known when it created the attempt.
--                auth_attempt_auto_accept_offered  the server signed eligible=true at pull.
--                auth_attempt_auto_accepted        the approval was the signed auto form.
--              ezkey_integration:
--                auto_accept_enabled               Tenant Admin opt-in, off by default.
--
--              No backfill: every new boolean starts false.
--
--              ezkey_auth_attempt is partitioned and ezkey_integration is an FK parent
--              of tables that writers lock: lock_timeout fails the migration fast
--              instead of queueing (same pattern as V43 and V45). Flyway runs this
--              script in one transaction, so SET LOCAL ends with it.
--
-- Manual rollback:
--   ALTER TABLE ezkey_integration DROP COLUMN IF EXISTS auto_accept_enabled;
--   ALTER TABLE ezkey_auth_attempt DROP COLUMN IF EXISTS auth_attempt_auto_accepted;
--   ALTER TABLE ezkey_auth_attempt DROP COLUMN IF EXISTS auth_attempt_auto_accept_offered;
--   ALTER TABLE ezkey_auth_attempt DROP COLUMN IF EXISTS auth_attempt_known_browser;
--   ALTER TABLE ezkey_auth_attempt DROP COLUMN IF EXISTS auth_attempt_selector_hash;
-- ============================================================================

SET LOCAL lock_timeout = '2s';

ALTER TABLE ezkey_auth_attempt
    ADD COLUMN IF NOT EXISTS auth_attempt_selector_hash VARCHAR(64),
    ADD COLUMN IF NOT EXISTS auth_attempt_known_browser BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS auth_attempt_auto_accept_offered BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS auth_attempt_auto_accepted BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN ezkey_auth_attempt.auth_attempt_selector_hash IS
    'SHA-256 (hex) of the 22-character QR selector (UTF-8 bytes of the Base64URL string). The plaintext is returned once at create and never stored. NULL for rows created before V46 (#1892).';
COMMENT ON COLUMN ezkey_auth_attempt.auth_attempt_known_browser IS
    'The integration created the attempt with knownBrowser=true (Integration API create only). One of the four auto-accept eligibility conditions (#1892).';
COMMENT ON COLUMN ezkey_auth_attempt.auth_attempt_auto_accept_offered IS
    'The server signed authAttemptAutoAcceptEligible=true on the scanned pull. The auto respond form is accepted only when this is true (#1892).';
COMMENT ON COLUMN ezkey_auth_attempt.auth_attempt_auto_accepted IS
    'The approval was the device-signed auto form (proofToken|true|auto): the sign-in was automatic, not an explicit Approve (#1892).';

ALTER TABLE ezkey_integration
    ADD COLUMN IF NOT EXISTS auto_accept_enabled BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN ezkey_integration.auto_accept_enabled IS
    'Tenant Admin opt-in for automatic sign-in from known browsers. Off by default and never true on the system integration (#1892, L4). Turning it off applies from the next pull.';
