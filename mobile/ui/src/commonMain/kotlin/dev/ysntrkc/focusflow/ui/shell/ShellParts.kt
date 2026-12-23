package dev.ysntrkc.focusflow.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.ysntrkc.focusflow.app.SyncStatus
import dev.ysntrkc.focusflow.app.UpdateCheck
import dev.ysntrkc.focusflow.timer.FailedOfflineSync
import dev.ysntrkc.focusflow.timer.OfflineTimer
import dev.ysntrkc.focusflow.timer.parseInstant
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.kit.ControlShape
import dev.ysntrkc.focusflow.ui.kit.FocusCard
import dev.ysntrkc.focusflow.ui.kit.GhostButton
import dev.ysntrkc.focusflow.ui.kit.IconAction
import dev.ysntrkc.focusflow.ui.kit.Icons
import dev.ysntrkc.focusflow.ui.kit.MutedText
import dev.ysntrkc.focusflow.ui.kit.PageTitle
import dev.ysntrkc.focusflow.ui.theme.Focus
import dev.ysntrkc.focusflow.util.localTime

@Composable
fun ScreenHeader(title: String, onSettings: () -> Unit, modifier: Modifier = Modifier, meta: String? = null) {
    Row(modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f).padding(top = 6.dp)) {
            PageTitle(title)
            meta?.let { MutedText(it, Modifier.padding(top = 2.dp)) }
        }
        IconAction(Icons.Settings, LocalStrings.current.navSettings, onSettings)
    }
}

@Composable
fun BottomBar(selected: Tab?, onSelect: (Tab) -> Unit, onCapture: () -> Unit) {
    val strings = LocalStrings.current
    Column(Modifier.background(Focus.colors.surface).navigationBarsPadding()) {
        HorizontalDivider(color = Focus.colors.line)
        Row(Modifier.fillMaxWidth().padding(4.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            BarItem(Icons.Sun, strings.navToday, selected == Tab.TODAY) { onSelect(Tab.TODAY) }
            BarItem(Icons.Clock, strings.navFocus, selected == Tab.FOCUS) { onSelect(Tab.FOCUS) }
            BarItem(Icons.History, strings.navHistory, selected == Tab.HISTORY) { onSelect(Tab.HISTORY) }
            Box(Modifier.weight(1f), Alignment.Center) {
                IconButton(onCapture, Modifier.clip(ControlShape).background(Focus.colors.hema).size(48.dp)) {
                    Icon(Icons.Plus, strings.captureTitle, Modifier.size(22.dp), Focus.colors.hemaInk)
                }
            }
        }
    }
}

@Composable
private fun RowScope.BarItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val color = if (selected) Focus.colors.hema else Focus.colors.inkSoft
    Column(
        Modifier.weight(1f).clip(ControlShape).selectable(selected, role = Role.Tab, onClick = onClick).heightIn(min = 56.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(22.dp), color)
        Text(label, Modifier.padding(top = 2.dp), color, style = MaterialTheme.typography.labelMedium)
    }
}

/** A newer version to download; closing it lasts until the next version, and Ayarlar keeps the offer. */
@Composable
fun UpdateBanner(updates: UpdateCheck) {
    val strings = LocalStrings.current
    val uris = LocalUriHandler.current
    val update = updates.available.collectAsState().value ?: return
    val dismissed by updates.dismissedVersion.collectAsState()
    if (update.version == dismissed) return
    Row(Modifier.fillMaxWidth().background(Focus.colors.hemaSoft).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(strings.updateReady(update.version), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        GhostButton(strings.download, { runCatching { uris.openUri(update.downloadUrl) } }, color = Focus.colors.hema)
        IconAction(Icons.Close, strings.close, updates::dismiss)
    }
}

/** What the user should know about sending and receiving, above every page. */
@Composable
fun StatusBanners(
    sync: SyncStatus,
    pendingCaptures: Int,
    failed: List<FailedOfflineSync>,
    timeZone: String,
    onRetry: () -> Unit,
    onDismissFailed: (String) -> Unit,
) {
    val strings = LocalStrings.current
    if (sync == SyncStatus.OFFLINE || sync == SyncStatus.FAILED) {
        Row(
            Modifier.fillMaxWidth().background(Focus.colors.surfaceSunken).padding(start = 16.dp, end = 4.dp),
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            Icon(Icons.Offline, null, Modifier.size(16.dp), Focus.colors.inkSoft)
            val state = if (sync == SyncStatus.OFFLINE) strings.offline else strings.syncFailed
            val captures = if (pendingCaptures > 0) " · ${strings.capturesWaiting(pendingCaptures)}" else ""
            MutedText(state + captures, Modifier.weight(1f))
            GhostButton(strings.retry, onRetry, color = Focus.colors.hema)
        }
    }
    for (sync in failed) {
        val ranges = OfflineTimer.failedSessionRanges(sync.payload).joinToString(", ") {
            "${localTime(parseInstant(it.startedAt), timeZone)}–${localTime(parseInstant(it.endedAt), timeZone)}"
        }
        FocusCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), padding = 12.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(strings.offlineFailed, color = Focus.colors.danger, style = MaterialTheme.typography.titleSmall)
                    if (ranges.isNotEmpty()) MutedText(ranges)
                }
                IconAction(Icons.Close, strings.close, { onDismissFailed(sync.syncId) })
            }
        }
    }
}
