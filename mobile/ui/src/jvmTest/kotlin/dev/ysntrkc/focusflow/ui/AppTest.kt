package dev.ysntrkc.focusflow.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.room3.Room
import dev.ysntrkc.focusflow.app.UpdateCheck
import dev.ysntrkc.focusflow.data.db.FocusFlowDatabase
import dev.ysntrkc.focusflow.data.db.buildFocusFlow
import java.io.File
import javax.imageio.ImageIO

/** Runs the whole app on a phone-sized canvas (412×892 dp) against a [Backend]. */
@OptIn(ExperimentalTestApi::class)
fun appTest(prepare: Backend.() -> Unit = {}, phone: PhoneAccess? = null, updates: UpdateCheck? = null, uris: UriHandler? = null, test: suspend AppRobot.() -> Unit) {
    val backend = Backend(Room.inMemoryDatabaseBuilder<FocusFlowDatabase>().buildFocusFlow()).apply(prepare)
    try {
        runSkikoComposeUiTest(size = Size(824f, 1784f), density = Density(2f)) {
            backend.graph.start()
            backend.graph.setForeground(true)
            setContent {
                CompositionLocalProvider(LocalUriHandler provides (uris ?: LocalUriHandler.current)) {
                    FocusFlowApp(backend.graph, backend.preferences, "0.1.0", phone, updates)
                }
            }
            AppRobot(this, backend).test()
        }
    } finally {
        backend.close()
    }
}

@OptIn(ExperimentalTestApi::class)
class AppRobot(val ui: SkikoComposeUiTest, val backend: Backend) {
    fun waitForDescription(text: String) =
        ui.waitUntil("\"$text\" is shown", 5_000) { ui.onAllNodesWithContentDescription(text).fetchSemanticsNodes().isNotEmpty() }

    fun waitForText(text: String, substring: Boolean = false) =
        ui.waitUntil("\"$text\" is shown", 5_000) { ui.onAllNodesWithText(text, substring).fetchSemanticsNodes().isNotEmpty() }

    fun waitUntilGone(text: String) =
        ui.waitUntil("\"$text\" is gone", 5_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }

    fun waitFor(what: String, condition: () -> Boolean) = ui.waitUntil(what, 5_000, condition)

    fun field(label: String): SemanticsNodeInteraction = ui.onNode(hasText(label) and hasSetTextAction())

    fun click(text: String) {
        waitForText(text)
        ui.onNodeWithText(text).performClick()
    }

    fun signIn(password: String = "secret") {
        waitForText("Giriş yap")
        field("E-posta").performTextInput("deniz@example.com")
        field("Parola").performTextInput(password)
        ui.onAllNodesWithText("Giriş yap")[1].performClick()
    }

    /** Writes the screen to `-Pscreenshots=<dir>`; does nothing without it. */
    fun screenshot(name: String) {
        val dir = System.getProperty("focusflow.screenshots") ?: return
        ui.waitForIdle()
        val file = File(dir, "$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(ui.captureToImage().toAwtImage(), "png", file)
    }
}
