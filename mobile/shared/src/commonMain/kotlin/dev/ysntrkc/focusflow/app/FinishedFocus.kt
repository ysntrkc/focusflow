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

/** Remembers the focus waiting for its sheet, so the offer survives the end of the process. */
public interface FinishedFocusStore {
    public fun read(): String?

    public fun write(sessionId: String?)
}

internal class MemoryFinishedFocusStore : FinishedFocusStore {
    private var sessionId: String? = null

    override fun read(): String? = sessionId

    override fun write(sessionId: String?) {
        this.sessionId = sessionId
    }
}

/**
 * Notices when the focus this phone last saw running has ended, here or on another device. The
 * stored snapshot counts as seen, so a focus that ended while the app was closed is offered too.
 * Its record must be in the local copy first; an offline one arrives there after its sync.
 */
internal class FinishedFocusTracker(
    snapshots: Flow<TimerSnapshot?>,
    sessions: Flow<List<SessionResponse>?>,
    private val distractionsIn: (String) -> Int,
    private val startedForFiveMinutes: (String) -> Boolean,
    refresh: suspend () -> Unit,
    scope: CoroutineScope,
    store: FinishedFocusStore,
    visible: () -> Boolean,
) {
    private val finishedId = MutableStateFlow(store.read())

    val finished: StateFlow<FinishedFocus?> = combine(finishedId, sessions) { id, records ->
        records?.find { it.id == id }?.let { FinishedFocus(it, distractionsIn(it.id), isFiveMinuteStart(it)) }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch { finishedId.collect(store::write) }
        scope.launch {
            var running: String? = null
            var first = true
            snapshots.collect { snapshot ->
                if (snapshot == null) return@collect
                if (running != null && snapshot.lastCompletedSessionId == running) {
                    finishedId.value = running
                    running = null
                    launch { refresh() }
                }
                if (snapshot.isActive && snapshot.phase == TimerPhase.FOCUS) {
                    // The user has moved on; a sheet that is not open yet would only interrupt.
                    if (first || !visible() || finished.value == null) finishedId.value = null
                    running = snapshot.sessionId
                }
                first = false
            }
        }
    }

    fun dismiss() {
        finishedId.value = null
    }

    private fun isFiveMinuteStart(session: SessionResponse) = startedForFiveMinutes(session.id) ||
        (session.outcome == SessionOutcome.COMPLETED && session.focusedSeconds == FIVE_MINUTES * 60L)

    companion object {
        const val FIVE_MINUTES = 5
    }
}
