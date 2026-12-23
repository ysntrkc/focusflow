package dev.ysntrkc.focusflow.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.ysntrkc.focusflow.app.Notice
import dev.ysntrkc.focusflow.app.UpdateCheck
import dev.ysntrkc.focusflow.app.UserSession
import dev.ysntrkc.focusflow.ui.AppPreferences
import dev.ysntrkc.focusflow.ui.PhoneAccess
import dev.ysntrkc.focusflow.ui.capture.CaptureDialog
import dev.ysntrkc.focusflow.ui.focus.FocusScreen
import dev.ysntrkc.focusflow.ui.focus.TimerBar
import dev.ysntrkc.focusflow.ui.history.HistoryScreen
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.i18n.Strings
import dev.ysntrkc.focusflow.ui.session.FinishedFocusSheet
import dev.ysntrkc.focusflow.ui.settings.BackgroundGuide
import dev.ysntrkc.focusflow.ui.settings.SettingsScreen
import dev.ysntrkc.focusflow.ui.theme.Focus
import dev.ysntrkc.focusflow.ui.today.TodayScreen
import kotlinx.coroutines.launch

/** The three pages of the bottom bar; Settings opens from their headers. */
enum class Tab(val route: String) { TODAY("today"), FOCUS("focus"), HISTORY("history") }

private const val SETTINGS = "settings"

@Composable
fun AppShell(
    session: UserSession,
    preferences: AppPreferences,
    versionName: String,
    phone: PhoneAccess?,
    updates: UpdateCheck?,
    signOut: suspend () -> Unit,
) {
    val strings by rememberUpdatedState(LocalStrings.current)
    val scope = rememberCoroutineScope()
    val navigation = rememberNavController()
    val route = navigation.currentBackStackEntryAsState().value?.destination?.route
    val snackbar = remember { SnackbarHostState() }
    var capturing by rememberSaveable { mutableStateOf(false) }
    val sync by session.syncStatus.collectAsState()
    val waiting by session.pendingCaptures.collectAsState()
    val failed by session.failedSyncs.collectAsState()
    val timeZone by session.timeZone.collectAsState()
    val theme by preferences.theme.collectAsState()
    val locale by preferences.locale.collectAsState()

    LaunchedEffect(session) {
        session.notices.collect { notice -> launch { snackbar.showSnackbar(noticeText(notice, strings)) } }
    }

    Scaffold(
        containerColor = Focus.colors.ground,
        contentColor = Focus.colors.ink,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Column {
                if (route != Tab.FOCUS.route) TimerBar(session) { navigation.openTab(Tab.FOCUS) }
                BottomBar(
                    selected = Tab.entries.find { it.route == route },
                    onSelect = { navigation.openTab(it) },
                    onCapture = { capturing = true },
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(), Alignment.TopCenter) {
            // A readable width on tablets and in landscape.
            Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                updates?.let { UpdateBanner(it) }
                StatusBanners(sync, waiting, failed, timeZone, session::refresh, session::dismissFailedSync)
                NavHost(navigation, startDestination = Tab.TODAY.route, Modifier.weight(1f)) {
                    composable(Tab.TODAY.route) { TodayScreen(session, { navigation.openSettings() }, { navigation.openTab(Tab.FOCUS) }) }
                    composable(Tab.FOCUS.route) { FocusScreen(session, { navigation.openSettings() }) }
                    composable(Tab.HISTORY.route) { HistoryScreen(session, { navigation.openSettings() }) }
                    composable(SETTINGS) {
                        SettingsScreen(
                            user = session.user,
                            theme = theme,
                            locale = locale,
                            versionName = versionName,
                            phone = phone,
                            updates = updates,
                            onTheme = preferences::setTheme,
                            onLocale = preferences::setLocale,
                            onBack = { navigation.popBackStack() },
                            hasUnsentWork = session::hasUnsentWork,
                            onSignOut = { scope.launch { signOut() } },
                        )
                    }
                }
            }
        }
    }

    phone?.let { BackgroundGuide(it) }

    // A line being typed is not interrupted; the sheet waits for the dialog to close.
    if (!capturing) FinishedFocusSheet(session) { navigation.openTab(Tab.FOCUS) }
    if (capturing) CaptureDialog({ capturing = false }) { title -> scope.launch { session.capture(title) } }
}

private fun NavHostController.openTab(tab: Tab) {
    // Settings sits on top of a tab; leaving it by the bar must not bring it back with that tab.
    if (currentDestination?.route == SETTINGS) popBackStack()
    navigate(tab.route) {
        popUpTo(Tab.TODAY.route) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private fun NavHostController.openSettings() = navigate(SETTINGS) { launchSingleTop = true }

internal fun noticeText(notice: Notice, strings: Strings): String = when (notice) {
    Notice.CaptureAdded -> strings.captureAdded
    Notice.CaptureQueued -> strings.captureQueued
    Notice.Conflict -> strings.conflict
    Notice.NeedsNetwork -> strings.needsNetwork
    Notice.TimerConflict -> strings.timerConflict
    Notice.SegmentLimit -> strings.segmentLimit
    is Notice.FlowNudge -> strings.flowNudge(notice.minutes)
    Notice.OfflineStoredSeparately -> strings.offlineSeparate
    is Notice.Failed -> notice.detail ?: strings.requestFailed
}
