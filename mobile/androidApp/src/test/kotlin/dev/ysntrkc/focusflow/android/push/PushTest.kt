package dev.ysntrkc.focusflow.android.push

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import androidx.work.WorkManager
import dev.ysntrkc.focusflow.android.TestApplication
import dev.ysntrkc.focusflow.android.app
import dev.ysntrkc.focusflow.android.sync.SyncWorker
import dev.ysntrkc.focusflow.android.timer.TimerNotifications
import dev.ysntrkc.focusflow.android.timer.TimerService
import dev.ysntrkc.focusflow.android.waitUntil
import dev.ysntrkc.focusflow.api.generated.PushConfigResponse
import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.app.UserSession
import dev.ysntrkc.focusflow.timer.TimerMachine
import dev.ysntrkc.focusflow.timer.isActive
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Messages about a timer the user runs on another device. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApplication::class, sdk = [35])
class PushTest {
    private val posted get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val Notification.title get() = extras.getString(Notification.EXTRA_TITLE)
    private val Notification.text get() = extras.getString(Notification.EXTRA_TEXT)
    private val end get() = posted.getNotification(TimerNotifications.END_ID)

    @After
    fun close() = app.backend.close()

    /** Signed in, then left alone: no stream and no service, as on a phone in a pocket. */
    private fun signInAndLeave(): UserSession {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        app.backend.push = PushConfigResponse(projectId = "focus-test", applicationId = "app", apiKey = "key", senderId = "42")
        app.backend.task("a", "Bölüm 3")
        app.graph.setServiceRunning(true)
        val session = app.signIn()
        waitUntil("the tasks are read") { session.tasks.value?.isNotEmpty() == true }
        waitUntil("the phone is registered") { app.backend.pushAddress == "installation-1" }
        app.graph.setServiceRunning(false)
        return session
    }

    /** The web starts a focus; the phone hears of it only through a message. */
    private fun startElsewhere(): String {
        val id = "019b0000-0000-7000-8000-00000000f001"
        val command = TimerCommand(
            commandId = "019b0000-0000-7000-8000-00000000c001", expectedVersion = app.backend.timer.version, type = TimerCommandType.START,
            phase = TimerPhase.FOCUS, mode = TimerMode.TIMED, durationSeconds = 25 * 60, taskId = "a", sessionId = id,
        )
        app.backend.timer = TimerMachine.apply(app.backend.timer, command, app.backend.now, 4).state
        return id
    }

    private fun receive(vararg data: Pair<String, String>, urgent: Boolean = true) {
        var done = false
        app.launch {
            app.push.receive(mapOf("userId" to app.backend.user.id) + data, urgent)
            done = true
        }
        waitUntil("the message is handled") { done }
    }

    private fun ended(id: String) =
        arrayOf("version" to "2", "active" to "false", "endedSessionId" to id, "endedPhase" to "FOCUS", "endedMode" to "TIMED", "endedTaskId" to "a")

    @Test
    fun should_show_the_countdown_and_set_the_alarm_when_a_focus_starts_elsewhere() {
        signInAndLeave()
        startElsewhere()

        receive("version" to "1", "active" to "true")

        val service = Robolectric.buildService(TimerService::class.java, shadowOf(app).nextStartedService).create().startCommand(0, 1)
        waitUntil("the notification shows the focus") { shadowOf(service.get()).lastForegroundNotification?.title == "Bölüm 3" }
        assertEquals(1, alarms.scheduledAlarms.size)
        assertFalse(shadowOf(service.get()).isStoppedBySelf)
    }

    @Test
    fun should_keep_the_service_while_the_network_is_slow() {
        val session = signInAndLeave()
        startElsewhere()
        app.backend.online = false
        receive("version" to "1", "active" to "true")

        val service = Robolectric.buildService(TimerService::class.java, shadowOf(app).nextStartedService).create().startCommand(0, 1)
        repeat(3) { shadowOf(app.mainLooper).idleFor(Duration.ofMillis(100)) }
        assertFalse(session.timer.snapshot.value!!.isActive)
        waitUntil("the job takes over") { WorkManager.getInstance(app).getWorkInfosForUniqueWork(SyncWorker.NAME).get().isNotEmpty() }
        service.destroy()
    }

