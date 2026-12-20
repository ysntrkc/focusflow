package dev.ysntrkc.focusflow.timer;

import java.util.UUID;

record TimerChanged(UUID userId, TimerSnapshot snapshot, UUID completedSessionId) {}
