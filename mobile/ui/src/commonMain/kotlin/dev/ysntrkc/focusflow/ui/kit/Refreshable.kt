package dev.ysntrkc.focusflow.ui.kit

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.ysntrkc.focusflow.app.SyncStatus
import dev.ysntrkc.focusflow.app.UserSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Pull to refresh; syncs the app starts on its own do not show the indicator. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Refreshable(session: UserSession, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    PullToRefreshBox(
        refreshing,
        {
            refreshing = true
            scope.launch {
                session.refresh()
                // Offline, the status does not pass through SYNCING.
                withTimeoutOrNull(START_TIMEOUT_MS) { session.syncStatus.first { it == SyncStatus.SYNCING } }
                session.syncStatus.first { it != SyncStatus.SYNCING }
                refreshing = false
            }
        },
        modifier,
        content = content,
    )
}

private const val START_TIMEOUT_MS = 1_000L
