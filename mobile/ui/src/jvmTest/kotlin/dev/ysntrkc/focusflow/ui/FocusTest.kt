package dev.ysntrkc.focusflow.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.timer.TimerMachine
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class FocusTest {
    private fun AppRobot.openFocus() {
        signIn()
        waitForText("Geçmiş")
        ui.onNodeWithText("Odak").performClick()
        waitForText("Süre")
    }

    @Test
    fun should_start_with_the_chosen_length_task_and_intent() = appTest({ task("a", "Bölüm 3 taslağı") }) {
        openFocus()
        click("50 dk")
        click("Görev seçmeden odaklan")
        waitForText("Görev seç")
        screenshot("focus-task-picker")
        click("Bölüm 3 taslağı")
        waitUntilGone("Görev seç")
        click("50 dk")
        ui.onNode(hasSetTextAction()).performTextInput("Girişi bitir")
        screenshot("focus-start")
        click("Odaklan")

        waitForText("50:00")
        waitForText("Girişi bitir")
        assertEquals(listOf<Any?>("a", 3000, "Girişi bitir"), backend.commands.single().let { listOf(it.taskId, it.durationSeconds, it.intent) })
        backend.now += 12 * 60_000 + 500
        waitForText("38:00")
        screenshot("focus-running")
    }

    @Test
    fun should_pause_extend_count_distractions_and_resume() = appTest {
        openFocus()
        click("Odaklan")
        click("Duraklat")
        waitForText("Odak · Duraklatıldı")
        click("+5 dk")
        waitForText("30:00")
        click("Dağıldım")
        waitForText("Dağıldım (1)")
        click("Devam et")

        waitForText("Duraklat")
        assertEquals(
            listOf(TimerCommandType.START, TimerCommandType.PAUSE, TimerCommandType.EXTEND, TimerCommandType.RESUME),
            backend.commands.map { it.type },
        )
    }

    @Test
    fun should_count_up_in_flow_without_plus_five() = appTest {
        openFocus()
        click("Akış")
        click("Odaklan")
        waitForText("00:00")
        backend.now += 101 * 60_000

        waitForText("101:00")
        waitUntilGone("+5 dk")
        screenshot("focus-flow")
        assertEquals(TimerMode.FLOW, backend.timer.mode)
    }

    @Test
    fun should_discard_only_after_a_confirmation() = appTest {
        openFocus()
        click("Odaklan")
        waitForText("Duraklat")
        click("Vazgeç")
        waitForText("Oturumdan vazgeç")
        assertEquals(TimerStatus.RUNNING, backend.timer.status)
        click("Oturumu iptal et")

        waitForText("Süre")
        assertEquals(0, backend.sessions.size)
    }

    @Test
    fun should_offer_a_break_after_a_focus_and_let_it_be_skipped() = appTest {
        openFocus()
        click("Odaklan")
        waitForText("Duraklat")
        backend.now += 10 * 60_000
        click("Bitir")
        click("Atla")
        waitForText("Kısa mola başlat")
        screenshot("focus-break-offer")
        click("Kısa mola başlat")
        waitForText("+5 dk")
        assertEquals(TimerPhase.SHORT_BREAK, backend.timer.phase)
        screenshot("focus-break")
        click("Molayı atla")

        waitForText("Süre")
    }

    @Test
    fun should_keep_the_focus_when_the_network_is_gone() = appTest {
        openFocus()
        backend.online = false
        click("Odaklan")
        waitForText("Duraklat")
        click("Duraklat")
        waitForText("Odak · Duraklatıldı")
        assertEquals(0, backend.commands.size)
    }

    @Test
    fun should_show_the_running_timer_on_the_other_pages() = appTest({
        task("a", "Bölüm 3 taslağı")
        timer = TimerMachine.apply(
            timer,
            TimerCommand(commandId = "c", expectedVersion = 0, type = TimerCommandType.START, durationSeconds = 1500, taskId = "a", sessionId = "s"),
            now, 4,
        ).state
    }) {
        signIn()
        waitForText("25:00")
        waitForText("Bölüm 3 taslağı")
        screenshot("timer-bar")
        ui.onNodeWithContentDescription("Duraklat").performClick()
        waitForText("Odak · Duraklatıldı")
        ui.onNodeWithText("Bölüm 3 taslağı").performClick()
        waitForText("Dağıldım")
    }

    @Test
    fun should_end_the_focus_when_it_reaches_zero() = appTest({ settings = settings.copy(focusMinutes = 1) }) {
        openFocus()
        click("Odaklan")
        waitForText("Duraklat")
        backend.now += 61_000

        click("Atla")
        waitForText("Kısa mola başlat")
        assertEquals(60, backend.sessions.single().focusedSeconds)
    }
}
