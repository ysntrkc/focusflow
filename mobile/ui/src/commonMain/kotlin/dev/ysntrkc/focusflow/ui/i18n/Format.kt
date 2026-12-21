package dev.ysntrkc.focusflow.ui.i18n

import dev.ysntrkc.focusflow.util.dateParts
import kotlin.math.roundToLong

/** `25:00`; minutes keep counting past an hour, as on the web. */
fun formatClock(seconds: Long): String {
    val value = seconds.coerceAtLeast(0)
    return "${(value / 60).toString().padStart(2, '0')}:${(value % 60).toString().padStart(2, '0')}"
}

/** `1 sa 25 dk`. */
fun Strings.duration(seconds: Long): String {
    val minutes = seconds.coerceAtLeast(0) / 60
    return when {
        minutes < 60 -> minutesShort(minutes)
        minutes % 60 == 0L -> hoursShort("${minutes / 60}")
        else -> "${hoursShort("${minutes / 60}")} ${minutesShort(minutes % 60)}"
    }
}

/** Hours with one decimal, as `12,5`. */
fun Strings.decimalHours(seconds: Long): String {
    val tenths = (seconds.coerceAtLeast(0) / 360.0).roundToLong()
    return if (tenths % 10 == 0L) "${tenths / 10}" else "${tenths / 10}$decimalSeparator${tenths % 10}"
}

/** `21 Aralık`; [date] is `yyyy-MM-dd`. */
fun Strings.shortDate(date: String): String = dateParts(date).let { "${it.day} ${months[it.month - 1]}" }

/** `21 Aralık Pazartesi`. */
fun Strings.longDate(date: String): String = dateWithWeekday(shortDate(date), weekdays[dateParts(date).weekday - 1])
