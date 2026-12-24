package dev.ysntrkc.focusflow.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.ui.theme.ThemeChoice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ShellTest {
    @Test
    fun should_show_the_servers_message_when_the_password_is_wrong() = appTest {
        signIn(password = "wrong")

        waitForText("E-posta veya parola hatalı")
        screenshot("sign-in-error")
    }

    @Test
    fun should_open_today_after_sign_in() = appTest {
        signIn()

        waitForText("Geçmiş")
    }

    @Test
    fun should_send_a_quick_capture_to_the_inbox() = appTest {
        signIn()
        waitForText("Geçmiş")
        ui.onNodeWithContentDescription("Gelen kutusuna ekle").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("Danışmana yaz")
        screenshot("capture")
        click("Ekle")

        waitForText("Gelen kutusuna eklendi")
        assertEquals("Danışmana yaz" to TaskStatus.INBOX, backend.tasks.single().let { it.title to it.status })
    }

    @Test
    fun should_queue_a_capture_when_offline() = appTest {
        signIn()
        waitForText("Geçmiş")
        backend.online = false
        ui.onNodeWithContentDescription("Gelen kutusuna ekle").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("Danışmana yaz")
        click("Ekle")

        waitForText("Bağlantı gelince eklenecek")
        assertEquals(0, backend.tasks.size)
    }

    @Test
    fun should_change_language_and_theme_in_settings() = appTest {
        signIn()
        waitForText("Geçmiş")
        ui.onNodeWithContentDescription("Ayarlar").performClick()
        waitForText("Görünüm")
        screenshot("settings")
        click("English")
        waitForText("Appearance")
        click("Dark")

        waitFor("the dark theme is stored") { backend.preferences.theme.value == ThemeChoice.DARK }
        screenshot("settings-dark-en")
    }

    @Test
    fun should_say_in_settings_that_notifications_are_off() {
        val phone = FakePhone(notificationsOff = true)
        appTest(phone = phone) {
            signIn()
            waitForText("Geçmiş")
            ui.onNodeWithContentDescription("Ayarlar").performClick()
            waitForText("Bildirimler kapalı", substring = true)
            screenshot("settings-notifications-off")
            click("Bildirimleri aç")
            waitUntilGone("Bildirimleri aç")
        }
    }

    @Test
    fun should_turn_timers_from_other_devices_off_in_settings() {
        val phone = FakePhone()
        appTest(phone = phone) {
            signIn()
            waitForText("Geçmiş")
            ui.onNodeWithContentDescription("Ayarlar").performClick()
            waitForText("Diğer cihazlardaki sayaç")
            screenshot("settings-other-devices")
            click("Kapalı")
            assertEquals(false, phone.otherDevices.value)
        }
    }

    @Test
    fun should_guide_to_the_battery_settings_once() {
        val phone = FakePhone(background = BackgroundAccess(unrestricted = false, hasAutostart = true))
        appTest(phone = phone) {
            signIn()
            waitForText("Sayaç arka planda durmasın")
            screenshot("background-guide")
            click("Pil kısıtlamasını kaldır")
            waitForText("Pil kısıtlaması yok")
            click("Tamam")
            waitUntilGone("Sayaç arka planda durmasın")

            ui.onNodeWithContentDescription("Ayarlar").performClick()
            waitForText("Otomatik başlatmayı aç")
            screenshot("settings-background")
        }
    }

    @Test
    fun should_leave_settings_when_a_tab_is_picked() = appTest {
        signIn()
        click("Geçmiş")
        ui.onNodeWithContentDescription("Ayarlar").performClick()
        waitForText("Görünüm")
        click("Bugün")
        waitUntilGone("Görünüm")
        click("Geçmiş")
        ui.waitForIdle()
        waitUntilGone("Görünüm")
    }

    @Test
    fun should_ask_before_signing_out() = appTest {
        signIn()
        waitForText("Geçmiş")
        ui.onNodeWithContentDescription("Ayarlar").performClick()
        click("Çıkış yap")
        waitForText("Çıkış yapılsın mı?")
        click("Vazgeç")
        waitUntilGone("Çıkış yapılsın mı?")
        waitForText("deniz@example.com")
    }
}

private class FakePhone(notificationsOff: Boolean = false, background: BackgroundAccess? = null) : PhoneAccess {
    override val notificationsOff = MutableStateFlow(notificationsOff)
    override val background = MutableStateFlow(background)
    override val guideDue = MutableStateFlow(true)
    override val otherDevices = MutableStateFlow<Boolean?>(true)

    override fun setOtherDevices(on: Boolean) {
        otherDevices.value = on
    }

    override fun openNotificationSettings() {
        notificationsOff.value = false
    }

    override fun openBatterySettings() {
        background.value = background.value?.copy(unrestricted = true)
    }

    override fun openAutostartSettings() = Unit

    override fun closeGuide() {
        guideDue.value = false
    }
}
