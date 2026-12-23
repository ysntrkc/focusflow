package dev.ysntrkc.focusflow.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import dev.ysntrkc.focusflow.api.Patch
import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.UpdateSessionRequest
import dev.ysntrkc.focusflow.app.AppState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The end-of-session sheet, from a focus that really ran. */
@OptIn(ExperimentalTestApi::class)
class FinishedFocusTest {
    private val title = "Nerede kaldın?"

    /** Runs a focus on the first task of today and finishes it. */
    private fun AppRobot.focusAndFinish(start: String = "Odaklan", minutes: Int = 10, distracted: Boolean = false) {
        signIn()
        click(start)
        waitForText("Duraklat")
        if (distracted) click("Dağıldım")
        backend.now += minutes * 60_000L
        click("Bitir")
        waitForText(title)
    }

    private fun Backend.plannedTask() {
        task("a", "Bölüm 3 taslağı") { copy(resumeNote = "Tablo 2'den devam", returnLink = "https://example.com/doc") }
        plan = listOf("a")
    }

    @Test
    fun should_store_the_note_rating_and_distractions_and_then_offer_the_break() = appTest({ plannedTask() }) {
        focusAndFinish(distracted = true)
        waitForText("Tablo 2'den devam")
        field("Kaldığın yer").performTextReplacement("Sonuç bölümü")
        ui.onNodeWithContentDescription("Odak 4/5").performClick()
        ui.onNodeWithContentDescription("Dağılma sayısını artır").performClick()
        screenshot("finished-focus")
        click("Kaydet")

        waitUntilGone(title)
        waitForText("Kısa mola başlat")
        assertEquals(
            UpdateSessionRequest(
                resumeNote = Patch.Value("Sonuç bölümü"), returnLink = Patch.Value("https://example.com/doc"),
                rating = Patch.Value(4), distractions = Patch.Value(2),
            ),
            backend.sessionEdits.single(),
        )
        ui.onAllNodesWithText("Bugün")[0].performClick()
        waitForText("Sonuç bölümü")
    }

    @Test
    fun should_store_nothing_when_skipped_and_not_ask_again() = appTest({ plannedTask() }) {
        focusAndFinish()
        click("Atla")

        waitUntilGone(title)
        waitForText("Kısa mola başlat")
        assertTrue(backend.sessionEdits.isEmpty())
    }

    @Test
    fun should_offer_a_full_focus_after_five_minutes() = appTest({ plannedTask() }) {
        focusAndFinish(start = "5 dakika başla", minutes = 3)
        waitForText("5 dakikalık başlangıç bitti. Normal odakla (25 dk) devam edebilirsin.")
        screenshot("finished-five-minutes")
        field("Kaldığın yer").performTextInput("Yeni: ")
        click("Devam et")

        waitUntilGone(title)
        waitForText("25:00")
        assertEquals(listOf<Any?>("a", 1500), backend.commands.last().let { listOf(it.taskId, it.durationSeconds) })
        assertEquals(1, backend.sessionEdits.size, "a typed note is stored on the way")
    }

    @Test
    fun should_keep_the_draft_when_the_network_is_gone() = appTest({ plannedTask() }) {
        focusAndFinish()
        field("Kaldığın yer").performTextReplacement("Taslak")
        backend.online = false
        click("Kaydet")
        waitForText("Bu işlem için bağlantı gerekiyor")
        waitForText("Taslak")
        backend.online = true
        click("Kaydet")

        waitUntilGone(title)
        assertEquals("Taslak", backend.sessions.single().resumeNote)
    }

    @Test
    fun should_ask_which_version_stays_when_the_session_changed_elsewhere() = appTest({ plannedTask() }) {
        focusAndFinish()
        field("Kaldığın yer").performTextReplacement("Telefondan")
        backend.sessions[0] = backend.sessions[0].copy(
            resumeNote = "Web'den", version = 2, outcome = SessionOutcome.AUTO_COMPLETED, attendedUntil = "2026-12-21T07:05:00Z",
        )
        click("Kaydet")
        waitForText("Güncel not: Web'den")
        // Trimming would move the draft to the new version without an answer.
        ui.onNodeWithText("Kırp").assertIsNotEnabled()
        screenshot("finished-conflict")
        click("Taslağımla devam et")
        click("Kaydet")

        waitUntilGone(title)
        assertEquals("Telefondan", backend.sessions.single().resumeNote)
    }

    @Test
    fun should_trim_the_quiet_part_and_keep_what_was_typed() = appTest({ plannedTask() }) {
        signIn()
        click("Odaklan")
        waitForText("Duraklat")
        backend.now += 26 * 60_000
        waitForText(title)
        // The server marks a session this way when no device was active near its end.
        backend.sessions[0] = backend.sessions[0].copy(outcome = SessionOutcome.AUTO_COMPLETED, attendedUntil = "2026-12-21T07:15:00Z", version = 2)
        click("Atla")
        ui.onNodeWithText("Geçmiş").performClick()
        (backend.graph.state.value as AppState.SignedIn).session.refresh()
        click("Cihaz 10:15 sonrasında sessizdi")
        waitForText("Kırp")
        field("Kaldığın yer").performTextInput("Özet")
        screenshot("trim")
        click("Kırp")
        waitUntilGone("Kırp")
        click("Kaydet")

        waitUntilGone("Oturumu düzenle")
        assertEquals(listOf<Any?>(900L, "Özet"), backend.sessions.single().let { listOf(it.focusedSeconds, it.resumeNote) })
    }
}
