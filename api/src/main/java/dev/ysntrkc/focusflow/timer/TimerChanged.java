package dev.ysntrkc.focusflow.timer;

import java.util.UUID;

/**
 * @param ended the phase that has just run out by itself; null for every other change
 */
public record TimerChanged(
    UUID userId, TimerSnapshot snapshot, UUID completedSessionId, PhaseEnd ended) {

  public record PhaseEnd(UUID sessionId, TimerPhase phase, TimerMode mode, UUID taskId) {}
}
