package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.TaskResponse
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.timer.parseInstantOrNull

/* The Today page's rules as pure functions, as web/src/today/TodayPage.tsx. */

/**
 * @property planned today's tasks in order, done ones included.
 * @property followUps waiting tasks whose follow-up date has come, earliest first.
 */
public data class TodayPlan(val planned: List<TaskResponse>, val followUps: List<TaskResponse>) {
    /** The first task that is not done, one tap away from focus. */
    val next: TaskResponse? = planned.firstOrNull { it.status != TaskStatus.DONE && it.status != TaskStatus.DROPPED }

    val rest: List<TaskResponse> = planned.filter { it.id != next?.id }
}

/** Waiting tasks leave the plan's list and come back with their follow-up date. */
public fun todayPlan(plannedIds: List<String>, tasks: List<TaskResponse>, today: String): TodayPlan {
    val byId = tasks.associateBy { it.id }
    return TodayPlan(
        planned = plannedIds.mapNotNull { byId[it] }.filter { it.status != TaskStatus.WAITING },
        followUps = tasks.filter { task -> task.status == TaskStatus.WAITING && task.followUpOn.let { it != null && it <= today } }
            .sortedBy { it.followUpOn },
    )
}

/** Moves [id] one place among the [visible] tasks; hidden ones keep their place. */
public fun moveInPlan(plannedIds: List<String>, visible: Set<String>, id: String, up: Boolean): List<String> {
    val from = plannedIds.indexOf(id)
    if (from < 0) return plannedIds
    val candidates = if (up) (from - 1 downTo 0) else (from + 1..plannedIds.lastIndex)
    val to = candidates.firstOrNull { plannedIds[it] in visible } ?: return plannedIds
    return plannedIds.toMutableList().apply {
        this[from] = plannedIds[to]
        this[to] = id
    }
}

/** Focused time inside [fromMs] until [toMs]; sessions waiting for a decision on an overlap do not count. */
public fun focusedSecondsBetween(sessions: List<SessionResponse>, fromMs: Long, toMs: Long): Long =
    sessions.filterNot { it.overlaps }.sumOf { session ->
        session.segments.sumOf { segment ->
            val start = parseInstantOrNull(segment.startedAt) ?: 0
            val end = parseInstantOrNull(segment.endedAt) ?: 0
            maxOf(0L, minOf(end, toMs) - maxOf(start, fromMs))
        }
    } / 1000
