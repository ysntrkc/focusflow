package dev.ysntrkc.focusflow.android.timer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import dev.ysntrkc.focusflow.android.FocusFlowApplication

/**
 * The exact alarm at the end of a phase. It fires even when the system has stopped the service or
 * the process; elapsed time, so changing the phone's clock does not move it.
 */
class EndAlarm(private val context: Context) {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    fun schedule(end: PhaseEnd, inMs: Long) {
        val at = SystemClock.elapsedRealtime() + inMs
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
        if (exact) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent(end))
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent(end))
        }
    }

    fun cancel() = alarms.cancel(intent(null))

    private fun intent(end: PhaseEnd?): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, EndAlarmReceiver::class.java).apply {
            if (end != null) {
                putExtra(SESSION, end.sessionId)
                putExtra(FOCUS, end.focus)
                putExtra(FLOW, end.flow)
                putExtra(TASK, end.task)
            }
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val SESSION = "sessionId"
        private const val FOCUS = "focus"
        private const val FLOW = "flow"
        private const val TASK = "task"

        fun read(intent: Intent): PhaseEnd? = intent.getStringExtra(SESSION)?.let {
            PhaseEnd(it, intent.getBooleanExtra(FOCUS, true), intent.getBooleanExtra(FLOW, false), intent.getStringExtra(TASK))
        }
    }
}

class EndAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val end = EndAlarm.read(intent) ?: return
        (context.applicationContext as FocusFlowApplication).timer.announce(end)
        // The server has written the end (rule 4); the service reads it and stops.
        TimerService.start(context)
    }
}
