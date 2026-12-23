package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.generated.SegmentResponse
import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.SessionSource
import dev.ysntrkc.focusflow.api.generated.TaskResponse
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.timer.parseInstant
import kotlin.test.Test
import kotlin.test.assertEquals

class TodayTest {
    private fun task(id: String, status: TaskStatus = TaskStatus.TODO, followUpOn: String? = null) = TaskResponse(
        checklist = emptyList(), createdAt = "2026-12-01T00:00:00Z", focusedSeconds = 0, followUpOn = followUpOn, id = id,
        status = status, tagIds = emptyList(), title = id, updatedAt = "2026-12-01T00:00:00Z", version = 1,
    )

    @Test
    fun should_put_the_first_open_task_next_and_leave_waiting_ones_out() {
        val tasks = listOf(task("a", TaskStatus.DONE), task("b", TaskStatus.WAITING), task("c"), task("d", TaskStatus.DOING))

        val plan = todayPlan(listOf("a", "b", "gone", "d", "c"), tasks, "2026-12-21")

        assertEquals("d", plan.next?.id)
        assertEquals(listOf("a", "c"), plan.rest.map { it.id })
    }

    @Test
    fun should_list_waiting_tasks_whose_date_has_come() {
        val tasks = listOf(
            task("later", TaskStatus.WAITING, "2026-12-22"), task("today", TaskStatus.WAITING, "2026-12-21"),
            task("early", TaskStatus.WAITING, "2026-12-02"), task("no date", TaskStatus.WAITING), task("todo", TaskStatus.TODO, "2026-12-01"),
        )

        assertEquals(listOf("early", "today"), todayPlan(emptyList(), tasks, "2026-12-21").followUps.map { it.id })
    }

    @Test
    fun should_move_past_hidden_tasks() {
        val ids = listOf("a", "hidden", "b", "c")
        val visible = setOf("a", "b", "c")

        assertEquals(listOf("b", "hidden", "a", "c"), moveInPlan(ids, visible, "b", up = true))
        assertEquals(listOf("a", "hidden", "c", "b"), moveInPlan(ids, visible, "b", up = false))
        assertEquals(ids, moveInPlan(ids, visible, "a", up = true))
        assertEquals(ids, moveInPlan(ids, visible, "gone", up = true))
    }

    @Test
    fun should_count_only_the_focus_inside_the_range_without_overlaps() {
        fun session(start: String, end: String, overlaps: Boolean = false) = SessionResponse(
            startedAt = start, endedAt = end, focusedSeconds = 0, id = start, mode = TimerMode.TIMED, outcome = SessionOutcome.COMPLETED,
            overlaps = overlaps, segments = listOf(SegmentResponse(startedAt = start, endedAt = end)), source = SessionSource.LIVE, version = 1,
        )
        val sessions = listOf(
            session("2026-12-20T23:30:00Z", "2026-12-21T00:30:00Z"),
            session("2026-12-21T08:00:00Z", "2026-12-21T08:10:00Z"),
            session("2026-12-21T09:00:00Z", "2026-12-21T10:00:00Z", overlaps = true),
        )

        val seconds = focusedSecondsBetween(sessions, parseInstant("2026-12-21T00:00:00Z"), parseInstant("2026-12-22T00:00:00Z"))

        assertEquals(40 * 60, seconds)
    }
}
