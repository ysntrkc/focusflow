package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.FakeServer
import dev.ysntrkc.focusflow.api.NetworkDown
import dev.ysntrkc.focusflow.api.json
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UpdateCheckTest {
    private val server = FakeServer()
    private val store = MemoryStore()

    private fun updates(version: String = "0.9.0") = UpdateCheck(server.http, version, store) { server.now }

    private fun releases(vararg releases: String) {
        server.handler = { json(releases.joinToString(",", "[", "]")) }
    }

    @Test
    fun should_offer_the_newest_android_release_when_desktop_released_later() = runTest {
        releases(release("desktop-v2.0.0"), release("android-v0.9.1"), release("android-v0.10.0"), release("android-v0.9.0"))

        val updates = updates().apply { check() }

        assertEquals(AppUpdate("0.10.0", "$DOWNLOADS/android-v0.10.0/focusflow.apk"), updates.available.value)
        val request = server.requests.single()
        assertEquals("api.github.com/repos/ysntrkc/focusflow/releases", request.url.host + request.url.encodedPath)
        assertNull(request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun should_offer_nothing_when_no_release_can_be_installed_over_this_one() = runTest {
        releases(
            release("android-v0.9.0"),
            release("android-v0.8.0"),
            release("android-v1.0.0", """"prerelease":true"""),
            release("android-v1.1.0", """"draft":true"""),
            release("android-v1.2.0-rc1"),
            """{"tag_name":"android-v1.3.0","assets":[]}""",
            """{"tag_name":"android-v1.4.0","assets":[{"name":"focusflow.apk","browser_download_url":"https://example.com/focusflow.apk"}]}""",
        )

        assertNull(updates().apply { check() }.available.value)
    }

    @Test
    fun should_stay_silent_and_ask_again_when_a_check_fails() = runTest {
        val updates = updates()
        server.handler = { json("""{"message":"Not Found"}""", HttpStatusCode.NotFound) }
        updates.check()
        server.handler = { throw NetworkDown() }
        updates.check()
        server.handler = { json("<html>") }
        updates.check()
        assertNull(updates.available.value)

        releases(release("android-v1.0.0"))
        updates.check()

        assertEquals("1.0.0", updates.available.value?.version)
    }

    @Test
    fun should_ask_github_every_six_hours_at_most() = runTest {
        releases()
        val updates = updates()
        updates.check()
        server.now += 6 * 60 * 60 * 1000L - 1
        updates.check()
        assertEquals(1, server.requests.size)

        server.now += 1
        updates.check()

        assertEquals(2, server.requests.size)
    }

    @Test
    fun should_remember_a_closed_banner_until_a_newer_version() = runTest {
        releases(release("android-v1.0.0"))
        updates().apply { check() }.dismiss()

        val restarted = updates().apply { check() }

        assertEquals("1.0.0", restarted.dismissedVersion.value)
        assertEquals("1.0.0", restarted.available.value?.version)
    }

    private fun release(tag: String, extra: String = """"draft":false""") =
        """{"tag_name":"$tag",$extra,"assets":[{"name":"focusflow.apk","browser_download_url":"$DOWNLOADS/$tag/focusflow.apk"}]}"""

    private class MemoryStore : DismissedUpdateStore {
        private var version: String? = null

        override fun read() = version

        override fun write(version: String) {
            this.version = version
        }
    }

    private companion object {
        const val DOWNLOADS = "https://github.com/ysntrkc/focusflow/releases/download"
    }
}
