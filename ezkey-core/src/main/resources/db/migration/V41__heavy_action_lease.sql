-- ============================================================================
-- Ezkey Migration V41: Heavy-action lease (cross-replica single slot, #790)
-- ============================================================================
-- Description: One row at most. Whoever holds it runs a heavy operator action
--              (Integrity nightly, report GETs, seal-archive pre-verify,
--              operator async job). Replaces the process-local AtomicReference
--              as the authority, so two Admin API replicas cannot run two heavy
--              actions at once (#789 umbrella, #790).
--
-- Concurrency: acquisition is INSERT ... ON CONFLICT (slot_key) DO NOTHING in a
--              short transaction of its own (ADR-0020: the race is settled in SQL).
--              The holder refreshes heartbeat_at; a row whose heartbeat is older
--              than the lease TTL is stale and may be taken over (crashed node).
-- ============================================================================

CREATE TABLE IF NOT EXISTS ezkey_heavy_action_lease (
    slot_key      VARCHAR(32)   PRIMARY KEY,
    holder        VARCHAR(32)   NOT NULL,
    owner_token   UUID          NOT NULL,
    owner_node    VARCHAR(255)  NOT NULL,
    acquired_at   TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    heartbeat_at  TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_heavy_action_lease_slot
        CHECK (slot_key = 'GLOBAL'),

    CONSTRAINT chk_heavy_action_lease_holder
        CHECK (holder IN ('NIGHTLY', 'REPORT_GET', 'SEAL_ARCHIVE', 'OPERATOR_JOB'))
);

COMMENT ON TABLE ezkey_heavy_action_lease IS
'Cross-replica single slot for heavy operator actions (#790). At most one row, held for the duration of the action; stale after the lease TTL without heartbeat.';
