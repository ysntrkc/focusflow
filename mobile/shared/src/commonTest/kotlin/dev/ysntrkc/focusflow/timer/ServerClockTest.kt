package dev.ysntrkc.focusflow.timer

import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ServerClockTest {
    private var monotonic = 5_000L
    private var wall = parseInstant("2026-12-15T10:00:00Z")
    private val clock = ServerClock({ monotonic }, { wall })

    private fun running(serverTime: String, endsAt: String) = TimerSnapshot(
        version = 1,
        status = TimerStatus.RUNNING,
        phase = TimerPhase.FOCUS,
        mode = TimerMode.TIMED,
        cycleIndex = 0,
        focusedSeconds = 0,
        segments = emptyList(),
        serverTime = serverTime,
        suggestedNextPhase = TimerPhase.FOCUS,
        endsAt = endsAt,
    )

    @Test
    fun should_use_the_wall_clock_when_no_sample_was_recorded() {
        assertFalse(clock.hasSample)
        assertEquals(wall, clock.serverNow())
    }

    @Test
    fun should_follow_the_server_when_the_device_clock_is_behind() {
        val snapshot = running("2026-12-15T10:00:10Z", "2026-12-15T10:15:10Z")
        clock.recordSample(snapshot.serverTime)

        assertTrue(clock.hasSample)
        assertEquals(parseInstant("2026-12-15T10:00:10Z"), clock.serverNow())
        assertEquals(900_000, clock.remainingMs(snapshot))
        monotonic += 65_000
        assertEquals(835_000, clock.remainingMs(snapshot))
        monotonic += 900_000
        assertEquals(0, clock.remainingMs(snapshot))
    }

    @Test
    fun should_ignore_wall_clock_jumps_when_a_sample_exists() {
        val snapshot = running("2026-12-15T10:00:00Z", "2026-12-15T10:15:00Z")
        clock.recordSample(snapshot.serverTime)

        wall += 600_000
        assertEquals(900_000, clock.remainingMs(snapshot))
        wall -= 3_600_000
        monotonic += 10_000
        assertEquals(890_000, clock.remainingMs(snapshot))
    }

    @Test
    fun should_take_the_median_of_the_last_five_samples() {
        listOf(100L, 200L, 10_000L, 300L, 400L, 500L).forEach { offset ->
            clock.recordSample(formatInstant(monotonic + offset))
        }
        // Samples kept: 200, 10000, 300, 400, 500 -> median 400.
        assertEquals(400, clock.offsetMs)
    }

    @Test
    fun should_replace_the_history_when_a_resync_is_pending() {
        clock.recordSample(formatInstant(monotonic + 100))
        clock.recordSample(formatInstant(monotonic + 200))
        clock.markResyncPending()
        clock.recordSample(formatInstant(monotonic + 9_000))
        assertEquals(9_000, clock.offsetMs)
        clock.recordSample(formatInstant(monotonic + 9_100))
        assertEquals(9_050, clock.offsetMs)
    }

    @Test
    fun should_keep_the_offset_when_server_time_is_malformed() {
        clock.recordSample(formatInstant(monotonic + 700))
        assertEquals(700, clock.recordSample("not a time"))
    }

    @Test
    fun should_convert_server_instants_to_the_device_wall_clock() {
        wall = parseInstant("2026-12-15T09:59:50Z")
        clock.recordSample("2026-12-15T10:00:00Z")
        assertEquals(parseInstant("2026-12-15T10:04:50Z"), clock.toDeviceEpochMs("2026-12-15T10:05:00Z"))
    }

    @Test
    fun should_report_the_exact_paused_remainder_when_paused() {
        val paused = running("2026-12-15T10:00:00Z", "2026-12-15T10:15:00Z").copy(
            status = TimerStatus.PAUSED,
            endsAt = null,
            pausedRemainingSeconds = 2,
            pausedRemainingMillis = 1_500.0,
        )
        assertEquals(1_500, clock.remainingMs(paused))
        assertEquals(2_000, clock.remainingMs(paused.copy(pausedRemainingMillis = null)))
    }
}
