package dev.ysntrkc.focusflow.android.timer

import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.timer.clockSeconds
import dev.ysntrkc.focusflow.timer.focusedMs
import dev.ysntrkc.focusflow.timer.isActive
import dev.ysntrkc.focusflow.timer.isFlow
import dev.ysntrkc.focusflow.timer.parseInstantOrNull
import dev.ysntrkc.focusflow.ui.focus.timerLabel
import dev.ysntrkc.focusflow.ui.i18n.Strings
import dev.ysntrkc.focusflow.ui.i18n.formatClock

/* What the notification, the alarm and the buttons do for a snapshot, free of Android (§3.13). */

/** The clock of a surface the system draws, in the phone's wall-clock time. */
sealed interface SystemClockFace {
    data class CountDown(val toMs: Long) : SystemClockFace

    data class CountUp(val fromMs: Long) : SystemClockFace

    /** Paused; nothing ticks. */
    data class Still(val text: String) : SystemClockFace
}

/** [serverNowMs] and [wallNowMs] are the same moment on the server's and on the phone's clock. */
fun clockFaceOf(timer: TimerSnapshot, serverNowMs: Long, wallNowMs: Long): SystemClockFace {
    val endsAt = parseInstantOrNull(timer.endsAt)
    return when {
        timer.status != TimerStatus.RUNNING -> SystemClockFace.Still("‖ ${formatClock(clockSeconds(timer, serverNowMs))}")
        // Focused time so far, never 3 h − remaining (§3.12).
        timer.isFlow || endsAt == null -> SystemClockFace.CountUp(wallNowMs - focusedMs(timer, serverNowMs))
        else -> SystemClockFace.CountDown(wallNowMs + endsAt - serverNowMs)
    }
}

data class TimerNotice(
    val title: String,
    val text: String,
    val clock: SystemClockFace,
    val actions: List<TimerAction>,
)

fun timerNotice(timer: TimerSnapshot, task: String?, serverNowMs: Long, wallNowMs: Long, strings: Strings): TimerNotice {
    val clock = clockFaceOf(timer, serverNowMs, wallNowMs)
    val label = strings.timerLabel(timer)
    return TimerNotice(
        title = task ?: strings.phaseFocus.takeIf { timer.phase == TimerPhase.FOCUS } ?: label,
        text = if (clock is SystemClockFace.Still) "${clock.text} · $label" else label,
        clock = clock,
        actions = TimerAction.entries.filter { it.fits(timer) },
    )
}

/** The buttons outside the app, in the order they are shown. */
enum class TimerAction {
    PAUSE,
    RESUME,
    EXTEND,
    FINISH,
    SKIP_BREAK,

    /** On the end notification only. */
    START_BREAK,

    /** From the widget, the tile and the shortcut. */
    START_FOCUS;

    /** Whether the running timer offers it; a late tap on an old button is checked again. */
    fun fits(timer: TimerSnapshot): Boolean {
        val focus = timer.isActive && timer.phase == TimerPhase.FOCUS
        return when (this) {
            PAUSE -> focus && timer.status == TimerStatus.RUNNING
            RESUME -> timer.status == TimerStatus.PAUSED
            EXTEND -> focus && !timer.isFlow
            FINISH -> focus
            SKIP_BREAK -> timer.isActive && !focus
            START_BREAK, START_FOCUS -> false
        }
    }
}

fun Strings.actionLabel(action: TimerAction): String = when (action) {
    TimerAction.PAUSE -> pause
    TimerAction.RESUME -> resume
    TimerAction.EXTEND -> plusFive
    TimerAction.FINISH -> finish
    TimerAction.SKIP_BREAK -> skipBreak
    TimerAction.START_BREAK -> startBreak
    TimerAction.START_FOCUS -> startFocus
}

/** The one button of the widget and the tile. */
fun mainAction(timer: TimerSnapshot?): TimerAction = when {
    timer == null || !timer.isActive -> TimerAction.START_FOCUS
    timer.status == TimerStatus.PAUSED -> TimerAction.RESUME
    timer.phase == TimerPhase.FOCUS -> TimerAction.PAUSE
    else -> TimerAction.SKIP_BREAK
}

/** The phase whose end is announced; it travels in the alarm, so the text needs no other state. */
data class PhaseEnd(val sessionId: String, val focus: Boolean, val flow: Boolean, val task: String?)

fun phaseEndOf(timer: TimerSnapshot, task: String?): PhaseEnd? =
    timer.sessionId?.let { PhaseEnd(it, timer.phase == TimerPhase.FOCUS, timer.isFlow, task) }

/** Milliseconds until the phase ends by itself; null when it is not running or already over. */
fun msUntilEnd(timer: TimerSnapshot, serverNowMs: Long): Long? {
    if (timer.status != TimerStatus.RUNNING) return null
    return parseInstantOrNull(timer.endsAt)?.minus(serverNowMs)?.takeIf { it > 0 }
}

/**
 * True when [before] has just run out and [after] shows it, so the end is announced even if the
 * system held the alarm back. An end from longer ago is not news any more.
 */
fun hasJustRunOut(before: TimerSnapshot, after: TimerSnapshot, serverNowMs: Long): Boolean {
    if (before.status != TimerStatus.RUNNING || after.sessionId == before.sessionId) return false
    val endsAt = parseInstantOrNull(before.endsAt) ?: return false
    return serverNowMs - endsAt in -EARLY_MS..RECENT_MS
}

data class EndNotice(val title: String, val text: String, val offersBreak: Boolean)

fun endNotice(end: PhaseEnd, strings: Strings): EndNotice = when {
    !end.focus -> EndNotice(strings.breakDone, strings.breakDoneBody, offersBreak = false)
    else -> EndNotice(if (end.flow) strings.flowCapped else strings.focusDone, strings.focusDoneBody(end.task), offersBreak = true)
}

private const val EARLY_MS = 1_000L
private const val RECENT_MS = 60_000L
