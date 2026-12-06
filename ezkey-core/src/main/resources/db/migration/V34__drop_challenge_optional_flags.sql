-- Every authentication attempt carries a challenge code (#1649, ADR-0021): the flags that made
-- the code optional no longer have a reader. Attempts keep their own auth_attempt_challenge column.

ALTER TABLE ezkey_enrollment DROP COLUMN IF EXISTS auth_attempt_challenge_required;
ALTER TABLE ezkey_admin DROP COLUMN IF EXISTS challenge_required;

COMMENT ON COLUMN ezkey_auth_attempt.auth_attempt_challenge IS
    'Challenge code shown on the initiating screen and entered on the device; set on every attempt';
