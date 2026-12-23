package dev.ysntrkc.focusflow.timer

import dev.ysntrkc.focusflow.api.generated.SettingsResponse
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus

/* What a clock shows for a snapshot, ported from web/src/timer/clock.ts and progress.ts. */

public val TimerSnapshot.isActive: Boolean get() = status != TimerStatus.IDLE

public val TimerSnapshot.isFlow: Boolean get() = mode == TimerMode.FLOW && phase == TimerPhase.FOCUS

/** Milliseconds focused in the active session at [nowMs], pauses left out; 0 during a break. */
public fun focusedMs(snapshot: TimerSnapshot, nowMs: Long): Long {
    val closed = TimerMachine.totalSegmentsDurationMs(snapshot.segments)
    val openStart = parseInstantOrNull(snapshot.segmentStartedAt)
    if (snapshot.status != TimerStatus.RUNNING || openStart == null) return closed
    val until = parseInstantOrNull(snapshot.endsAt)?.let { minOf(it, nowMs) } ?: nowMs
    return closed + maxOf(0L, until - openStart)
}

/** The seconds on the clock: time left, or time passed in flow. */
public fun clockSeconds(snapshot: TimerSnapshot, nowMs: Long): Long = when {
    !snapshot.isActive -> 0
    snapshot.isFlow -> focusedMs(snapshot, nowMs) / 1000
    snapshot.status == TimerStatus.PAUSED -> snapshot.pausedRemainingSeconds?.coerceAtLeast(0) ?: 0
    else -> parseInstantOrNull(snapshot.endsAt)?.let { (maxOf(0L, it - nowMs) + 999) / 1000 } ?: 0
}

/**
 * The share of a focus that has passed, 0..1. It is measured against the session's real length, so
 * pauses and +5 min count; flow has no end and fills once per [lapMinutes]. Null during a break.
 */
public fun focusProgress(snapshot: TimerSnapshot, nowMs: Long, lapMinutes: Int): Float? {
    if (!snapshot.isActive || snapshot.phase != TimerPhase.FOCUS) return null
    val elapsed = focusedMs(snapshot, nowMs) / 1000
    if (snapshot.isFlow) {
        val lap = maxOf(1, lapMinutes) * 60L
        return (elapsed % lap).toFloat() / lap
    }
    return elapsed.toFloat() / maxOf(1L, elapsed + clockSeconds(snapshot, nowMs))
}

/** The length of the break the timer suggests: a flow's own suggestion, or the user's setting. */
public fun breakSeconds(snapshot: TimerSnapshot, settings: SettingsResponse?): Int =
    snapshot.suggestedBreakSeconds ?: (60 * when (snapshot.suggestedNextPhase) {
        TimerPhase.LONG_BREAK -> settings?.longBreakMinutes ?: 15
        else -> settings?.shortBreakMinutes ?: 5
    })

/** The next reminder in flow, in focused minutes: after [focusMinutes], then every 25 minutes. */
public fun nextFlowNudgeMinutes(elapsedMs: Long, focusMinutes: Int): Int {
    val passed = (elapsedMs / 60_000).toInt() - focusMinutes
    return if (passed < 0) focusMinutes else focusMinutes + (passed / FLOW_NUDGE_EVERY_MINUTES + 1) * FLOW_NUDGE_EVERY_MINUTES
}

private const val FLOW_NUDGE_EVERY_MINUTES = 25
