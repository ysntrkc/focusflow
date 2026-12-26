package dev.ysntrkc.focusflow.timer

import dev.ysntrkc.focusflow.api.generated.LiveState
import dev.ysntrkc.focusflow.api.generated.SegmentResponse
import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import kotlinx.serialization.Serializable

/*
 * The timer rules of design §3.3, ported from web/src/timer/machine.ts. The TypeScript, Java and
 * Kotlin machines must agree on every contract/timer case; change a rule there first.
 */

public const val MAX_SEGMENTS: Int = 100
public const val MINIMUM_FOCUS_MS: Long = 60_000
public const val ATTENDANCE_WINDOW_MS: Long = 120_000
public const val FLOW_CAP_SECONDS: Int = 10_800
public const val MIN_SUGGESTED_BREAK_SECONDS: Int = 300
public const val MAX_SUGGESTED_BREAK_SECONDS: Int = 1_800
/** A focus that starts this long after the last one begins a new long-break cycle. */
public const val CYCLE_IDLE_LIMIT_MS: Long = 7_200_000
public const val DEFAULT_EXTEND_SECONDS: Int = 300

@Serializable
public data class ActiveSession(
    val id: String,
    val startedAtMs: Long,
    val taskId: String?,
    val segmentStartedAtMs: Long?,
    val closedSegments: List<SegmentResponse>,
    val intent: String?,
    val longBreakEvery: Int,
)

@Serializable
public data class TimerMachineState(
    val version: Long,
    val status: TimerStatus,
    val phase: TimerPhase,
    val mode: TimerMode,
    val active: ActiveSession?,
    val endsAtMs: Long?,
    val pausedRemainingMs: Long?,
    val cycleIndex: Long,
    val suggestedNextPhase: TimerPhase,
    val suggestedBreakSeconds: Int?,
    val lastCompletedSessionId: String?,
    val lastSeenAtMs: Long?,
    val lastCommandAtMs: Long?,
    /** Has a default because an outbox stored by an older version lacks it. */
    val lastFocusedAtMs: Long? = null,
)

@Serializable
public data class StoredSession(
    val id: String,
    val startedAt: String,
    val endedAt: String,
    val outcome: SessionOutcome,
    val mode: TimerMode,
    val intent: String?,
    val segments: List<SegmentResponse>,
    val attendedUntil: String?,
    val focusedSeconds: Long,
)

/** The outcome of a command; every value but [APPLIED] and [UNCHANGED] is the API's error code. */
public enum class MachineDecision {
    UNCHANGED,
    APPLIED,
    CONFLICT,
    SEGMENT_LIMIT,
    INVALID_EXCLUDE,
    DURATION_REQUIRED,
    FLOW_DURATION,
    FLOW_EXTEND,
    BUSINESS_RULE_VIOLATION,
}

public data class MachineResult(
    val state: TimerMachineState,
    val decision: MachineDecision,
    val storedSession: StoredSession?,
)

public object TimerMachine {

    public fun initialState(): TimerMachineState = TimerMachineState(
        version = 0,
        status = TimerStatus.IDLE,
        phase = TimerPhase.FOCUS,
        mode = TimerMode.TIMED,
        active = null,
        endsAtMs = null,
        pausedRemainingMs = null,
        cycleIndex = 0,
        suggestedNextPhase = TimerPhase.FOCUS,
        suggestedBreakSeconds = null,
        lastCompletedSessionId = null,
        lastSeenAtMs = null,
        lastCommandAtMs = null,
    )

