package dev.ysntrkc.focusflow.android

import android.content.Context
import androidx.core.content.edit
import dev.ysntrkc.focusflow.ui.AppPreferences
import dev.ysntrkc.focusflow.ui.i18n.AppLocale
import dev.ysntrkc.focusflow.ui.theme.ThemeChoice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** SharedPreferences rather than DataStore: the first frame needs the theme synchronously. */
class DevicePreferences(context: Context) : AppPreferences {
    private val store = context.getSharedPreferences("focusflow_device", Context.MODE_PRIVATE)

    private val _theme = MutableStateFlow(read(THEME, ThemeChoice.SYSTEM))
    override val theme: StateFlow<ThemeChoice> = _theme

    private val _locale = MutableStateFlow(read(LOCALE, AppLocale.TR))
    override val locale: StateFlow<AppLocale> = _locale

    override fun setTheme(choice: ThemeChoice) {
        store.edit { putString(THEME, choice.name) }
        _theme.value = choice
    }

    override fun setLocale(locale: AppLocale) {
        store.edit { putString(LOCALE, locale.name) }
        _locale.value = locale
    }

    private inline fun <reified T : Enum<T>> read(key: String, default: T): T =
        enumValues<T>().find { it.name == store.getString(key, null) } ?: default

    private companion object {
        const val THEME = "theme"
        const val LOCALE = "locale"
    }
}
