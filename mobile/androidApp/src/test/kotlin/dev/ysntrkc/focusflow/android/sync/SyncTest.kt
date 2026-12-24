package dev.ysntrkc.focusflow.android.sync

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.provider.Settings
import androidx.work.ListenableWorker.Result
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import dev.ysntrkc.focusflow.android.AndroidPhoneAccess
import dev.ysntrkc.focusflow.android.TestApplication
import dev.ysntrkc.focusflow.android.app
import dev.ysntrkc.focusflow.android.push.PushPreferences
import dev.ysntrkc.focusflow.android.waitUntil
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Sending with the app closed, and the way to the battery settings. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApplication::class, sdk = [35])
class SyncTest {
    @After
    fun close() = app.backend.close()

    private fun work(attempt: Int = 0): Result {
        var result: Result? = null
        app.launch { result = TestListenableWorkerBuilder<SyncWorker>(app).setRunAttemptCount(attempt).build().doWork() }
        waitUntil("the worker is done") { result != null }
        return result!!
    }

    @Test
    fun should_send_a_capture_with_the_app_closed_once_there_is_a_network() {
        app.graph.setServiceRunning(true)
        val session = app.signIn()
        app.graph.setServiceRunning(false)
        app.backend.online = false
        app.launch { session.captureOutside("Danışmana yaz") }

        fun queued() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(SyncWorker.NAME).get().singleOrNull()
        waitUntil("the job is queued") { queued()?.state == WorkInfo.State.ENQUEUED }
        assertEquals(NetworkType.CONNECTED, queued()!!.constraints.requiredNetworkType)
        assertEquals(Result.retry(), work(attempt = 7), "unsent work is never given up")

        app.backend.online = true
        assertEquals(Result.success(), work())
        assertEquals(listOf("Danışmana yaz"), app.backend.tasks.map { it.title })
    }

    @Test
    fun should_not_insist_when_there_is_nothing_to_send() {
        app.graph.setServiceRunning(true)
        app.signIn()
        app.graph.setServiceRunning(false)
        app.backend.online = false

        assertEquals(Result.retry(), work())
        assertEquals(Result.success(), work(attempt = 2))
    }

    @Test
    fun should_open_xiaomis_pages_and_fall_back_to_the_apps_own() {
        ReflectionHelpers.setStaticField(Build::class.java, "MANUFACTURER", "Xiaomi")
        val phone = AndroidPhoneAccess(app, PushPreferences(app))

        phone.openBatterySettings()
        assertEquals("com.miui.powerkeeper", shadowOf(app).nextStartedActivity.component?.packageName)

        shadowOf(app).checkActivities(true)
        val details = ComponentName("com.android.settings", "Details")
        val filter = IntentFilter(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addDataScheme("package")
        }
        shadowOf(app.packageManager).addActivityIfNotPresent(details)
        shadowOf(app.packageManager).addIntentFilterForActivity(details, filter)
        phone.openAutostartSettings()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(app).nextStartedActivity.action)
    }

    @Test
    fun should_leave_phones_without_a_strict_battery_manager_alone() {
        ReflectionHelpers.setStaticField(Build::class.java, "MANUFACTURER", "Google")

        assertNull(AndroidPhoneAccess(app, PushPreferences(app)).background.value)
    }
}
