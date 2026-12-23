package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.timer.isActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A focus that just ended, for the end-of-session sheet. */
public data class FinishedFocus(
    val session: SessionResponse,
    /** "Dağıldım" taps on this phone. */
    val distractions: Int,
    /** A "5 dakika başla" start; the sheet then offers to go on with a full focus. */
    val fiveMinuteStart: Boolean,
)

/**
 * Notices when the focus this phone last saw running has ended, here or on another device. The
 * stored snapshot counts as seen, so a focus that ended while the app was closed is offered too.
 * Its record must be in the local copy first; an offline one arrives there after its sync.
 */
internal class FinishedFocusTracker(
    snapshots: Flow<TimerSnapshot?>,
    sessions: Flow<List<SessionResponse>?>,
    private val timer: TimerController,
    refresh: suspend () -> Unit,
    scope: CoroutineScope,
) {
    private val finishedId = MutableStateFlow<String?>(null)

    val finished: StateFlow<FinishedFocus?> = combine(finishedId, sessions) { id, records ->
        records?.find { it.id == id }?.let { FinishedFocus(it, timer.distractionsIn(it.id), isFiveMinuteStart(it)) }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            var running: String? = null
            snapshots.collect { snapshot ->
                if (snapshot == null) return@collect
                if (running != null && snapshot.lastCompletedSessionId == running) {
                    finishedId.value = running
                    running = null
                    launch { refresh() }
                }
                if (snapshot.isActive && snapshot.phase == TimerPhase.FOCUS) {
                    // The user has moved on; a sheet that is not open yet would only interrupt.
                    if (finished.value == null) finishedId.value = null
                    running = snapshot.sessionId
                }
            }
        }
    }

    fun dismiss() {
        finishedId.value = null
    }

    private fun isFiveMinuteStart(session: SessionResponse) = timer.isFiveMinuteStart(session.id) ||
        (session.outcome == SessionOutcome.COMPLETED && session.focusedSeconds == FIVE_MINUTES * 60L)

    companion object {
        const val FIVE_MINUTES = 5
    }
}