    public fun stateFromSnapshot(
        snapshot: TimerSnapshot,
        fallbackNowMs: Long,
        lastSeenAtMs: Long? = null,
    ): TimerMachineState {
        val suggestedBreakSeconds = snapshot.suggestedBreakSeconds
        val lastFocusedAtMs = parseInstantOrNull(snapshot.lastFocusedAt)
        if (snapshot.status == TimerStatus.IDLE) {
            return TimerMachineState(
                version = snapshot.version,
                status = TimerStatus.IDLE,
                phase = snapshot.phase,
                mode = TimerMode.TIMED,
                active = null,
                endsAtMs = null,
                pausedRemainingMs = null,
                cycleIndex = snapshot.cycleIndex,
                suggestedNextPhase = snapshot.suggestedNextPhase,
                suggestedBreakSeconds = suggestedBreakSeconds,
                lastCompletedSessionId = snapshot.lastCompletedSessionId,
                lastSeenAtMs = null,
                lastCommandAtMs = null,
                lastFocusedAtMs = lastFocusedAtMs,
            )
        }

        val startedAtMs = parseInstantOrNull(snapshot.startedAt) ?: fallbackNowMs
        val segmentStartedAtMs = parseInstantOrNull(snapshot.segmentStartedAt)
            ?: if (snapshot.status == TimerStatus.RUNNING && snapshot.phase == TimerPhase.FOCUS) {
                startedAtMs
            } else {
                null
            }
        val endsAtMs = if (snapshot.status == TimerStatus.RUNNING) parseInstantOrNull(snapshot.endsAt) else null

        // Prefer the exact remainder; the seconds field is rounded up for display.
        val pausedRemainingMs = if (snapshot.status != TimerStatus.PAUSED) {
            null
        } else {
            snapshot.pausedRemainingMillis?.let { kotlin.math.round(it).toLong() }
                ?: snapshot.pausedRemainingSeconds?.let { it * 1000 }
        }

        val effectiveSeenAt = if (snapshot.status == TimerStatus.RUNNING) {
            lastSeenAtMs ?: parseInstantOrNull(snapshot.serverTime) ?: fallbackNowMs
        } else {
            null
        }

        return TimerMachineState(
            version = snapshot.version,
            status = snapshot.status,
            phase = snapshot.phase,
            mode = snapshot.mode,
            active = ActiveSession(
                id = snapshot.sessionId ?: "",
                startedAtMs = startedAtMs,
                taskId = snapshot.taskId,
                segmentStartedAtMs = segmentStartedAtMs,
                closedSegments = snapshot.segments.toList(),
                intent = snapshot.intent,
                longBreakEvery = snapshot.longBreakEvery ?: 4,
            ),
            endsAtMs = endsAtMs,
            pausedRemainingMs = pausedRemainingMs,
            cycleIndex = snapshot.cycleIndex,
            suggestedNextPhase = snapshot.suggestedNextPhase,
            suggestedBreakSeconds = suggestedBreakSeconds,
            lastCompletedSessionId = snapshot.lastCompletedSessionId,
            lastSeenAtMs = effectiveSeenAt,
            lastCommandAtMs = segmentStartedAtMs ?: startedAtMs,
            lastFocusedAtMs = lastFocusedAtMs,
        )
    }

    public fun totalSegmentsDurationMs(segments: List<SegmentResponse>): Long =
        segments.sumOf { parseInstant(it.endedAt) - parseInstant(it.startedAt) }

    public fun segmentsAt(active: ActiveSession, atMs: Long): List<SegmentResponse> {
        val openStart = active.segmentStartedAtMs
        if (openStart == null || atMs <= openStart) return active.closedSegments
        return active.closedSegments + SegmentResponse(
            taskId = active.taskId,
            startedAt = formatInstant(openStart),
            endedAt = formatInstant(atMs),
        )
    }

    public fun seenAt(state: TimerMachineState, nowMs: Long): TimerMachineState {
        val lastSeen = state.lastSeenAtMs
        if (state.status != TimerStatus.RUNNING || (lastSeen != null && nowMs <= lastSeen)) return state
        return state.copy(lastSeenAtMs = nowMs)
    }

    public fun computeSuggestedBreakSeconds(focusedSeconds: Long): Int {
        val rounded = (focusedSeconds + 2).floorDiv(5L)
        return rounded.coerceIn(MIN_SUGGESTED_BREAK_SECONDS.toLong(), MAX_SUGGESTED_BREAK_SECONDS.toLong()).toInt()
    }

    public fun expire(state: TimerMachineState, nowMs: Long): MachineResult {
        val endsAtMs = state.endsAtMs
        if (state.status != TimerStatus.RUNNING || endsAtMs == null || endsAtMs > nowMs) {
            return MachineResult(state, MachineDecision.UNCHANGED, null)
        }
        if (state.mode == TimerMode.FLOW) {
            val cutoff = state.lastCommandAtMs
                ?: state.active?.segmentStartedAtMs
                ?: state.active?.startedAtMs
                ?: endsAtMs
            return finish(state, endsAtMs, SessionOutcome.AUTO_COMPLETED, cutoff)
        }
        val cutoffThreshold = endsAtMs - ATTENDANCE_WINDOW_MS
        val lastSeen = state.lastSeenAtMs
        val attendedUntilMs = if (lastSeen != null && lastSeen < cutoffThreshold) lastSeen else null
        val outcome = if (attendedUntilMs == null) SessionOutcome.COMPLETED else SessionOutcome.AUTO_COMPLETED
        return finish(state, endsAtMs, outcome, attendedUntilMs)
    }

