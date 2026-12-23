package dev.ysntrkc.focusflow.ui.i18n

import androidx.compose.runtime.staticCompositionLocalOf

enum class AppLocale { TR, EN }

/**
 * The interface text (design §6.7): Turkish is the source and the default, and a string missing in
 * one language does not compile. Plain Kotlin rather than Android resources, so the language can
 * change inside the app and the notification and widget code can use the same table. Wording
 * follows `web/src/i18n/areas`.
 */
interface Strings {
    val appName: String get() = "FocusFlow"

    // Common
    val close: String
    val cancel: String
    val save: String
    val retry: String
    val loading: String
    val back: String

    // Navigation
    val navToday: String
    val navFocus: String
    val navHistory: String
    val navSettings: String

    // Sign-in
    val signIn: String
    val signingIn: String
    val email: String
    val password: String
    val showPassword: String
    val hidePassword: String
    val signInFailed: String
    val signInOffline: String
    val inviteHint: String
    fun retryAfterSeconds(seconds: Int): String
    val retryLater: String
    val waitingForNetwork: String
    val waitingForNetworkHint: String

    // Quick capture
    val captureTitle: String
    val capturePlaceholder: String
    val captureAdd: String
    val captureAdded: String
    val captureQueued: String
    fun capturesWaiting(count: Int): String

    // Notices
    val offline: String
    val needsNetwork: String
    val conflict: String
    val requestFailed: String
    val syncFailed: String
    val offlineSeparate: String
    val offlineFailed: String

    // Settings
    val account: String
    val signOut: String
    val signingOut: String
    val signOutTitle: String
    val signOutBody: String
    val signOutUnsentBody: String
    val appearance: String
    val themeSystem: String
    val themeLight: String
    val themeDark: String
    val language: String
    val moreOnWeb: String
    fun version(name: String): String
}

fun stringsFor(locale: AppLocale): Strings = when (locale) {
    AppLocale.TR -> TurkishStrings
    AppLocale.EN -> EnglishStrings
}

val LocalStrings = staticCompositionLocalOf<Strings> { TurkishStrings }
