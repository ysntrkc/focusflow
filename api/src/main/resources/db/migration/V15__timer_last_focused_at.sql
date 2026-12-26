ALTER TABLE timer_states ADD COLUMN last_focused_at timestamptz;

UPDATE timer_states t
SET last_focused_at = (
    SELECT max(g.ended_at)
    FROM session_segments g
    JOIN focus_sessions s ON s.user_id = g.user_id AND s.id = g.session_id
    WHERE s.user_id = t.user_id
      AND s.source <> 'MANUAL'
      AND NOT s."overlaps"
      AND s.deleted_at IS NULL
);