    public fun apply(
        state: TimerMachineState,
        command: TimerCommand,
        nowMs: Long,
        longBreakEvery: Int,
    ): MachineResult {
        if (command.expectedVersion != state.version || !canApply(state, command)) {
            return conflict(state)
        }
        val seen = seenAt(state, nowMs)
        return when (command.type) {
            TimerCommandType.START -> start(state, seen, command, nowMs, longBreakEvery)
            TimerCommandType.PAUSE -> pause(state, seen, nowMs)
            TimerCommandType.RESUME -> resume(state, seen, nowMs)
            TimerCommandType.EXTEND -> extend(state, seen, command)
            TimerCommandType.EXCLUDE -> exclude(seen, command, nowMs)
            TimerCommandType.FINISH -> finish(
                seen,
                nowMs,
                if (seen.mode == TimerMode.FLOW) SessionOutcome.COMPLETED else SessionOutcome.INTERRUPTED,
                null,
            )
            TimerCommandType.DISCARD -> discard(seen)
            TimerCommandType.SWITCH_TASK -> switchTask(state, seen, command, nowMs)
        }
    }

    public fun snapshotAt(state: TimerMachineState, nowMs: Long): TimerSnapshot {
        val endsAtMs = state.endsAtMs
        val segmentEndMs = if (endsAtMs != null && endsAtMs < nowMs) endsAtMs else nowMs
        val active = state.active
        val focusedSeconds = if (active == null) 0 else totalSegmentsDurationMs(segmentsAt(active, segmentEndMs)) / 1000
        return TimerSnapshot(
            version = state.version,
            status = state.status,
            phase = state.phase,
            mode = state.mode,
            sessionId = active?.id,
            taskId = active?.taskId,
            startedAt = active?.let { formatInstant(it.startedAtMs) },
            endsAt = endsAtMs?.let(::formatInstant),
            pausedRemainingSeconds = state.pausedRemainingMs?.let(::ceilSeconds),
            pausedRemainingMillis = state.pausedRemainingMs?.toDouble(),
            focusedSeconds = focusedSeconds,
            cycleIndex = state.cycleIndex,
            suggestedNextPhase = state.suggestedNextPhase,
            suggestedBreakSeconds = state.suggestedBreakSeconds,
            lastCompletedSessionId = state.lastCompletedSessionId,
            serverTime = formatInstant(nowMs),
            segments = active?.closedSegments ?: emptyList(),
            segmentStartedAt = active?.segmentStartedAtMs?.let(::formatInstant),
            intent = active?.intent,
            longBreakEvery = active?.longBreakEvery,
            lastFocusedAt = state.lastFocusedAtMs?.let(::formatInstant),
        )
    }

    public fun liveState(state: TimerMachineState): LiveState {
        val active = state.active
        return LiveState(
            status = state.status,
            phase = state.phase,
            mode = state.mode,
            sessionId = active?.id,
            taskId = active?.taskId,
            startedAt = active?.let { formatInstant(it.startedAtMs) },
            endsAt = state.endsAtMs?.let(::formatInstant),
            pausedRemainingSeconds = state.pausedRemainingMs?.let(::ceilSeconds),
            pausedRemainingMillis = state.pausedRemainingMs?.toDouble(),
            segments = active?.closedSegments ?: emptyList(),
            segmentStartedAt = active?.segmentStartedAtMs?.let(::formatInstant),
            intent = active?.intent,
            longBreakEvery = active?.longBreakEvery,
            cycleIndex = state.cycleIndex,
            suggestedNextPhase = state.suggestedNextPhase,
            suggestedBreakSeconds = state.suggestedBreakSeconds,
        )
    }

    private fun ceilSeconds(ms: Long): Long = (ms + 999).floorDiv(1000L)

    private fun conflict(state: TimerMachineState) = MachineResult(state, MachineDecision.CONFLICT, null)

