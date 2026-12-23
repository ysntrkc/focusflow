package dev.ysntrkc.focusflow.android.timer

import android.content.Context
import androidx.core.content.edit
import dev.ysntrkc.focusflow.android.DevicePreferences
import dev.ysntrkc.focusflow.android.entry.publishShortcuts
import dev.ysntrkc.focusflow.android.widget.WidgetModel
import dev.ysntrkc.focusflow.android.widget.updateWidgets
import dev.ysntrkc.focusflow.android.widget.widgetModel
import dev.ysntrkc.focusflow.api.generated.TaskResponse
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.app.AppGraph
import dev.ysntrkc.focusflow.app.AppState
import dev.ysntrkc.focusflow.app.UserSession
import dev.ysntrkc.focusflow.timer.isActive
import dev.ysntrkc.focusflow.ui.i18n.stringsFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The timer as shown outside the app; [timer] is null when signed out or nothing was read yet. */
data class TimerView(val session: UserSession?, val timer: TimerSnapshot?, val task: String?, val next: TaskResponse? = null)

/**
 * Follows the timer for as long as the process lives: starts the service when a timer runs, keeps
 * the end alarm on the current end and announces it once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TimerSurfaces(
    private val context: Context,
    private val graph: AppGraph,
    private val preferences: DevicePreferences,
    private val scope: CoroutineScope,
) {
    val notifications = TimerNotifications(context) { stringsFor(preferences.locale.value) }
    private val alarm = EndAlarm(context)
    private val store = context.getSharedPreferences("focusflow_timer", Context.MODE_PRIVATE)
    private val visible = MutableStateFlow(false)

    /** Emits nothing while the stored session is being read. */
    val view: Flow<TimerView> = graph.state.flatMapLatest { state ->
        when (state) {
            AppState.Loading -> emptyFlow()
            is AppState.SignedIn -> with(state.session) {
                combine(timer.snapshot, tasks, nextTask) { timer, tasks, next ->
                    TimerView(this, timer, tasks?.find { it.id == timer?.taskId }?.title, next)
                }
            }
            AppState.SignedOut, AppState.WaitingForNetwork -> flowOf(TimerView(null, null, null))
        }
    }.distinctUntilChanged()

    /** What the widgets show, in the chosen language. */
    val widget: Flow<WidgetModel> = combine(view, preferences.locale) { view, locale ->
        widgetModel(view, view.session?.timer?.nowMs() ?: 0, System.currentTimeMillis(), stringsFor(locale))
    }.distinctUntilChanged()

    fun start() {
        notifications.createChannels()
        scope.launch { preferences.locale.drop(1).collect { notifications.createChannels() } }
        scope.launch { preferences.locale.collect { publishShortcuts(context, stringsFor(it)) } }
        scope.launch { combine(widget, preferences.theme) { model, theme -> model to theme }.collectLatest { updateWidgets(context) } }
        scope.launch {
            var before: TimerSnapshot? = null
            view.collect { now ->
                follow(before, now)
                before = now.timer
            }
        }
        scope.launch {
            combine(view.map { it.timer?.takeIf { timer -> timer.isActive }?.sessionId }, visible) { active, seen -> active to seen }
                .distinctUntilChanged()
                // From the background the system may refuse; a tap on a notification or the app comes later.
                .collect { (active, _) -> if (active != null) TimerService.start(context) }
        }
        scope.launch {
            view.distinctUntilChangedBy { it.session }.flatMapLatest { it.session?.backgroundNudges ?: emptyFlow() }
                .collect(notifications::postNudge)
        }
    }

    fun setVisible(visible: Boolean) {
        this.visible.value = visible
        // Seen in the app: the end as the sheet, the nudge as the running flow.
        notifications.cancelEnd()
        notifications.cancelNudge()
    }

    /** Announces the end of a phase; the alarm and the service may both ask, the first one wins. */
    fun announce(end: PhaseEnd) {
        if (store.getString(ANNOUNCED, null) == end.sessionId) return
        store.edit { putString(ANNOUNCED, end.sessionId) }
        notifications.postEnd(end)
    }

    private fun follow(before: TimerSnapshot?, now: TimerView) {
        val timer = now.timer
        if (timer == null) {
            if (now.session == null) {
                alarm.cancel()
                notifications.cancelEnd()
                notifications.cancelNudge()
            }
            return
        }
        val serverNow = now.session!!.timer.nowMs()
        if (before != null && hasJustRunOut(before, timer, serverNow)) phaseEndOf(before, taskOf(now, before))?.let(::announce)

        val left = msUntilEnd(timer, serverNow)
        // Out of time but not ended yet: the alarm is due this moment, the result follows.
        if (timer.status == TimerStatus.RUNNING && left == null) return
        val end = phaseEndOf(timer, now.task)
        if (left != null && end != null) alarm.schedule(end, left) else alarm.cancel()
        if (timer.isActive) {
            // Also when it was paused or extended elsewhere after this phone had announced its end.
            if (store.getString(ANNOUNCED, null) == timer.sessionId) store.edit { remove(ANNOUNCED) }
            notifications.cancelEnd()
        } else {
            notifications.cancelNudge()
        }
    }

    private fun taskOf(view: TimerView, timer: TimerSnapshot): String? =
        view.session?.tasks?.value?.find { it.id == timer.taskId }?.title

    private companion object {
        const val ANNOUNCED = "announced"
    }
}
