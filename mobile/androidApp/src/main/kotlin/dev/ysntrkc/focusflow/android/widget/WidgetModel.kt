package dev.ysntrkc.focusflow.android.widget

import dev.ysntrkc.focusflow.android.timer.SystemClockFace
import dev.ysntrkc.focusflow.android.timer.TimerAction
import dev.ysntrkc.focusflow.android.timer.TimerView
import dev.ysntrkc.focusflow.android.timer.actionLabel
import dev.ysntrkc.focusflow.android.timer.clockFaceOf
import dev.ysntrkc.focusflow.android.timer.mainAction
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.timer.isActive
import dev.ysntrkc.focusflow.timer.isFlow
import dev.ysntrkc.focusflow.ui.focus.timerLabel
import dev.ysntrkc.focusflow.ui.i18n.Strings

/** The phase colours of design §2.6. */
enum class WidgetTone { FOCUS, FLOW, BREAK }

/**
 * What both widgets show. [clock] is null while nothing runs; [action] is null when signed out, and
 * the button then opens the app.
 */
data class WidgetModel(
    val label: String,
    val title: String?,
    val clock: SystemClockFace?,
    val tone: WidgetTone,
    val action: TimerAction?,
    val button: String,
    val quickAdd: String?,
    val sessionId: String? = null,
    val taskId: String? = null,
)

fun widgetModel(view: TimerView, serverNowMs: Long, wallNowMs: Long, strings: Strings): WidgetModel {
    if (view.session == null) {
        return WidgetModel(strings.appName, strings.signIn, null, WidgetTone.FOCUS, null, strings.signIn, null)
    }
    val timer = view.timer?.takeIf { it.isActive }
    val action = mainAction(timer)
    if (timer == null) {
        return WidgetModel(
            label = strings.navToday, title = view.next?.title ?: strings.freeFocus, clock = null, tone = WidgetTone.FOCUS,
            action = action, button = strings.actionLabel(action), quickAdd = strings.quickAdd, taskId = view.next?.id,
        )
    }
    return WidgetModel(
        label = strings.timerLabel(timer),
        title = view.task,
        clock = clockFaceOf(timer, serverNowMs, wallNowMs),
        tone = when {
            timer.phase != TimerPhase.FOCUS -> WidgetTone.BREAK
            timer.isFlow -> WidgetTone.FLOW
            else -> WidgetTone.FOCUS
        },
        action = action,
        button = strings.actionLabel(action),
        quickAdd = strings.quickAdd,
        sessionId = timer.sessionId,
    )
}
