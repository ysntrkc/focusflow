package dev.ysntrkc.focusflow.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.ysntrkc.focusflow.api.generated.ChecklistItem
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TodayTest {
    private fun Backend.threeTasks() {
        task("a", "Bölüm 3 taslağı") {
            copy(
                nextStep = "Giriş paragrafını bitir", resumeNote = "Tablo 2'nin yorumunda kaldım", returnLink = "https://example.com/taslak",
                checklist = listOf(ChecklistItem(id = "1", text = "Giriş", done = true), ChecklistItem(id = "2", text = "Sonuç", done = false)),
            )
        }
        task("b", "Kaynakçayı düzenle") { copy(focusedSeconds = 4_500, estimateMinutes = 120) }
        task("c", "Sunumu gözden geçir", TaskStatus.DONE)
        task("d", "Etik kurul başvurusu", TaskStatus.WAITING) { copy(waitingOn = "Etik kurul", followUpOn = "2026-12-20") }
        plan = listOf("a", "b", "c")
    }

    @Test
    fun should_show_the_plan_and_follow_ups() = appTest({ threeTasks() }) {
        signIn()

        waitForText("Bölüm 3 taslağı")
        waitForText("21 Aralık Pazartesi · 3 görev")
        waitForText("Kontrol listesi 1/2")
        waitForText("1 sa 15 dk / 2 sa")
        waitForText("takip: 20 Aralık", substring = true)
        screenshot("today")
    }

    @Test
    fun should_start_the_first_task_with_one_tap() = appTest({ threeTasks() }) {
        signIn()
        click("Odaklan")

        waitForText("Duraklat")
        assertEquals("a" to 25 * 60, backend.commands.single().let { it.taskId to it.durationSeconds })
    }

    @Test
    fun should_finish_reorder_and_remove_planned_tasks() = appTest({ threeTasks() }) {
        signIn()
        click("Bitir")
        waitFor("the task is done") { backend.tasks.first { it.id == "a" }.status == TaskStatus.DONE }

        waitForDescription("Bölüm 3 taslağı seçenekleri")
        ui.onNodeWithContentDescription("Bölüm 3 taslağı seçenekleri").performClick()
        click("Aşağı taşı")
        waitFor("the task moved down") { backend.plan == listOf("b", "a", "c") }

        ui.onNodeWithContentDescription("Sunumu gözden geçir seçenekleri").performClick()
        screenshot("today-menu")
        ui.onAllNodesWithText("Bugünden çıkar").let { it[it.fetchSemanticsNodes().lastIndex] }.performClick()
        waitFor("the task left the plan") { backend.plan == listOf("b", "a") }
    }

    @Test
    fun should_add_open_tasks_to_an_empty_day() = appTest({
        task("a", "Bölüm 3 taslağı")
        task("b", "Danışmana yaz", TaskStatus.INBOX)
        task("c", "Bitmiş görev", TaskStatus.DONE)
    }) {
        signIn()
        waitForText("Bugün için görev seç")
        click("Görev seç")
        click("Danışmana yaz")
        screenshot("today-pick")
        click("Bugüne ekle")

        waitFor("the plan has the task") { backend.plan == listOf("b") }
        waitForText("Şu an")
    }

    @Test
    fun should_ask_again_later_about_a_waiting_task() = appTest({ threeTasks() }) {
        signIn()
        click("Takip ettim")
        waitForText("Yapılacaklara al")
        screenshot("today-follow-up")
        click("3 gün sonra tekrar sor")

        waitUntilGone("Takip zamanı")
        assertEquals("2026-12-24", backend.tasks.first { it.id == "d" }.followUpOn)
    }

    @Test
    fun should_say_a_status_change_needs_the_network() = appTest({ threeTasks() }) {
        signIn()
        waitForText("Kaynakçayı düzenle")
        backend.online = false
        ui.onNodeWithContentDescription("Kaynakçayı düzenle tamamlandı").performScrollTo().performClick()

        waitForText("Bu işlem için bağlantı gerekiyor")
        ui.onNodeWithContentDescription("Kaynakçayı düzenle tamamlandı").assertIsOff()
        assertEquals(TimerStatus.IDLE, backend.timer.status)
    }
}
