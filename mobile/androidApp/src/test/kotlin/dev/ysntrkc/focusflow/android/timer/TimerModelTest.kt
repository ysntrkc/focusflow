package dev.ysntrkc.focusflow.android.timer

import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.timer.TimerMachine
import dev.ysntrkc.focusflow.timer.parseInstant
import dev.ysntrkc.focusflow.ui.i18n.EnglishStrings
import dev.ysntrkc.focusflow.ui.i18n.TurkishStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimerModelTest {
    private val start = parseInstant("2026-12-23T07:00:00Z")

    /** The phone's clock is two minutes ahead of the server's. */
    private val ahead = 120_000L
    private var state = TimerMachine.initialState()

    private fun send(type: TimerCommandType, at: Long, edit: TimerCommand.() -> TimerCommand = { this }) {
        state = TimerMachine.apply(state, TimerCommand(commandId = "c$at", expectedVersion = state.version, type = type).edit(), at, 4).state
    }

    private fun startFocus(minutes: Int?) = send(TimerCommandType.START, start) {
        copy(
            phase = TimerPhase.FOCUS, sessionId = "s1", durationSeconds = minutes?.times(60),
            mode = if (minutes == null) TimerMode.FLOW else TimerMode.TIMED,
        )
    }

    private fun startBreak() = send(TimerCommandType.START, start) {
        copy(phase = TimerPhase.SHORT_BREAK, sessionId = "b1", durationSeconds = 300, mode = TimerMode.TIMED)
    }

    private fun notice(at: Long, task: String? = null) =
        timerNotice(TimerMachine.snapshotAt(state, at), task, at, at + ahead, TurkishStrings)

    @Test
    fun should_count_down_to_the_end_on_the_phones_clock() {
        startFocus(25)

        val notice = notice(start + 60_000, "Bölüm 3")

        assertEquals("Bölüm 3", notice.title)
        assertEquals("Odak", notice.text)
        assertEquals(SystemClockFace.CountDown(start + 25 * 60_000 + ahead), notice.clock)
        assertEquals(listOf(TimerAction.PAUSE, TimerAction.EXTEND, TimerAction.FINISH), notice.actions)
    }

    @Test
    fun should_count_up_the_focused_time_in_flow_and_leave_pauses_out() {
        startFocus(null)
        send(TimerCommandType.PAUSE, start + 10 * 60_000)
        send(TimerCommandType.RESUME, start + 30 * 60_000)

        val now = start + 35 * 60_000
        val notice = notice(now)

        assertEquals("Akış", notice.text)
        assertEquals(SystemClockFace.CountUp(now + ahead - 15 * 60_000), notice.clock)
        assertEquals(listOf(TimerAction.PAUSE, TimerAction.FINISH), notice.actions)
    }

    @Test
    fun should_stand_still_when_paused() {
        startFocus(25)
        send(TimerCommandType.PAUSE, start + 10 * 60_000)

        val notice = notice(start + 20 * 60_000)

        assertEquals(SystemClockFace.Still("‖ 15:00"), notice.clock)
        assertEquals("‖ 15:00 · Odak · Duraklatıldı", notice.text)
        assertEquals(listOf(TimerAction.RESUME, TimerAction.EXTEND, TimerAction.FINISH), notice.actions)
    }

    @Test
    fun should_offer_only_to_skip_a_break() {
        startBreak()

        val notice = notice(start)

        assertEquals("Kısa mola", notice.title)
        assertEquals(listOf(TimerAction.SKIP_BREAK), notice.actions)
    }

    @Test
    fun should_have_no_end_to_wait_for_when_paused_or_over() {
        startFocus(25)
        assertEquals(24 * 60_000L, msUntilEnd(TimerMachine.snapshotAt(state, start), start + 60_000))
        assertNull(msUntilEnd(TimerMachine.snapshotAt(state, start), start + 25 * 60_000))

        send(TimerCommandType.PAUSE, start + 60_000)
        assertNull(msUntilEnd(TimerMachine.snapshotAt(state, start), start + 60_000))
    }

    @Test
    fun should_tell_an_end_that_just_came_from_an_early_or_an_old_one() {
        startFocus(25)
        val running = TimerMachine.snapshotAt(state, start)
        val idle = TimerMachine.snapshotAt(TimerMachine.initialState(), start)
        val end = start + 25 * 60_000

        assertTrue(hasJustRunOut(running, idle, end + 500))
        assertFalse(hasJustRunOut(running, idle, end - 60_000), "finished by hand")
        assertFalse(hasJustRunOut(running, idle, end + 3_600_000), "found out an hour later")
        assertFalse(hasJustRunOut(running, running, end + 500))
    }

    @Test
    fun should_offer_a_break_only_after_a_focus() {
        val focus = endNotice(PhaseEnd("s1", focus = true, flow = false, task = "Bölüm 3"), TurkishStrings)
        assertEquals(EndNotice("Odak tamamlandı", "Bölüm 3: nerede kaldığını not edebilirsin.", offersBreak = true), focus)

        assertEquals("Flow stopped at the 3-hour limit", endNotice(PhaseEnd("s1", true, flow = true, null), EnglishStrings).title)
        assertFalse(endNotice(PhaseEnd("b1", focus = false, flow = false, null), TurkishStrings).offersBreak)
    }
}