    private fun rejected(state: TimerMachineState, decision: MachineDecision) = MachineResult(state, decision, null)

    private fun applied(state: TimerMachineState) = MachineResult(state, MachineDecision.APPLIED, null)

    private fun canApply(state: TimerMachineState, command: TimerCommand): Boolean {
        if (command.type == TimerCommandType.START) return state.status == TimerStatus.IDLE
        val active = state.active
        if (state.status == TimerStatus.IDLE || active == null ||
            (command.sessionId != null && command.sessionId != active.id)
        ) {
            return false
        }
        return when (command.type) {
            TimerCommandType.PAUSE -> state.status == TimerStatus.RUNNING
            TimerCommandType.RESUME -> state.status == TimerStatus.PAUSED
            TimerCommandType.EXCLUDE -> state.phase == TimerPhase.FOCUS && command.sessionId == active.id
            TimerCommandType.SWITCH_TASK -> state.phase == TimerPhase.FOCUS
            else -> true
        }
    }

    private fun transition(
        state: TimerMachineState,
        status: TimerStatus,
        phase: TimerPhase,
        mode: TimerMode,
        active: ActiveSession?,
        endsAtMs: Long?,
        pausedRemainingMs: Long?,
        lastCommandAtMs: Long?,
    ): TimerMachineState = state.copy(
        version = state.version + 1,
        status = status,
        phase = phase,
        mode = mode,
        active = active,
        endsAtMs = endsAtMs,
        pausedRemainingMs = pausedRemainingMs,
        suggestedBreakSeconds = null,
        lastCommandAtMs = lastCommandAtMs,
    )

    private fun endTimer(
        state: TimerMachineState,
        cycleIndex: Long,
        suggestion: TimerPhase,
        suggestedBreakSeconds: Int?,
        lastCompleted: String?,
        lastFocusedAtMs: Long?,
    ): TimerMachineState = TimerMachineState(
        version = state.version + 1,
        status = TimerStatus.IDLE,
        phase = state.phase,
        mode = TimerMode.TIMED,
        active = null,
        endsAtMs = null,
        pausedRemainingMs = null,
        cycleIndex = cycleIndex,
        suggestedNextPhase = suggestion,
        suggestedBreakSeconds = suggestedBreakSeconds,
        lastCompletedSessionId = lastCompleted,
        lastSeenAtMs = null,
        lastCommandAtMs = null,
        lastFocusedAtMs = lastFocusedAtMs,
    )

    /** Closes the open segment at [atMs] and opens one for [nextTask] at [nextStartMs]; null past the limit. */
    private fun switchSegment(
        active: ActiveSession,
        nextTask: String?,
        atMs: Long,
        nextStartMs: Long?,
    ): ActiveSession? {
        val closed = segmentsAt(active, atMs)
        var adjustedStart = nextStartMs
        if (adjustedStart != null) {
            if (closed.size >= MAX_SEGMENTS) return null
            val lastEndedMs = closed.lastOrNull()?.let { parseInstant(it.endedAt) }
            if (lastEndedMs != null && lastEndedMs > adjustedStart) adjustedStart = lastEndedMs
            val openStart = active.segmentStartedAtMs
            if (openStart != null && openStart > adjustedStart) adjustedStart = openStart
        }
        return active.copy(taskId = nextTask, segmentStartedAtMs = adjustedStart, closedSegments = closed)
    }

    private fun discard(state: TimerMachineState): MachineResult = applied(
        endTimer(state, state.cycleIndex, TimerPhase.FOCUS, null, state.lastCompletedSessionId, state.lastFocusedAtMs),
    )

