package dev.ysntrkc.focusflow.android.entry

import android.service.quicksettings.Tile
import androidx.core.content.pm.ShortcutManagerCompat
import dev.ysntrkc.focusflow.android.TestApplication
import dev.ysntrkc.focusflow.android.app
import dev.ysntrkc.focusflow.android.timer.TimerService
import dev.ysntrkc.focusflow.android.waitUntil
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The tile, the shortcuts and quick capture outside the app. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApplication::class, sdk = [35])
class EntryPointsTest {
    @After
    fun close() = app.backend.close()

    @Test
    fun should_start_todays_first_task_from_the_tile() {
        app.backend.task("done", "Bitti", TaskStatus.DONE)
        app.backend.task("a", "Bölüm 3") { copy(focusMinutes = 50) }
        app.backend.plan = listOf("done", "a")
        app.graph.setServiceRunning(true)
        app.signIn()
        val tile = Robolectric.buildService(FocusTileService::class.java).create().get()
        tile.onStartListening()
        waitUntil("the tile shows the next task") { tile.qsTile.subtitle == "Bölüm 3" }
        assertEquals(Tile.STATE_INACTIVE, tile.qsTile.state)

        tile.onClick()
        Robolectric.buildService(TimerService::class.java, shadowOf(app).nextStartedService).create().startCommand(0, 1)

        waitUntil("the tile is on") { tile.qsTile.state == Tile.STATE_ACTIVE }
        val command = app.backend.commands.single()
        assertEquals(Triple(TimerCommandType.START, "a", 3_000), Triple(command.type, command.taskId, command.durationSeconds))
        assertTrue(tile.qsTile.subtitle!!.startsWith("Bitiş "))
        tile.onStopListening()
    }

    @Test
    fun should_send_or_keep_a_capture_from_outside_the_app() {
        app.graph.setServiceRunning(true)
        val session = app.signIn()
        val sent = mutableListOf<Boolean>()

        app.launch { sent += session.captureOutside("Danışmana yaz") }
        waitUntil("it is sent") { sent.size == 1 }
        app.backend.online = false
        app.launch { sent += session.captureOutside("Makaleyi oku") }
        waitUntil("it is stored") { sent.size == 2 }

        assertEquals(listOf(true, false), sent)
        assertEquals(listOf("Danışmana yaz"), app.backend.tasks.map { it.title })
        waitUntil("it waits on the phone") { session.pendingCaptures.value == 1 }
    }

    @Test
    fun should_publish_the_shortcuts_in_the_chosen_language() {
        fun labels() = ShortcutManagerCompat.getDynamicShortcuts(app).associate { it.id to it.shortLabel.toString() }
        waitUntil("they are published") { labels() == mapOf("focus" to "Odaklan", "capture" to "Hızlı ekle") }

        app.preferences.setLocale(dev.ysntrkc.focusflow.ui.i18n.AppLocale.EN)

        waitUntil("they follow the language") { labels() == mapOf("focus" to "Focus", "capture" to "Quick add") }
    }

    @Test
    fun should_make_one_line_of_a_shared_page() {
        assertEquals("Bir makale https://example.com/a", sharedTitle("Bir makale", "https://example.com/a"))
        assertEquals("Bir makale https://example.com/a", sharedTitle("Bir makale", "Bir makale\nhttps://example.com/a"))
        assertEquals("not", sharedTitle(null, " not "))
        assertEquals("", sharedTitle(null, null))

        val name = "x".repeat(190)
        val link = "https://example.com/a"
        for (long in listOf(sharedTitle(name, link), sharedTitle(name, "$name\n$link"), sharedTitle(null, "$link $name"))) {
            assertEquals(200, long.length)
            assertTrue(long.endsWith(" $link"), long)
        }
        assertEquals(200, sharedTitle(null, "y".repeat(300)).length)
    }
}
