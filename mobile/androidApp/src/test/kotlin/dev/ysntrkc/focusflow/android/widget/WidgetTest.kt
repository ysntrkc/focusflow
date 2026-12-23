package dev.ysntrkc.focusflow.android.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import dev.ysntrkc.focusflow.android.TestApplication
import dev.ysntrkc.focusflow.android.app
import dev.ysntrkc.focusflow.android.timer.SystemClockFace
import dev.ysntrkc.focusflow.android.timer.TimerAction
import dev.ysntrkc.focusflow.android.timer.TimerView
import dev.ysntrkc.focusflow.android.waitUntil
import dev.ysntrkc.focusflow.ui.i18n.TurkishStrings
import dev.ysntrkc.focusflow.ui.theme.ThemeChoice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The model from the real app graph, and both widgets drawn as the launcher would. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApplication::class, sdk = [35], qualifiers = "w412dp-h892dp-xhdpi")
class WidgetTest {
    @After
    fun close() = app.backend.close()

    private fun model(): WidgetModel {
        var model: WidgetModel? = null
        app.launch { model = app.timer.widget.first() }
        waitUntil("the widget has a model") { model != null }
        return model!!
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    private fun draw(name: String, model: WidgetModel, medium: Boolean, theme: ThemeChoice = ThemeChoice.LIGHT): View {
        val (width, height) = if (medium) 330 to 150 else 170 to 64
        val views = runBlocking {
            GlanceRemoteViews().compose(app, DpSize(width.dp, height.dp)) { WidgetContent(model, WidgetColors(theme), medium) }.remoteViews
        }
        val density = app.resources.displayMetrics.density
        val w = (width * density).toInt()
        val h = (height * density).toInt()
        val parent = FrameLayout(app)
        val view = views.apply(app, parent)
        parent.addView(view, FrameLayout.LayoutParams(w, h))
        parent.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        parent.layout(0, 0, w, h)
        System.getProperty("focusflow.screenshots")?.let { dir ->
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            parent.draw(Canvas(bitmap))
            File(dir, "$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return parent
    }

    private fun texts(view: View): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun assertFits(view: View) = texts(view).forEach { text ->
        assertTrue(text.width > 0 && text.height > 0, "\"${text.text}\" is visible")
        val cut = (0 until text.layout.lineCount).any { text.layout.getEllipsisCount(it) > 0 }
        assertTrue(!cut && text.layout.height <= text.height, "\"${text.text}\" is not cut")
    }

    @Test
    fun should_offer_todays_first_task() {
        app.backend.task("a", "Bölüm 3 taslağını bitir ve danışmana gönder")
        app.backend.plan = listOf("a")
        app.graph.setServiceRunning(true)
        app.signIn()
        waitUntil("the plan is read") { model().taskId == "a" }

        val model = model()

        assertEquals("Bugün" to "Bölüm 3 taslağını bitir ve danışmana gönder", model.label to model.title)
        assertEquals(TimerAction.START_FOCUS, model.action)
        val medium = draw("widget-medium-idle", model, medium = true)
        assertEquals(listOf("Bugün", model.title, "Odaklan", "Hızlı ekle"), texts(medium).map { it.text.toString() })
        assertFits(medium)
        draw("widget-small-idle", model, medium = false)
    }

    @Test
    fun should_let_the_system_count_down_a_running_focus() {
        app.backend.task("a", "Bölüm 3 taslağı")
        app.graph.setServiceRunning(true)
        val session = app.signIn()
        session.timer.startFocus(25, "a")
        waitUntil("the widget shows the focus") { model().clock != null && model().title != null }

        val model = model()

        assertEquals(TimerAction.PAUSE, model.action)
        assertEquals(session.timer.snapshot.value?.sessionId, model.sessionId)
        for (medium in listOf(true, false)) {
            val view = draw(if (medium) "widget-medium-running" else "widget-small-running", model, medium)
            val clock = texts(view).filterIsInstance<Chronometer>().single()
            assertTrue(clock.isCountDown)
            assertFits(view)
        }
        draw("widget-medium-running-dark", model, medium = true, ThemeChoice.DARK)
        draw("widget-small-running-dark", model, medium = false, ThemeChoice.DARK)
    }

    @Test
    fun should_stand_still_when_paused() {
        app.graph.setServiceRunning(true)
        val session = app.signIn()
        session.timer.startFocus(25, null)
        waitUntil("it runs") { model().action == TimerAction.PAUSE && !session.timer.pending.value }
        session.timer.pause()
        waitUntil("it is paused") { model().action == TimerAction.RESUME }

        assertEquals(SystemClockFace.Still("‖ 25:00"), model().clock)
        assertFits(draw("widget-medium-paused", model(), medium = true))
        val clock = texts(draw("widget-small-paused", model(), medium = false)).last()
        assertEquals(0, clock.layout.getEllipsisCount(0), "the time is not cut")
    }

    @Test
    fun should_open_the_app_when_signed_out() {
        val model = widgetModel(TimerView(null, null, null), 0, 0, TurkishStrings)

        assertEquals(null to "Giriş yap", model.action to model.button)
        draw("widget-small-signed-out", model, medium = false)
    }
}