    private fun finish(
        state: TimerMachineState,
        endedAtMs: Long,
        outcome: SessionOutcome,
        attendedUntilMs: Long?,
    ): MachineResult {
        val active = state.active ?: return conflict(state)
        val segments = segmentsAt(active, endedAtMs)
        val totalMs = totalSegmentsDurationMs(segments)
        if (state.phase != TimerPhase.FOCUS || totalMs < MINIMUM_FOCUS_MS) return discard(state)

        val cycle = state.cycleIndex + 1
        val suggestion = if (cycle % active.longBreakEvery == 0L) TimerPhase.LONG_BREAK else TimerPhase.SHORT_BREAK
        val focusedSeconds = totalMs / 1000
        val suggestedBreakSeconds = if (state.mode == TimerMode.FLOW) computeSuggestedBreakSeconds(focusedSeconds) else null
        return MachineResult(
            state = endTimer(state, cycle, suggestion, suggestedBreakSeconds, active.id, parseInstant(segments.last().endedAt)),
            decision = MachineDecision.APPLIED,
            storedSession = StoredSession(
                id = active.id,
                startedAt = formatInstant(active.startedAtMs),
                endedAt = formatInstant(endedAtMs),
                outcome = outcome,
                mode = state.mode,
                intent = active.intent,
                segments = segments,
                attendedUntil = attendedUntilMs?.let(::formatInstant),
                focusedSeconds = focusedSeconds,
            ),
        )
    }

    private fun start(
        state: TimerMachineState,
        seen: TimerMachineState,
        command: TimerCommand,
        nowMs: Long,
        longBreakEvery: Int,
    ): MachineResult {
        val phase = command.phase ?: TimerPhase.FOCUS
        val mode = command.mode ?: TimerMode.TIMED
        val durationSeconds: Int
        if (mode == TimerMode.FLOW) {
            if (phase != TimerPhase.FOCUS) return rejected(state, MachineDecision.BUSINESS_RULE_VIOLATION)
            if (command.durationSeconds != null) return rejected(state, MachineDecision.FLOW_DURATION)
            durationSeconds = FLOW_CAP_SECONDS
        } else {
            durationSeconds = command.durationSeconds ?: return rejected(state, MachineDecision.DURATION_REQUIRED)
        }
        val active = ActiveSession(
            id = command.sessionId ?: "",
            startedAtMs = nowMs,
            taskId = command.taskId,
            segmentStartedAtMs = if (phase == TimerPhase.FOCUS) nowMs else null,
            closedSegments = emptyList(),
            intent = command.intent,
            longBreakEvery = longBreakEvery,
        )
        val restartsCycle = phase == TimerPhase.FOCUS &&
            seen.lastFocusedAtMs != null && nowMs - seen.lastFocusedAtMs >= CYCLE_IDLE_LIMIT_MS
        val base = if (restartsCycle) seen.copy(cycleIndex = 0) else seen
        val next = transition(base, TimerStatus.RUNNING, phase, mode, active, nowMs + durationSeconds * 1000L, null, nowMs)
        return applied(seenAt(next, nowMs))
    }

    private fun pause(state: TimerMachineState, seen: TimerMachineState, nowMs: Long): MachineResult {
        val current = seen.active
        val endsAtMs = seen.endsAtMs
        if (current == null || endsAtMs == null) return conflict(state)
        val active = switchSegment(current, current.taskId, nowMs, null)
            ?: return rejected(state, MachineDecision.SEGMENT_LIMIT)
        return applied(
            transition(seen, TimerStatus.PAUSED, seen.phase, seen.mode, active, null, endsAtMs - nowMs, seen.lastCommandAtMs),
        )
    }

    private fun resume(state: TimerMachineState, seen: TimerMachineState, nowMs: Long): MachineResult {
        val current = seen.active
        val remainingMs = seen.pausedRemainingMs
        if (current == null || remainingMs == null) return conflict(state)
        val active = switchSegment(current, current.taskId, nowMs, if (seen.phase == TimerPhase.FOCUS) nowMs else null)
            ?: return rejected(state, MachineDecision.SEGMENT_LIMIT)
        val resumedAtMs = active.segmentStartedAtMs ?: nowMs
        val next = transition(seen, TimerStatus.RUNNING, seen.phase, seen.mode, active, resumedAtMs + remainingMs, null, nowMs)
        return applied(seenAt(next, nowMs))
    }

    private fun extend(state: TimerMachineState, seen: TimerMachineState, command: TimerCommand): MachineResult {
        if (seen.mode == TimerMode.FLOW) return rejected(state, MachineDecision.FLOW_EXTEND)
        val extendMs = (command.extendSeconds ?: DEFAULT_EXTEND_SECONDS) * 1000L
        val remainingMs = seen.pausedRemainingMs
        if (seen.status == TimerStatus.PAUSED && remainingMs != null) {
            return applied(
                transition(seen, TimerStatus.PAUSED, seen.phase, seen.mode, seen.active, null, remainingMs + extendMs, seen.lastCommandAtMs),
            )
        }
        val endsAtMs = seen.endsAtMs ?: return conflict(state)
        return applied(
            transition(seen, TimerStatus.RUNNING, seen.phase, seen.mode, seen.active, endsAtMs + extendMs, null, seen.lastCommandAtMs),
        )
    }

