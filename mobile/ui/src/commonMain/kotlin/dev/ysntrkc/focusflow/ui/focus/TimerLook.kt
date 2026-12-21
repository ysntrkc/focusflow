package dev.ysntrkc.focusflow.ui.focus

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.app.TimerController
import dev.ysntrkc.focusflow.timer.clockSeconds
import dev.ysntrkc.focusflow.timer.focusProgress
import dev.ysntrkc.focusflow.timer.isFlow
import dev.ysntrkc.focusflow.ui.i18n.Strings
import dev.ysntrkc.focusflow.ui.theme.Focus
import kotlinx.coroutines.delay

/** Phase colours (design §2.6): focus hema, flow eosin, breaks sage. */
@Composable
fun toneOf(timer: TimerSnapshot): Color = when {
    timer.phase != TimerPhase.FOCUS -> Focus.colors.sage
    timer.isFlow -> Focus.colors.eosin
    else -> Focus.colors.hema
}

/** The faint phase colour behind a running timer. */
@Composable
fun washOf(tone: Color): Color = tone.copy(alpha = 0.07f).compositeOver(Focus.colors.surface)

fun Strings.phaseName(phase: TimerPhase): String = when (phase) {
    TimerPhase.FOCUS -> phaseFocus
    TimerPhase.SHORT_BREAK -> shortBreak
    TimerPhase.LONG_BREAK -> longBreak
}

/** "Odak", "Akış · Duraklatıldı", … */
fun Strings.timerLabel(timer: TimerSnapshot): String {
    val phase = if (timer.isFlow) phaseFlow else phaseName(timer.phase)
    return if (timer.status == TimerStatus.PAUSED) paused(phase) else phase
}

data class ClockFace(val seconds: Long, val progress: Float?)

/** What the clock shows now; it ticks only while [snapshot] runs and the screen is visible. */
@Composable
fun clockFace(timer: TimerController, snapshot: TimerSnapshot, lapMinutes: Int): State<ClockFace> {
    fun read() = timer.nowMs().let { ClockFace(clockSeconds(snapshot, it), focusProgress(snapshot, it, lapMinutes)) }
    return produceState(read(), snapshot, lapMinutes) {
        value = read()
        while (snapshot.status == TimerStatus.RUNNING) {
            delay(TICK_MS)
            value = read()
        }
    }
}

/** Shorter than a second, so no second is skipped. */
private const val TICK_MS = 250L
