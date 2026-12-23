package dev.ysntrkc.focusflow.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.ysntrkc.focusflow.api.Patch
import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.UpdateSessionRequest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class HistoryTest {
    private fun AppRobot.openHistory() {
        signIn()
        waitForText("Geçmiş")
        ui.onNodeWithText("Geçmiş").performClick()
        waitForText("Bu hafta")
    }

    private fun Backend.pastSessions() {
        task("a", "Bölüm 3 taslağı")
        session("s1", "2026-12-21T05:00:00Z", 50, "a") {
            copy(rating = 4, distractions = 2, resumeNote = "Tablo 2'den devam", returnLink = "https://example.com/doc")
        }
        session("s2", "2026-12-20T12:00:00Z", 25) { copy(outcome = SessionOutcome.INTERRUPTED) }
        session("s3", "2026-12-20T12:10:00Z", 30, "gone") { copy(overlaps = true, focusedSeconds = 0) }
    }

    @Test
    fun should_list_sessions_by_day_with_their_details() = appTest({ pastSessions() }) {
        openHistory()
        waitForText("Toplam 50 dk")
        waitForText("20 Aralık Pazar")
        waitForText("Toplam 25 dk")
        waitForText("08:00–08:50")
        waitForText("Bölüm 3 taslağı")
        waitForText("Odak 4/5 · 2 dağılma")
        waitForText("Serbest odak")
        waitForText("Erken bitirildi")
        waitForText("Silinmiş görev")
        waitForText("Çakışıyor, toplama girmiyor")
        screenshot("history")
    }

    @Test
    fun should_keep_an_overlapping_session() = appTest({ pastSessions() }) {
        openHistory()
        // The server counts it from here on.
        click("Tut")
        waitUntilGone("Çakışıyor, toplama girmiyor")
        assertEquals(false, backend.sessions.single { it.id == "s3" }.overlaps)
    }

    @Test
    fun should_send_only_the_field_that_changed() = appTest({ pastSessions() }) {
        openHistory()
        click("Serbest odak")
        waitForText("Oturumu düzenle")
        field("Kaldığın yer").performTextInput("Giriş bitti")
        screenshot("history-edit")
        click("Kaydet")

        waitUntilGone("Oturumu düzenle")
        waitForText("Giriş bitti")
        assertEquals(UpdateSessionRequest(resumeNote = Patch.Value("Giriş bitti")), backend.sessionEdits.single())
    }

    @Test
    fun should_delete_only_after_a_confirmation() = appTest({ pastSessions() }) {
        openHistory()
        click("Serbest odak")
        click("Oturumu sil")
        waitForText("Bu odak oturumu silinecek. Devam etmek istiyor musun?")
        waitUntilGone("Oturumu düzenle")
        assertEquals(3, backend.sessions.size)
        ui.onAllNodesWithText("Sil").let { nodes -> nodes[nodes.fetchSemanticsNodes().lastIndex].performClick() }

        waitUntilGone("Serbest odak")
        assertEquals(listOf("s1", "s3"), backend.sessions.map { it.id })
    }

    @Test
    fun should_say_so_when_there_is_nothing_yet() = appTest {
        openHistory()
        waitForText("Son 62 günde kayıtlı odak oturumu yok")
        screenshot("history-empty")
    }
}