    @Test
    fun should_still_set_the_alarm_when_google_lowered_the_priority() {
        val session = signInAndLeave()
        startElsewhere()

        receive("version" to "1", "active" to "true", urgent = false)

        waitUntil("the focus is known") { session.timer.snapshot.value?.isActive == true && alarms.scheduledAlarms.size == 1 }
    }

    @Test
    fun should_announce_an_end_the_phone_knew_nothing_about_and_only_once() {
        signInAndLeave()
        val id = startElsewhere()
        app.backend.now += 25 * 60_000

        receive(*ended(id))

        val notice = assertNotNull(end)
        assertEquals("Odak tamamlandı", notice.title)
        assertTrue(notice.text!!.contains("Bölüm 3"))
        app.getSystemService(NotificationManager::class.java).cancelAll()
        receive(*ended(id))
        assertNull(end)
    }

    @Test
    fun should_not_announce_a_focus_that_still_runs_on_this_phone() {
        val session = signInAndLeave()
        val id = startElsewhere()
        receive("version" to "1", "active" to "true", urgent = false)
        waitUntil("the focus is known") { session.timer.snapshot.value?.isActive == true }

        receive(*ended(id))

        assertNull(end)
    }

    @Test
    fun should_not_announce_a_focus_that_was_paused_here_without_a_network() {
        val session = signInAndLeave()
        val id = startElsewhere()
        receive("version" to "1", "active" to "true", urgent = false)
        waitUntil("the focus is known") { session.timer.snapshot.value?.isActive == true }
        app.backend.online = false
        session.timer.pause()
        waitUntil("the focus is paused here") { session.timer.snapshot.value?.status == TimerStatus.PAUSED }

        receive(*ended(id))

        assertNull(end)
    }

    @Test
    fun should_announce_the_end_when_the_phone_missed_that_a_pause_was_over() {
        val session = signInAndLeave()
        val id = startElsewhere()
        fun elsewhere(type: TimerCommandType, commandId: String) {
            val command = TimerCommand(commandId = commandId, expectedVersion = app.backend.timer.version, type = type)
            app.backend.timer = TimerMachine.apply(app.backend.timer, command, app.backend.now, 4).state
        }
        elsewhere(TimerCommandType.PAUSE, "019b0000-0000-7000-8000-00000000c002")
        receive("version" to "2", "active" to "true", urgent = false)
        waitUntil("the pause is known") { session.timer.snapshot.value?.status == TimerStatus.PAUSED }
        elsewhere(TimerCommandType.RESUME, "019b0000-0000-7000-8000-00000000c003")
        app.backend.now += 25 * 60_000

        receive(*ended(id))

        assertNotNull(end)
    }

    @Test
    fun should_ignore_a_message_meant_for_the_account_before() {
        signInAndLeave()

        receive("userId" to "someone-else", *ended("019b0000-0000-7000-8000-00000000f009"))

        assertNull(end)
    }

    @Test
    fun should_stop_and_forget_the_address_when_turned_off_in_settings() {
        signInAndLeave()
        assertEquals(true, app.phone.otherDevices.value)
        assertEquals("focus-test", app.messaging.project)

        app.phone.setOtherDevices(false)

        waitUntil("the server forgot the phone") { app.backend.pushAddress == null && !app.messaging.registered }
        startElsewhere()
        shadowOf(app).clearStartedServices()
        receive("version" to "1", "active" to "true")
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test
    fun should_offer_nothing_when_the_server_sends_no_messages() {
        app.graph.setServiceRunning(true)
        app.signIn()
        shadowOf(app.mainLooper).idleFor(Duration.ofSeconds(1))

        assertNull(app.phone.otherDevices.value)
        assertFalse(app.messaging.registered)
    }
}
