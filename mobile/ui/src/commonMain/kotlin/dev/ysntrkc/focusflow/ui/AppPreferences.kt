package dev.ysntrkc.focusflow.ui

import dev.ysntrkc.focusflow.ui.i18n.AppLocale
import dev.ysntrkc.focusflow.ui.theme.ThemeChoice
import kotlinx.coroutines.flow.StateFlow

/** What the phone's own settings allow; absent on the JVM, where only tests run. */
interface PhoneAccess {
    /** The user refused notifications or turned them off. */
    val notificationsOff: StateFlow<Boolean>

    fun openNotificationSettings()

    /** Whether the vendor's battery manager may stop the timer; null on phones that leave it alone. */
    val background: StateFlow<BackgroundAccess?>

    /** The guide to those settings opens by itself once. */
    val guideDue: StateFlow<Boolean>

    fun openBatterySettings()

    fun openAutostartSettings()

    fun closeGuide()

    /** Whether timers from other devices show here; null when the server sends no phone messages. */
    val otherDevices: StateFlow<Boolean?>

    fun setOtherDevices(on: Boolean)
}

/** @property unrestricted the battery saver leaves the app alone. */
data class BackgroundAccess(val unrestricted: Boolean, val hasAutostart: Boolean)

/** Choices kept on this device only, as on the web (design §2.4 and §6.7). */
interface AppPreferences {
    val theme: StateFlow<ThemeChoice>
    val locale: StateFlow<AppLocale>

    fun setTheme(choice: ThemeChoice)

    fun setLocale(locale: AppLocale)
}
