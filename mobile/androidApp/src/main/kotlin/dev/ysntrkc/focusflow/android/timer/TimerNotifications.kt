package dev.ysntrkc.focusflow.android.timer

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.provider.Settings
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.ysntrkc.focusflow.android.MainActivity
import dev.ysntrkc.focusflow.android.R
import dev.ysntrkc.focusflow.ui.i18n.Strings

/** Builds and posts the running timer's notification and the one at the end of a phase. */
class TimerNotifications(private val context: Context, private val strings: () -> Strings) {
    private val manager = NotificationManagerCompat.from(context)

    val enabled: Boolean get() = manager.areNotificationsEnabled()

    /** Also renames the channels after a language change. */
    fun createChannels() {
        val sound = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build()
        manager.createNotificationChannelsCompat(
            listOf(
                NotificationChannelCompat.Builder(TIMER_CHANNEL, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName(strings().timerChannel).setSound(null, null).setVibrationEnabled(false).setShowBadge(false).build(),
                NotificationChannelCompat.Builder(END_CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName(strings().endChannel).setSound(Settings.System.DEFAULT_NOTIFICATION_URI, sound).setVibrationEnabled(true).build(),
            ),
        )
    }

    /** Null [notice] while the state is still being read. */
    fun running(notice: TimerNotice?, sessionId: String?): Notification {
        val builder = NotificationCompat.Builder(context, TIMER_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setColor(context.getColor(R.color.launcher_background))
            .setContentTitle(notice?.title ?: strings().appName)
            .setContentText(notice?.text ?: strings().syncing)
            .setContentIntent(openApp())
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setRequestPromotedOngoing(true)
        when (val clock = notice?.clock) {
            is SystemClockFace.CountDown ->
                builder.setWhen(clock.toMs).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            is SystemClockFace.CountUp -> builder.setWhen(clock.fromMs).setShowWhen(true).setUsesChronometer(true)
            is SystemClockFace.Still -> builder.setShowWhen(false).setShortCriticalText(clock.text)
            null -> builder.setShowWhen(false)
        }
        notice?.actions?.forEach { builder.addAction(0, strings().actionLabel(it), TimerService.pendingAction(context, it, sessionId)) }
        return builder.build()
    }

    fun postRunning(notification: Notification) = post(RUNNING_ID, notification)

    fun postEnd(end: PhaseEnd) {
        val notice = endNotice(end, strings())
        val builder = event(notice.title, notice.text)
        if (notice.offersBreak) {
            builder.addAction(0, strings().actionLabel(TimerAction.START_BREAK), TimerService.pendingAction(context, TimerAction.START_BREAK, end.sessionId))
        }
        cancelNudge()
        post(END_ID, builder.build())
    }

    fun cancelEnd() = manager.cancel(END_ID)

    fun postNudge(minutes: Int) = post(NUDGE_ID, event(strings().nudgeTitle, strings().flowNudge(minutes)).build())

    fun cancelNudge() = manager.cancel(NUDGE_ID)

    private fun event(title: String, text: String) = NotificationCompat.Builder(context, END_CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_timer)
        .setColor(context.getColor(R.color.launcher_background))
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setContentIntent(openApp())
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)

    // Without the permission notify() does nothing; the app says so in Ayarlar.
    @SuppressLint("MissingPermission")
    private fun post(id: Int, notification: Notification) {
        if (enabled) manager.notify(id, notification)
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val TIMER_CHANNEL = "timer"
        const val END_CHANNEL = "session-end"
        const val RUNNING_ID = 1
        const val END_ID = 2
        const val NUDGE_ID = 3
    }
}
