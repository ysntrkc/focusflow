package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.timer.TimerMachine
import dev.ysntrkc.focusflow.timer.parseInstant
import dev.ysntrkc.focusflow.util.localDate

/** The sessions that started on [date]; [focusedSeconds] leaves out overlaps nobody has settled. */
public data class HistoryDay(val date: String, val focusedSeconds: Long, val sessions: List<SessionResponse>)

/** Days with sessions, newest first in both levels. */
public fun historyDays(sessions: List<SessionResponse>, timeZone: String): List<HistoryDay> =
    sessions.sortedByDescending { parseInstant(it.startedAt) }
        .groupBy { localDate(parseInstant(it.startedAt), timeZone) }
        .map { (date, day) -> HistoryDay(date, day.filterNot { it.overlaps }.sumOf { it.focusedSeconds }, day) }

/** Focused time to show; an overlap reports none until it is kept, so its segments are added up. */
public val SessionResponse.shownSeconds: Long
    get() = if (overlaps && focusedSeconds == 0L) TimerMachine.totalSegmentsDurationMs(segments) / 1000 else focusedSeconds

/** The tasks worked on, in order and without repeats; null is free focus. */
public val SessionResponse.taskIds: List<String?> get() = segments.map { it.taskId }.distinct()
