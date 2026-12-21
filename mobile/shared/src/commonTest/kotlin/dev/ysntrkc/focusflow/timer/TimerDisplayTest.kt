package dev.ysntrkc.focusflow.timer

import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TimerDisplayTest {
    private val start = parseInstant("2026-12-21T07:00:00Z")
    private var state = TimerMachine.initialState()

    private fun send(type: TimerCommandType, minute: Double, edit: TimerCommand.() -> TimerCommand = { this }): TimerSnapshot {
        val now = start + (minute * 60_000).toLong()
        state = TimerMachine.apply(state, TimerCommand(commandId = "c", expectedVersion = state.version, type = type).edit(), now, 4).state
        return TimerMachine.snapshotAt(state, now)
    }

    private fun at(minute: Double) = start + (minute * 60_000).toLong()

    @Test
    fun should_round_the_time_left_up_to_a_second() {
        val timer = send(TimerCommandType.START, 0.0) { copy(durationSeconds = 1500, sessionId = "s") }

        assertEquals(1500, clockSeconds(timer, at(0.0)))
        assertEquals(1500, clockSeconds(timer, at(0.0) + 1))
        assertEquals(1, clockSeconds(timer, at(25.0) - 1))
        assertEquals(0, clockSeconds(timer, at(26.0)))
    }

    @Test
    fun should_leave_pauses_out_of_progress() {
        send(TimerCommandType.START, 0.0) { copy(durationSeconds = 1200, sessionId = "s") }
        val paused = send(TimerCommandType.PAUSE, 5.0)
        assertEquals(900, clockSeconds(paused, at(50.0)))
        assertEquals(0.25f, focusProgress(paused, at(50.0), 25))

        val resumed = send(TimerCommandType.RESUME, 60.0)
        assertEquals(0.5f, focusProgress(resumed, at(65.0), 25))
    }

    @Test
    fun should_count_flow_up_and_fill_once_per_lap() {
        val timer = send(TimerCommandType.START, 0.0) { copy(mode = TimerMode.FLOW, sessionId = "s") }

        assertEquals(30 * 60, clockSeconds(timer, at(30.0)))
        assertEquals(0.2f, focusProgress(timer, at(30.0), 25))
    }

    @Test
    fun should_have_no_progress_for_a_break() {
        val timer = send(TimerCommandType.START, 0.0) { copy(phase = TimerPhase.SHORT_BREAK, durationSeconds = 300, sessionId = "s") }

        assertNull(focusProgress(timer, at(1.0), 25))
        assertEquals(240, clockSeconds(timer, at(1.0)))
    }

    @Test
    fun should_remind_at_the_focus_length_then_every_25_minutes() {
        assertEquals(50, nextFlowNudgeMinutes(0, 50))
        assertEquals(50, nextFlowNudgeMinutes(50 * 60_000L - 1, 50))
        assertEquals(75, nextFlowNudgeMinutes(50 * 60_000L, 50))
        assertEquals(100, nextFlowNudgeMinutes(80 * 60_000L, 50))
    }
}
