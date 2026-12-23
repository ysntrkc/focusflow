package dev.ysntrkc.focusflow.util

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/*
 * Calendar dates in the user's time zone (`settings.timeZone`), as web/src/lib/date.ts. Dates are
 * `yyyy-MM-dd` strings, as in the API. An unknown zone id falls back to UTC instead of failing.
 */

private fun zone(id: String): TimeZone = runCatching { TimeZone.of(id) }.getOrDefault(TimeZone.UTC)

public fun localDate(epochMs: Long, timeZone: String): String =
    Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone(timeZone)).date.toString()

/** `HH:mm`. */
public fun localTime(epochMs: Long, timeZone: String): String {
    val time = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone(timeZone)).time
    return "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"
}

public fun shiftDate(date: String, days: Int): String = LocalDate.parse(date).plus(days, DateTimeUnit.DAY).toString()

/** The Monday of [date]'s week. */
public fun weekStart(date: String): String = shiftDate(date, 1 - LocalDate.parse(date).dayOfWeek.isoDayNumber)

public fun startOfDayMs(date: String, timeZone: String): Long =
    LocalDate.parse(date).atStartOfDayIn(zone(timeZone)).toEpochMilliseconds()

/** A date split for display: day and month numbers and the weekday (1 = Monday). */
public data class DateParts(val day: Int, val month: Int, val weekday: Int)

public fun dateParts(date: String): DateParts =
    LocalDate.parse(date).let { DateParts(it.day, it.month.ordinal + 1, it.dayOfWeek.isoDayNumber) }
