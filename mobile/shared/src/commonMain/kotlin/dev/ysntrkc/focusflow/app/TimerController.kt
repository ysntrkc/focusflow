package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.ApiException
import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.data.CommandOutcome
import dev.ysntrkc.focusflow.data.TimerRepository
import dev.ysntrkc.focusflow.timer.DEFAULT_EXTEND_SECONDS
import dev.ysntrkc.focusflow.timer.MachineDecision
import dev.ysntrkc.focusflow.timer.ServerClock
import dev.ysntrkc.focusflow.timer.focusedMs
import dev.ysntrkc.focusflow.timer.isFlow
import dev.ysntrkc.focusflow.timer.nextFlowNudgeMinutes
import dev.ysntrkc.focusflow.timer.parseInstantOrNull
import dev.ysntrkc.focusflow.util.UuidV7
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The timer's buttons. Commands run in the session's scope, one at a time, so leaving a screen does
 * not cancel one; a refusal becomes a notice and the snapshot shows the state that stands.
 */
public class TimerController internal constructor(
    private val repository: TimerRepository,
    private val clock: ServerClock,
    private val scope: CoroutineScope,
    private val notify: (Notice) -> Unit,
    private val focusMinutes: suspend () -> Int,
    private val ids: UuidV7 = UuidV7(),
) {
    /** Null until the first snapshot is read. */
    public val snapshot: StateFlow<TimerSnapshot?> = repository.snapshot.stateIn(scope, SharingStarted.Eagerly, null)

    private val _pending = MutableStateFlow(false)

    /** True while a command is on its way. */
    public val pending: StateFlow<Boolean> = _pending.asStateFlow()

    private val distractionCounts = MutableStateFlow(emptyMap<String, Int>())

    /** "Dağıldım" taps in the active focus session; the end-of-session sheet offers them. */
    public val distractions: StateFlow<Int> =
        combine(snapshot, distractionCounts) { timer, counts -> counts[timer?.sessionId] ?: 0 }
            .stateIn(scope, SharingStarted.Eagerly, 0)

    private val fiveMinuteStarts = MutableStateFlow(emptySet<String>())

    internal fun distractionsIn(sessionId: String): Int = distractionCounts.value[sessionId] ?: 0

    internal fun isFiveMinuteStart(sessionId: String): Boolean = sessionId in fiveMinuteStarts.value

    /** Server time, which every countdown is measured against. */
    public fun nowMs(): Long = clock.serverNow()

    /** Starts a focus of [minutes]; null starts flow. */
    public fun startFocus(minutes: Int?, taskId: String?, intent: String? = null) {
        val id = ids.next()
        if (minutes == FinishedFocusTracker.FIVE_MINUTES) fiveMinuteStarts.value += id
        send(TimerCommandType.START) {
            it.copy(
                phase = TimerPhase.FOCUS,
                mode = if (minutes == null) TimerMode.FLOW else TimerMode.TIMED,
                durationSeconds = minutes?.let { value -> value * 60 },
                taskId = taskId,
                intent = intent?.trim()?.ifEmpty { null },
                sessionId = id,
            )
        }
    }

    public fun startBreak(phase: TimerPhase, seconds: Int) {
        send(TimerCommandType.START) {
            it.copy(phase = phase, mode = TimerMode.TIMED, durationSeconds = seconds, sessionId = ids.next())
        }
    }

    public fun pause(): Unit = send(TimerCommandType.PAUSE)

    public fun resume(): Unit = send(TimerCommandType.RESUME)

    public fun extend(): Unit = send(TimerCommandType.EXTEND) { it.copy(extendSeconds = DEFAULT_EXTEND_SECONDS) }

    public fun finish(): Unit = send(TimerCommandType.FINISH)

    public fun skipBreak(): Unit = send(TimerCommandType.DISCARD)

    /** Null is free focus. */
    public fun switchTask(taskId: String?): Unit = send(TimerCommandType.SWITCH_TASK) { it.copy(taskId = taskId) }

    /** Drops the focus the user confirmed; if the timer changed while the dialog was open, nothing is lost. */
    public fun discard(confirmed: TimerSnapshot) {
        val current = snapshot.value
        if (current?.sessionId == confirmed.sessionId && current?.version == confirmed.version) {
            send(TimerCommandType.DISCARD, confirmed.version)
        } else {
            notify(Notice.TimerConflict)
        }
    }

    public fun addDistraction() {
        val timer = snapshot.value ?: return
        val sessionId = timer.sessionId ?: return
        if (timer.phase != TimerPhase.FOCUS) return
        val count = distractionCounts.value[sessionId] ?: 0
        distractionCounts.value += sessionId to minOf(count + 1, MAX_DISTRACTIONS)
    }

    /** [version] is the state the button was pressed on; a newer one refuses the command. */
    private fun send(
        type: TimerCommandType,
        version: Long = snapshot.value?.version ?: 0,
        details: (TimerCommand) -> TimerCommand = { it },
    ) {
        if (!_pending.compareAndSet(expect = false, update = true)) return
        scope.launch {
            try {
                val command = TimerCommand(commandId = ids.next(), expectedVersion = version, type = type)
                val shown = when (val outcome = repository.send(details(command))) {
                    is CommandOutcome.Applied -> outcome.snapshot
                    is CommandOutcome.Queued -> outcome.snapshot
                    is CommandOutcome.Refused -> {
                        notify(refusal(outcome.decision, outcome.error))
                        outcome.snapshot
                    }
                }
                // The next command needs this version; the buttons wait until it is on the screen.
                if (shown != null) withTimeoutOrNull(SHOW_TIMEOUT_MS) { snapshot.first { it != null && it.version >= shown.version } }
            } finally {
                _pending.value = false
            }
        }
    }

    private fun refusal(decision: MachineDecision?, error: ApiException?): Notice = when {
        decision == MachineDecision.CONFLICT || error?.problem?.snapshot != null -> Notice.TimerConflict
        decision == MachineDecision.SEGMENT_LIMIT || error?.problem?.code == "SEGMENT_LIMIT" -> Notice.SegmentLimit
        else -> Notice.Failed(error?.problem?.detail)
    }

    /**
     * Ends a phase that reaches zero and reminds in flow, while the app is visible or the timer
     * service runs. The server ends
     * it on its own (rule 4); asking brings the result here without waiting for the event stream.
     */
    internal suspend fun runWhileAwake() {
        repository.snapshot
            .distinctUntilChangedBy { it?.let { timer -> listOf(timer.version, timer.sessionId, timer.status, timer.endsAt) } }
            .collectLatest { timer ->
                if (timer?.status == TimerStatus.RUNNING) {
                    coroutineScope {
                        if (timer.isFlow) launch { remindInFlow(timer) }
                        endAtZero(timer)
                    }
                }
            }
    }

    private suspend fun endAtZero(timer: TimerSnapshot) {
        val endsAtMs = parseInstantOrNull(timer.endsAt) ?: return
        while (true) {
            val left = endsAtMs - clock.serverNow()
            if (left <= 0) break
            // In short steps: a phone that slept, or a corrected clock, makes one long delay late.
            delay(minOf(left, CLOCK_CHECK_MS))
        }
        // A new snapshot cancels this; until one arrives, ask again more and more rarely.
        var wait = FIRST_EXPIRY_RETRY_MS
        while (true) {
            try {
                repository.expire(timer)
            } catch (_: ApiException) {
                // The server could not answer; the next round asks again.
            }
            delay(wait)
            wait = minOf(wait * 2, LAST_EXPIRY_RETRY_MS)
        }
    }

    private suspend fun remindInFlow(timer: TimerSnapshot) {
        while (true) {
            val elapsed = focusedMs(timer, clock.serverNow())
            val minutes = nextFlowNudgeMinutes(elapsed, focusMinutes())
            delay(minutes * 60_000L - elapsed)
            notify(Notice.FlowNudge(minutes))
        }
    }

    internal companion object {
        const val MAX_DISTRACTIONS = 99
        private const val SHOW_TIMEOUT_MS = 1_000L
        private const val CLOCK_CHECK_MS = 1_000L
        private const val FIRST_EXPIRY_RETRY_MS = 1_000L
        private const val LAST_EXPIRY_RETRY_MS = 30_000L
    }
}
