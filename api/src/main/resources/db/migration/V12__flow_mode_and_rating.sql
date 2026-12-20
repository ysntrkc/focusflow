ALTER TABLE timer_states
    ADD COLUMN mode varchar(20) NOT NULL DEFAULT 'TIMED',
    ADD COLUMN suggested_break_seconds integer,
    ADD COLUMN last_command_at timestamptz,
    ADD CONSTRAINT chk_timer_states_mode CHECK (mode IN ('TIMED', 'FLOW')),
    ADD CONSTRAINT chk_timer_states_suggested_break_seconds
        CHECK (suggested_break_seconds IS NULL OR suggested_break_seconds BETWEEN 300 AND 1800);

UPDATE timer_states
SET last_command_at = COALESCE(segment_started_at, started_at)
WHERE session_id IS NOT NULL;

ALTER TABLE focus_sessions
    ADD COLUMN mode varchar(20) NOT NULL DEFAULT 'TIMED',
    ADD COLUMN rating integer,
    ADD COLUMN distractions integer,
    ADD CONSTRAINT chk_focus_sessions_mode CHECK (mode IN ('TIMED', 'FLOW')),
    ADD CONSTRAINT chk_focus_sessions_rating CHECK (rating IS NULL OR rating BETWEEN 1 AND 5),
    ADD CONSTRAINT chk_focus_sessions_distractions
        CHECK (distractions IS NULL OR distractions BETWEEN 0 AND 99);
