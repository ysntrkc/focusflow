package dev.ysntrkc.focusflow.ui

import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import dev.ysntrkc.focusflow.api.createHttpClient
import dev.ysntrkc.focusflow.app.DismissedUpdateStore
import dev.ysntrkc.focusflow.app.UpdateCheck
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class UpdateTest {
    private val apk = "https://github.com/ysntrkc/focusflow/releases/download/android-v0.2.0/focusflow-0.2.0.apk"
    private val opened = mutableListOf<String>()
    private val uris = object : UriHandler {
        override fun openUri(uri: String) {
            opened += uri
        }
    }
    private val updates = UpdateCheck(
        createHttpClient(
            MockEngine { respond("""[{"tag_name":"android-v0.2.0","assets":[{"name":"focusflow-0.2.0.apk","browser_download_url":"$apk"}]}]""") },
            "https://focusflow.test",
        ),
        "0.1.0",
        object : DismissedUpdateStore {
            override fun read(): String? = null

            override fun write(version: String) = Unit
        },
    ) { 0L }

    @Test
    fun should_offer_a_new_version_and_keep_it_in_settings_when_closed() = appTest(updates = updates, uris = uris) {
        updates.check()
        signIn()
        waitForText("Yeni sürüm: 0.2.0")
        screenshot("update-banner")
        click("İndir")
        assertEquals(listOf(apk), opened)

        ui.onNodeWithContentDescription("Kapat").performClick()
        waitUntilGone("Yeni sürüm: 0.2.0")

        ui.onNodeWithContentDescription("Ayarlar").performClick()
        waitForText("Yeni sürüm: 0.2.0")
        screenshot("update-settings")
    }
}
