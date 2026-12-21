package dev.ysntrkc.focusflow.timer

import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Cases the contract files do not cover: snapshot round trips used by the offline timer. */
class TimerMachineTest {
    private val t0 = parseInstant("2026-12-15T09:00:00Z")

    private fun start(mode: TimerMode = TimerMode.TIMED) = TimerMachine.apply(
        TimerMachine.initialState(),
        TimerCommand(
            commandId = "019b0000-0000-7000-8000-000000000001",
            expectedVersion = 0,
            type = TimerCommandType.START,
            sessionId = "019b0000-0000-7000-8000-0000000000aa",
            taskId = "019b0000-0000-7000-8000-0000000000bb",
            durationSeconds = if (mode == TimerMode.FLOW) null else 1_500,
            mode = mode,
            intent = "Write the method section",
        ),
        t0,
        4,
    ).state

    @Test
    fun should_round_trip_a_running_timer_through_its_snapshot() {
        val state = start()
        val snapshot = TimerMachine.snapshotAt(state, t0 + 30_000)
        val restored = TimerMachine.stateFromSnapshot(snapshot, fallbackNowMs = 0)

        assertEquals(TimerMachine.snapshotAt(state, t0 + 60_000), TimerMachine.snapshotAt(restored, t0 + 60_000))
    }

    @Test
    fun should_keep_the_exact_paused_remainder_when_restored_from_a_snapshot() {
        val running = start()
        val paused = TimerMachine.apply(
            running,
            TimerCommand(commandId = "c2", expectedVersion = running.version, type = TimerCommandType.PAUSE),
            t0 + 10_250,
            4,
        ).state
        val snapshot = TimerMachine.snapshotAt(paused, t0 + 20_000)
        assertEquals(1_490, snapshot.pausedRemainingSeconds)

        val restored = TimerMachine.stateFromSnapshot(snapshot, fallbackNowMs = 0)
        assertEquals(1_489_750, restored.pausedRemainingMs)
        assertNull(restored.endsAtMs)
    }

    @Test
    fun should_carry_the_live_state_of_an_offline_flow() {
        val live = TimerMachine.liveState(start(TimerMode.FLOW))
        assertEquals(TimerStatus.RUNNING, live.status)
        assertEquals(TimerMode.FLOW, live.mode)
        assertEquals("2026-12-15T12:00:00Z", live.endsAt)
        assertEquals("2026-12-15T09:00:00Z", live.segmentStartedAt)
    }

    @Test
    fun should_round_the_flow_break_to_five_minutes_at_least() {
        assertEquals(300, TimerMachine.computeSuggestedBreakSeconds(600))
        assertEquals(720, TimerMachine.computeSuggestedBreakSeconds(3_600))
        assertEquals(1_800, TimerMachine.computeSuggestedBreakSeconds(10_800))
    }

    @Test
    fun should_format_instants_like_the_api() {
        assertEquals("2026-12-15T09:00:00Z", formatInstant(t0))
        assertEquals("2026-12-15T09:00:00.250Z", formatInstant(t0 + 250))
    }
}
