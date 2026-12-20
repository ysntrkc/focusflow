ALTER TABLE timer_states
    ADD COLUMN last_seen_at timestamptz,
    ADD COLUMN user_changed_version bigint NOT NULL DEFAULT 0,
    ADD COLUMN expired_session_id uuid,
    ADD CONSTRAINT chk_timer_states_user_changed_version
        CHECK (user_changed_version BETWEEN 0 AND version);

UPDATE timer_states
SET user_changed_version = version,
    last_seen_at = CASE WHEN status <> 'IDLE' THEN GREATEST(started_at, updated_at) END;

ALTER TABLE timer_commands
    ADD COLUMN offline_sync boolean NOT NULL DEFAULT false,
    ADD COLUMN previous_user_changed_version bigint,
    ADD COLUMN stored_session_id uuid,
    ADD CONSTRAINT chk_timer_commands_previous_user_changed_version
        CHECK (previous_user_changed_version >= 0 AND previous_user_changed_version < applied_version);

ALTER TABLE focus_sessions DROP CONSTRAINT chk_focus_sessions_outcome;
ALTER TABLE focus_sessions
    ADD COLUMN attended_until timestamptz,
    ADD COLUMN edited_at timestamptz,
    ADD COLUMN source varchar(20) NOT NULL DEFAULT 'LIVE',
    ADD CONSTRAINT chk_focus_sessions_outcome
        CHECK (outcome IN ('COMPLETED', 'INTERRUPTED', 'AUTO_COMPLETED')),
    ADD CONSTRAINT chk_focus_sessions_source CHECK (source IN ('LIVE', 'OFFLINE', 'MANUAL'));
