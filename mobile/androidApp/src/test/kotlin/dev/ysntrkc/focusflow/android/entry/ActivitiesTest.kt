package dev.ysntrkc.focusflow.android.entry

import android.content.Intent
import dev.ysntrkc.focusflow.android.MainActivity
import dev.ysntrkc.focusflow.android.TestApplication
import dev.ysntrkc.focusflow.android.app
import dev.ysntrkc.focusflow.android.timer.TimerAction
import dev.ysntrkc.focusflow.android.waitUntil
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The activities open as the launcher and the share sheet open them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApplication::class, sdk = [35])
class ActivitiesTest {
    @After
    fun close() = app.backend.close()

    private fun share() = Intent(app, CaptureActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, "https://example.com/a")

    @Test
    fun should_show_the_dialog_for_shared_text() {
        app.graph.setServiceRunning(true)
        app.signIn()

        Robolectric.buildActivity(CaptureActivity::class.java, share()).use { controller ->
            controller.setup()
            waitUntil("the dialog is open") { ShadowDialog.getLatestDialog()?.isShowing == true }
            assertFalse(controller.get().isFinishing)
        }
    }

    @Test
    fun should_open_the_sign_in_form_when_shared_to_while_signed_out() {
        Robolectric.buildActivity(CaptureActivity::class.java, share()).use { controller ->
            controller.setup()
            waitUntil("it leaves") { controller.get().isFinishing }
            assertEquals(MainActivity::class.java.name, shadowOf(controller.get()).nextStartedActivity.component?.className)
        }
    }

    @Test
    fun should_start_a_focus_from_the_shortcut_once() {
        app.graph.setServiceRunning(true)
        app.signIn()
        fun started() = generateSequence { shadowOf(app).nextStartedService }.count { it.action == TimerAction.START_FOCUS.name }
        val shortcut = Intent(app, MainActivity::class.java).setAction(MainActivity.ACTION_START_FOCUS)

        Robolectric.buildActivity(MainActivity::class.java, shortcut).use { controller ->
            controller.setup()
            assertEquals(1, started())
            controller.recreate()
            assertEquals(0, started())
        }
    }
}
