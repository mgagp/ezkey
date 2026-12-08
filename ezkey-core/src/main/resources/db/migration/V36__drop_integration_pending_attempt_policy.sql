-- The per-integration pending-attempt policy is retired (#1652, ADR-0021): attempts coexist up to a
-- cap that applies to every integration, so REPLACE and REFUSE no longer exist.
-- V27 stays as applied (an applied migration is immutable).

ALTER TABLE ezkey_integration DROP CONSTRAINT IF EXISTS ck_ezkey_integration_pending_attempt_policy;
ALTER TABLE ezkey_integration DROP COLUMN IF EXISTS pending_attempt_policy;
