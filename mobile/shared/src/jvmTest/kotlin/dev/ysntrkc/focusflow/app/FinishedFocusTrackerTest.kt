package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.SessionSource
import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.timer.TimerMachine
import dev.ysntrkc.focusflow.timer.parseInstant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The end-of-session offer across process deaths and starts outside the app. */
@OptIn(ExperimentalCoroutinesApi::class)
class FinishedFocusTrackerTest {
    private val start = parseInstant("2026-12-23T07:00:00Z")
    private val store = MemoryFinishedFocusStore()
    private var state = TimerMachine.initialState()
    private val snapshots = MutableStateFlow<TimerSnapshot?>(null)
    private var visible = true

    private val done = SessionResponse(
        endedAt = "2026-12-23T07:10:00Z", focusedSeconds = 600, id = "s1", mode = TimerMode.TIMED, outcome = SessionOutcome.COMPLETED,
        overlaps = false, segments = emptyList(), source = SessionSource.LIVE, startedAt = "2026-12-23T07:00:00Z", version = 1,
    )

    private fun tracker(scope: CoroutineScope) =
        FinishedFocusTracker(snapshots, MutableStateFlow(listOf(done)), { 0 }, { false }, {}, scope, store) { visible }

    private fun send(type: TimerCommandType, minute: Int, session: String? = null) {
        val now = start + minute * 60_000L
        val command = TimerCommand(
            commandId = "c$minute", expectedVersion = state.version, type = type, sessionId = session,
            phase = TimerPhase.FOCUS.takeIf { session != null }, mode = TimerMode.TIMED.takeIf { session != null },
            durationSeconds = 1_500.takeIf { session != null },
        )
        state = TimerMachine.apply(state, command, now, 4).state
        snapshots.value = TimerMachine.snapshotAt(state, now)
    }

    @Test
    fun should_offer_a_focus_that_ended_before_the_process_was_stopped() = runTest(UnconfinedTestDispatcher()) {
        tracker(backgroundScope)
        send(TimerCommandType.START, 0, "s1")
        send(TimerCommandType.FINISH, 10)

        assertEquals("s1", tracker(backgroundScope).finished.value?.session?.id)
    }

    @Test
    fun should_not_offer_it_again_after_it_was_dismissed() = runTest(UnconfinedTestDispatcher()) {
        val first = tracker(backgroundScope)
        send(TimerCommandType.START, 0, "s1")
        send(TimerCommandType.FINISH, 10)
        first.dismiss()

        assertNull(tracker(backgroundScope).finished.value)
    }

    @Test
    fun should_drop_the_offer_when_a_new_focus_starts_outside_the_app() = runTest(UnconfinedTestDispatcher()) {
        val tracker = tracker(backgroundScope)
        send(TimerCommandType.START, 0, "s1")
        send(TimerCommandType.FINISH, 10)
        visible = false

        send(TimerCommandType.START, 12, "s2")

        assertNull(tracker.finished.value)
        assertNull(store.read())
    }

    @Test
    fun should_keep_an_open_sheet_when_a_new_focus_starts() = runTest(UnconfinedTestDispatcher()) {
        val tracker = tracker(backgroundScope)
        send(TimerCommandType.START, 0, "s1")
        send(TimerCommandType.FINISH, 10)

        send(TimerCommandType.START, 12, "s2")

        assertEquals("s1", tracker.finished.value?.session?.id)
    }
}
