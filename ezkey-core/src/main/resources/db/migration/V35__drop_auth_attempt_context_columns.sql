-- Contextual authentication is retired (#1650, ADR-0021): no reader or writer remains for the two
-- free-text columns of an authentication attempt.

ALTER TABLE ezkey_auth_attempt DROP COLUMN IF EXISTS context_title;
ALTER TABLE ezkey_auth_attempt DROP COLUMN IF EXISTS context_message;
