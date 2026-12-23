package dev.ysntrkc.focusflow.android.timer

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.SystemClock
import dev.ysntrkc.focusflow.android.TestApplication
import dev.ysntrkc.focusflow.android.app
import dev.ysntrkc.focusflow.android.waitUntil
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.app.UserSession
import dev.ysntrkc.focusflow.timer.isActive
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The service, its notification and the end alarm around the real app graph. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApplication::class, sdk = [35])
class TimerServiceTest {
    private lateinit var session: UserSession
    private lateinit var service: ServiceController<TimerService>
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val posted get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Before
    fun signIn() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        app.backend.task("a", "Bölüm 3")
        app.graph.setServiceRunning(true)
        session = app.signIn()
    }

    @After
    fun close() = app.backend.close()

    /** As the system does after `startForegroundService`, which Robolectric only records. */
    private fun runStartedService() {
        waitUntil("the service is started") { shadowOf(app).peekNextStartedService() != null }
        service = Robolectric.buildService(TimerService::class.java, shadowOf(app).nextStartedService).create().startCommand(0, 1)
    }

    private fun startFocus() {
        session.timer.startFocus(25, "a")
        waitUntil("the focus runs") { session.timer.snapshot.value?.isActive == true }
        runStartedService()
        waitUntil("the notification shows the focus") { running()?.title == "Bölüm 3" }
    }

    private fun running(): Notification? = shadowOf(service.get()).lastForegroundNotification

    private val Notification.title get() = extras.getString(Notification.EXTRA_TITLE)
    private val Notification.text get() = extras.getString(Notification.EXTRA_TEXT)

    private fun press(notification: Notification, label: String) {
        val intent: PendingIntent = notification.actions.single { it.title == label }.actionIntent
        service.withIntent(shadowOf(intent).savedIntent).startCommand(0, 2)
    }

    @Test
    fun should_show_the_countdown_and_pause_from_the_notification() {
        startFocus()
        val shown = running()!!
        assertTrue(shown.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertEquals(listOf("Duraklat", "+5 dk", "Bitir"), shown.actions.map { it.title.toString() })

        press(shown, "Duraklat")

        waitUntil("the notification stands still") { running()?.text == "‖ 25:00 · Odak · Duraklatıldı" }
        assertEquals(TimerCommandType.PAUSE, app.backend.commands.last().type)
        assertTrue(alarms.scheduledAlarms.isEmpty(), "a paused focus has no end")
    }

    @Test
    fun should_ignore_a_button_of_a_session_that_is_over() {
        startFocus()
        val old = running()!!
        session.timer.finish()
        waitUntil("the focus is over") { session.timer.snapshot.value?.isActive == false }
        val sent = app.backend.commands.size

        press(old, "Bitir")
        waitUntil("the service stops") { shadowOf(app.mainLooper).idleFor(Duration.ofSeconds(1)); shadowOf(service.get()).isStoppedBySelf }

        assertEquals(sent, app.backend.commands.size)
    }

    @Test
    fun should_set_the_alarm_to_the_end_and_move_it_when_extended() {
        startFocus()
        assertEquals(SystemClock.elapsedRealtime() + 25 * 60_000, alarms.peekNextScheduledAlarm()!!.triggerAtMs)

        press(running()!!, "+5 dk")

        waitUntil("the alarm moved") {
            alarms.peekNextScheduledAlarm()?.triggerAtMs?.let { it >= SystemClock.elapsedRealtime() + 29 * 60_000 } == true
        }
        assertEquals(1, alarms.scheduledAlarms.size)
    }

    @Test
    fun should_announce_the_end_once_and_start_the_break_from_there() {
        startFocus()
        val alarm = shadowOf(alarms.peekNextScheduledAlarm()!!.operation).savedIntent
        app.backend.now += 25 * 60_000

        EndAlarmReceiver().onReceive(app, alarm)

        val end = assertNotNull(posted.getNotification(TimerNotifications.END_ID))
        assertEquals("Odak tamamlandı", end.title)
        waitUntil("the end is read") { shadowOf(app.mainLooper).idleFor(Duration.ofSeconds(1)); session.timer.snapshot.value?.isActive == false }
        app.getSystemService(NotificationManager::class.java).cancelAll()
        EndAlarmReceiver().onReceive(app, alarm)
        assertNull(posted.getNotification(TimerNotifications.END_ID), "one session is announced once")

        press(end, "Molaya başla")

        waitUntil("the break runs") { session.timer.snapshot.value?.let { it.isActive && it.phase == TimerPhase.SHORT_BREAK } == true }
        waitUntil("the notification shows the break") { running()?.title == "Kısa mola" }
        assertEquals(300, app.backend.commands.last().durationSeconds)
    }

    @Test
    fun should_stop_when_the_timer_is_idle() {
        startFocus()

        press(running()!!, "Bitir")

        waitUntil("the service stops") { shadowOf(app.mainLooper).idleFor(Duration.ofSeconds(1)); shadowOf(service.get()).isStoppedBySelf }
        assertTrue(shadowOf(service.get()).isForegroundStopped)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }
}
