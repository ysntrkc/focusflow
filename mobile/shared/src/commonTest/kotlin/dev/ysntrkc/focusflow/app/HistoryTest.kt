package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.generated.SegmentResponse
import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.SessionSource
import dev.ysntrkc.focusflow.api.generated.TimerMode
import kotlin.test.Test
import kotlin.test.assertEquals

class HistoryTest {
    private fun session(id: String, start: String, end: String, overlaps: Boolean = false, taskIds: List<String?> = listOf(null)) = SessionResponse(
        endedAt = end, focusedSeconds = if (overlaps) 0 else 600, id = id, mode = TimerMode.TIMED, outcome = SessionOutcome.COMPLETED,
        overlaps = overlaps, segments = taskIds.map { SegmentResponse(end, start, it) }, source = SessionSource.LIVE, startedAt = start, version = 1,
    )

    @Test
    fun should_group_by_the_local_day_newest_first_without_overlaps_in_the_total() {
        val days = historyDays(
            listOf(
                session("early", "2026-12-20T10:00:00Z", "2026-12-20T10:10:00Z"),
                // 00:30 on the 21st in Istanbul.
                session("night", "2026-12-20T21:30:00Z", "2026-12-20T21:40:00Z"),
                session("overlap", "2026-12-21T08:00:00Z", "2026-12-21T08:10:00Z", overlaps = true),
            ),
            "Europe/Istanbul",
        )

        assertEquals(listOf("2026-12-21", "2026-12-20"), days.map { it.date })
        assertEquals(listOf("overlap", "night"), days.first().sessions.map { it.id })
        assertEquals(600, days.first().focusedSeconds)
    }

    @Test
    fun should_show_the_length_of_an_overlap_and_each_task_once() {
        val overlap = session("s", "2026-12-21T08:00:00Z", "2026-12-21T08:10:00Z", overlaps = true, taskIds = listOf("a"))

        assertEquals(600, overlap.shownSeconds)
        assertEquals(listOf("b", null, "a"), overlap.copy(segments = listOf("b", null, "b", "a").map { SegmentResponse("", "", it) }).taskIds)
    }
}
