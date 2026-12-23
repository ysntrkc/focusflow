package dev.ysntrkc.focusflow.util

import dev.ysntrkc.focusflow.timer.parseInstant
import kotlin.test.Test
import kotlin.test.assertEquals

class DatesTest {
    private val istanbul = "Europe/Istanbul"

    @Test
    fun should_use_the_users_day_when_utc_is_still_on_the_day_before() {
        val at = parseInstant("2026-12-20T21:30:00Z")
        assertEquals("2026-12-21", localDate(at, istanbul))
        assertEquals("00:30", localTime(at, istanbul))
        assertEquals("2026-12-20", localDate(at, "UTC"))
    }

    @Test
    fun should_start_the_week_on_monday() {
        assertEquals("2026-12-21", weekStart("2026-12-21"))
        assertEquals("2026-12-21", weekStart("2026-12-27"))
        assertEquals("2026-12-28", weekStart("2027-01-01"))
    }

    @Test
    fun should_find_midnight_in_the_users_zone() {
        assertEquals(parseInstant("2026-12-20T21:00:00Z"), startOfDayMs("2026-12-21", istanbul))
    }

    @Test
    fun should_fall_back_to_utc_when_the_zone_is_unknown() {
        assertEquals("21:30", localTime(parseInstant("2026-12-20T21:30:00Z"), "Mars/Olympus"))
    }

    @Test
    fun should_split_a_date_for_display() {
        assertEquals(DateParts(day = 21, month = 12, weekday = 1), dateParts("2026-12-21"))
    }
}
