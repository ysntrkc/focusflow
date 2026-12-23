package dev.ysntrkc.focusflow.ui

import dev.ysntrkc.focusflow.ui.i18n.AppLocale
import dev.ysntrkc.focusflow.ui.theme.ThemeChoice
import kotlinx.coroutines.flow.StateFlow

/** What the phone's own settings allow; absent on the JVM, where only tests run. */
interface PhoneAccess {
    /** The user refused notifications or turned them off. */
    val notificationsOff: StateFlow<Boolean>

    fun openNotificationSettings()
}

/** Choices kept on this device only, as on the web (design §2.4 and §6.7). */
interface AppPreferences {
    val theme: StateFlow<ThemeChoice>
    val locale: StateFlow<AppLocale>

    fun setTheme(choice: ThemeChoice)

    fun setLocale(locale: AppLocale)
}