    private fun switchTask(
        state: TimerMachineState,
        seen: TimerMachineState,
        command: TimerCommand,
        nowMs: Long,
    ): MachineResult {
        val current = seen.active ?: return conflict(state)
        val active = switchSegment(current, command.taskId, nowMs, if (seen.status == TimerStatus.RUNNING) nowMs else null)
            ?: return rejected(state, MachineDecision.SEGMENT_LIMIT)
        return applied(
            transition(seen, seen.status, seen.phase, seen.mode, active, seen.endsAtMs, seen.pausedRemainingMs, nowMs),
        )
    }

    private data class Subtraction(val segments: List<SegmentResponse>, val removedMs: Long)

    private fun subtractSegments(segments: List<SegmentResponse>, fromMs: Long, toMs: Long): Subtraction {
        val kept = mutableListOf<SegmentResponse>()
        var removedMs = 0L
        for (segment in segments) {
            val startMs = parseInstant(segment.startedAt)
            val endMs = parseInstant(segment.endedAt)
            if (startMs >= endMs) continue
            if (endMs <= fromMs || startMs >= toMs) {
                kept += segment
                continue
            }
            removedMs += minOf(endMs, toMs) - maxOf(startMs, fromMs)
            if (startMs < fromMs) kept += segment.copy(endedAt = formatInstant(fromMs))
            if (toMs < endMs) kept += segment.copy(startedAt = formatInstant(toMs))
        }
        return Subtraction(kept, removedMs)
    }

    /** EXCLUDE is online only (§3.11); the machine keeps it so the contract cases run in full. */
    private fun exclude(state: TimerMachineState, command: TimerCommand, nowMs: Long): MachineResult {
        val active = state.active ?: return conflict(state)
        val fromMs = parseInstantOrNull(command.from)
        val toMs = parseInstantOrNull(command.to)
        if (fromMs == null || toMs == null || !(fromMs < toMs && toMs <= nowMs)) {
            return rejected(state, MachineDecision.INVALID_EXCLUDE)
        }

        val closed = subtractSegments(active.closedSegments, fromMs, toMs)
        val nextClosed = closed.segments.toMutableList()
        var removedMs = closed.removedMs

        if (state.status == TimerStatus.RUNNING) {
            val endsAtMs = state.endsAtMs ?: return conflict(state)
            var nextSegmentStartMs = active.segmentStartedAtMs
            val openStart = active.segmentStartedAtMs
            if (openStart != null && openStart < nowMs && toMs > openStart) {
                removedMs += toMs - maxOf(openStart, fromMs)
                if (openStart < fromMs) {
                    nextClosed += SegmentResponse(
                        taskId = active.taskId,
                        startedAt = formatInstant(openStart),
                        endedAt = formatInstant(fromMs),
                    )
                }
                nextSegmentStartMs = toMs
            }
            if (removedMs <= 0) return rejected(state, MachineDecision.INVALID_EXCLUDE)
            if (nextClosed.size + 1 > MAX_SEGMENTS) return rejected(state, MachineDecision.SEGMENT_LIMIT)
            return applied(
                transition(
                    state,
                    TimerStatus.RUNNING,
                    TimerPhase.FOCUS,
                    state.mode,
                    active.copy(segmentStartedAtMs = nextSegmentStartMs, closedSegments = nextClosed),
                    endsAtMs + removedMs,
                    null,
                    nowMs,
                ),
            )
        }

        val remainingMs = state.pausedRemainingMs ?: return conflict(state)
        if (removedMs <= 0) return rejected(state, MachineDecision.INVALID_EXCLUDE)
        if (nextClosed.size + 1 > MAX_SEGMENTS) return rejected(state, MachineDecision.SEGMENT_LIMIT)
        return applied(
            transition(
                state,
                TimerStatus.PAUSED,
                TimerPhase.FOCUS,
                state.mode,
                active.copy(segmentStartedAtMs = null, closedSegments = nextClosed),
                null,
                remainingMs + removedMs,
                nowMs,
            ),
        )
    }
}
