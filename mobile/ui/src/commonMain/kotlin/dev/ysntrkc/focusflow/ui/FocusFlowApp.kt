package dev.ysntrkc.focusflow.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.ysntrkc.focusflow.app.AppGraph
import dev.ysntrkc.focusflow.app.AppState
import dev.ysntrkc.focusflow.app.UpdateCheck
import dev.ysntrkc.focusflow.ui.auth.SignInScreen
import dev.ysntrkc.focusflow.ui.auth.WaitingForNetworkScreen
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.i18n.stringsFor
import dev.ysntrkc.focusflow.ui.shell.AppShell
import dev.ysntrkc.focusflow.ui.theme.Focus
import dev.ysntrkc.focusflow.ui.theme.FocusTheme
import dev.ysntrkc.focusflow.ui.theme.isDark

/** The whole app: theme and language around the sign-in form or the signed-in shell. */
@Composable
fun FocusFlowApp(graph: AppGraph, preferences: AppPreferences, versionName: String, phone: PhoneAccess? = null, updates: UpdateCheck? = null) {
    val theme by preferences.theme.collectAsState()
    val locale by preferences.locale.collectAsState()
    val state by graph.state.collectAsState()

    CompositionLocalProvider(LocalStrings provides stringsFor(locale)) {
        FocusTheme(theme.isDark()) {
            Surface(Modifier.fillMaxSize(), color = Focus.colors.ground, contentColor = Focus.colors.ink) {
                when (val current = state) {
                    AppState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                    AppState.SignedOut -> SignInScreen(locale, preferences::setLocale, graph::signIn)
                    AppState.WaitingForNetwork -> WaitingForNetworkScreen()
                    is AppState.SignedIn -> key(current.session) {
                        AppShell(current.session, preferences, versionName, phone, updates, graph::signOut)
                    }
                }
            }
        }
    }
}
