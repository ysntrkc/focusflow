ALTER TABLE timer_commands
    ADD COLUMN kind varchar(20) NOT NULL DEFAULT 'COMMAND',
    ADD CONSTRAINT chk_timer_commands_kind
        CHECK (kind IN ('COMMAND', 'OFFLINE_SYNC', 'CONSUMED_COMMAND'));

UPDATE timer_commands SET kind = 'OFFLINE_SYNC' WHERE offline_sync;
ALTER TABLE timer_commands DROP COLUMN offline_sync;

ALTER TABLE timer_states
    ADD COLUMN expired_last_seen_at timestamptz,
    ADD COLUMN active_session_version bigint NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_timer_states_active_session_version CHECK (active_session_version >= 0);
