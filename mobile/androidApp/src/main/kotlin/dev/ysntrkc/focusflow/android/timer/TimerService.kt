package dev.ysntrkc.focusflow.android.timer

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.ysntrkc.focusflow.android.FocusFlowApplication
import dev.ysntrkc.focusflow.android.sync.SyncWorker
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.app.AppState
import dev.ysntrkc.focusflow.app.UserSession
import dev.ysntrkc.focusflow.timer.breakSeconds
import dev.ysntrkc.focusflow.timer.isActive
import dev.ysntrkc.focusflow.ui.i18n.stringsFor
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs while the timer is RUNNING or PAUSED (§3.13): it shows the live notification and keeps the
 * session connected. Buttons outside the app start it with their action, so a tap works even when
 * the process was gone.
 */
class TimerService : Service() {
    private val app get() = application as FocusFlowApplication
    private val scope = MainScope()

    /** Button presses still being handled; the service waits for them before it stops. */
    private val busy = MutableStateFlow(0)

    /** The latest start; each one looks at the timer again, so the service never outlives it. */
    private val startId = MutableStateFlow(0)
    private var following = false

    /** The last thing shown, reused at once when a new start command must go to the foreground. */
    private var shown: TimerView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        this.startId.value = startId
        if (!goForeground(shown)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val action = intent?.action?.let { name -> TimerAction.entries.find { it.name == name } }
        when {
            action != null -> whileBusy { perform(action, intent.getStringExtra(SESSION), intent.getStringExtra(TASK)) }
            intent?.action == CATCH_UP -> whileBusy { catchUp(intent.getLongExtra(VERSION, 0)) }
        }
        if (!following) {
            following = true
            app.graph.setServiceRunning(true)
            scope.launch { follow() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        app.graph.setServiceRunning(false)
        super.onDestroy()
    }

    private fun whileBusy(block: suspend () -> Unit) {
        busy.update { it + 1 }
        scope.launch {
            try {
                block()
            } finally {
                busy.update { it - 1 }
            }
        }
    }

    /** Another device changed the timer: the service stays until this phone shows [version] too. */
    private suspend fun catchUp(version: Long) {
        val shown = withTimeoutOrNull(START_TIMEOUT_MS) {
            val session = (app.graph.state.first { it != AppState.Loading } as? AppState.SignedIn)?.session ?: return@withTimeoutOrNull false
            session.syncNow() && app.timer.view.first { (it.timer?.version ?: -1) >= version } != null
        }
        if (shown != true) SyncWorker.enqueue(this)
    }

    private suspend fun follow() {
        combine(app.timer.view, app.preferences.locale, busy, startId) { view, _, busy, start -> Triple(view, busy, start) }.collectLatest { (view, busy, start) ->
            shown = view
            val timer = view.timer
            when {
                timer?.isActive == true -> if (!goForeground(view)) stopSelf()
                busy > 0 -> Unit
                else -> {
                    // Signed in but nothing read yet: the first sync may still bring a timer.
                    if (timer == null && view.session != null) delay(FIRST_SYNC_MS)
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    // The finished session is still being fetched for the end-of-session sheet.
                    if (view.session != null) delay(LINGER_MS)
                    stopSelf(start)
                }
            }
        }
    }

    /** False when the system does not allow it now (Android 12+, from the background). */
    private fun goForeground(view: TimerView?): Boolean {
        val timer = view?.timer?.takeIf { it.isActive }
        val notice = timer?.let {
            timerNotice(it, view.task, view.session!!.timer.nowMs(), System.currentTimeMillis(), stringsFor(app.preferences.locale.value))
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        return try {
            ServiceCompat.startForeground(
                this, TimerNotifications.RUNNING_ID, app.timer.notifications.running(notice, timer?.sessionId), type,
            )
            true
        } catch (e: IllegalStateException) {
            Log.w(TAG, "The system refused the foreground service", e)
            false
        }
    }

    private suspend fun perform(action: TimerAction, sessionId: String?, taskId: String?) {
        val state = withTimeoutOrNull(START_TIMEOUT_MS) { app.graph.state.first { it != AppState.Loading } }
        val session = (state as? AppState.SignedIn)?.session ?: return
        val timer = withTimeoutOrNull(FIRST_SYNC_MS) { session.timer.snapshot.first { it != null } } ?: return
        session.timer.pending.first { !it }
        if (action == TimerAction.START_BREAK) {
            app.timer.notifications.cancelEnd()
            startBreak(session, sessionId)
        } else if (action == TimerAction.START_FOCUS) {
            if (!timer.isActive) startFocus(session, taskId)
        } else if (timer.sessionId == sessionId && action.fits(timer)) {
            when (action) {
                TimerAction.PAUSE -> session.timer.pause()
                TimerAction.RESUME -> session.timer.resume()
                TimerAction.EXTEND -> session.timer.extend()
                TimerAction.FINISH -> session.timer.finish()
                TimerAction.SKIP_BREAK -> session.timer.skipBreak()
                TimerAction.START_BREAK, TimerAction.START_FOCUS -> Unit
            }
        }
        session.timer.pending.first { !it }
    }

    /** [taskId] is the task the button showed; the tile and the shortcut take today's first one. */
    private suspend fun startFocus(session: UserSession, taskId: String?) {
        val tasks = withTimeoutOrNull(LOCAL_READ_MS) { session.tasks.first { it != null } }.orEmpty()
        withTimeoutOrNull(LOCAL_READ_MS) { session.plannedToday.first { it != null } }
        val task = tasks.find { it.id == taskId } ?: session.nextTask.first()
        val minutes = task?.focusMinutes ?: session.settings.value?.focusMinutes ?: UserSession.DEFAULT_FOCUS_MINUTES
        session.timer.startFocus(minutes, task?.id)
    }

    /** The phone may not know yet that the focus it announced has ended; the break waits for that. */
    private suspend fun startBreak(session: UserSession, finished: String?) {
        val ended: (TimerSnapshot?) -> Boolean = { it != null && !(it.isActive && it.sessionId == finished) }
        val timer = withTimeoutOrNull(END_TIMEOUT_MS) { session.timer.snapshot.first(ended) } ?: return
        if (timer.isActive || timer.suggestedNextPhase == TimerPhase.FOCUS) return
        session.timer.startBreak(timer.suggestedNextPhase, breakSeconds(timer, session.settings.value))
    }

    companion object {
        private const val TAG = "TimerService"
        private const val SESSION = "sessionId"
        private const val TASK = "taskId"
        private const val CATCH_UP = "CATCH_UP"
        private const val VERSION = "version"
        private const val LOCAL_READ_MS = 2_000L
        private const val START_TIMEOUT_MS = 30_000L
        private const val FIRST_SYNC_MS = 10_000L
        private const val END_TIMEOUT_MS = 20_000L
        private const val LINGER_MS = 5_000L

        /** Starts the service; false when the system does not allow it now. */
        fun start(context: Context, intent: Intent = Intent(context, TimerService::class.java)): Boolean = try {
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (e: IllegalStateException) {
            Log.w(TAG, "The system refused to start the service", e)
            false
        }

        fun actionIntent(context: Context, action: TimerAction, sessionId: String?, taskId: String? = null): Intent =
            Intent(context, TimerService::class.java).setAction(action.name).putExtra(SESSION, sessionId).putExtra(TASK, taskId)

        /** For a message about a timer that runs elsewhere; the service reads it and shows it. */
        fun catchUpIntent(context: Context, version: Long): Intent =
            Intent(context, TimerService::class.java).setAction(CATCH_UP).putExtra(VERSION, version)

        fun pendingAction(context: Context, action: TimerAction, sessionId: String?): PendingIntent = PendingIntent.getForegroundService(
            context,
            0,
            actionIntent(context, action, sessionId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
