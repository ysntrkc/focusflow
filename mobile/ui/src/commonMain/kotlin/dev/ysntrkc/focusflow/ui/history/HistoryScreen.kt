package dev.ysntrkc.focusflow.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.app.UserSession
import dev.ysntrkc.focusflow.app.historyDays
import dev.ysntrkc.focusflow.app.shownSeconds
import dev.ysntrkc.focusflow.app.taskIds
import dev.ysntrkc.focusflow.data.Mirror
import dev.ysntrkc.focusflow.timer.parseInstant
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.i18n.duration
import dev.ysntrkc.focusflow.ui.i18n.longDate
import dev.ysntrkc.focusflow.ui.kit.FocusCard
import dev.ysntrkc.focusflow.ui.kit.GhostButton
import dev.ysntrkc.focusflow.ui.kit.MutedText
import dev.ysntrkc.focusflow.ui.kit.OpenLink
import dev.ysntrkc.focusflow.ui.kit.Refreshable
import dev.ysntrkc.focusflow.ui.kit.SecondaryButton
import dev.ysntrkc.focusflow.ui.kit.SectionTitle
import dev.ysntrkc.focusflow.ui.kit.WeeklyGoal
import dev.ysntrkc.focusflow.ui.kit.webLink
import dev.ysntrkc.focusflow.ui.session.EditSessionSheet
import dev.ysntrkc.focusflow.ui.session.cutoff
import dev.ysntrkc.focusflow.ui.shell.ScreenHeader
import dev.ysntrkc.focusflow.ui.theme.Focus
import dev.ysntrkc.focusflow.util.localTime

/** Past sessions by day. Tapping one opens its notes. */
@Composable
fun HistoryScreen(app: UserSession, onSettings: () -> Unit) {
    val strings = LocalStrings.current
    val sessions by app.sessions.collectAsState()
    val tasks by app.tasks.collectAsState()
    val timeZone by app.timeZone.collectAsState()
    val today by app.today.collectAsState()
    val days = remember(sessions, timeZone) { sessions?.let { historyDays(it, timeZone) } }
    val titles = remember(tasks) { tasks.orEmpty().associate { it.id to it.title } }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<SessionResponse?>(null) }

    Refreshable(app) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "header") {
                ScreenHeader(strings.navHistory, onSettings)
                Column(Modifier.padding(horizontal = 16.dp).padding(top = 16.dp)) { WeeklyGoal(app, today) }
            }
            if (days == null) item(key = "loading") { MutedText(strings.loading, Modifier.padding(16.dp)) }
            if (days?.isEmpty() == true) item(key = "empty") { Empty() }
            items(days.orEmpty(), key = { it.date }) { day ->
                Column(Modifier.padding(horizontal = 16.dp).padding(top = 24.dp), Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        SectionTitle(if (day.date == today) strings.navToday else strings.longDate(day.date))
                        MutedText(strings.total(strings.duration(day.focusedSeconds)))
                    }
                    FocusCard(padding = 0.dp) {
                        day.sessions.forEachIndexed { index, session ->
                            if (index > 0) HorizontalDivider(color = Focus.colors.line)
                            SessionRow(
                                session,
                                session.taskIds.joinToString(" · ") { id ->
                                    if (id == null) strings.freeFocus else titles[id] ?: strings.deletedTask
                                },
                                timeZone,
                                onEdit = { editingId = session.id },
                                onKeep = { app.sessionEdits.keep(session) },
                                onDelete = { deleting = session },
                            )
                        }
                    }
                }
            }
        }
    }

    editingId?.let { id ->
        val record = sessions?.find { it.id == id }
        if (record != null) {
            EditSessionSheet(app, record, { editingId = null }) {
                editingId = null
                deleting = record
            }
        } else if (sessions != null) {
            // Trimmed away or deleted on another device.
            LaunchedEffect(id) { editingId = null }
        }
    }
    deleting?.let { session ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(strings.deleteSessionTitle, style = MaterialTheme.typography.titleLarge) },
            text = { Text(strings.deleteSessionBody, style = MaterialTheme.typography.bodyLarge) },
            confirmButton = {
                GhostButton(
                    strings.delete,
                    {
                        deleting = null
                        app.sessionEdits.delete(session)
                    },
                    color = Focus.colors.danger,
                )
            },
            dismissButton = { GhostButton(strings.cancel, { deleting = null }) },
            containerColor = Focus.colors.surface,
        )
    }
}

@Composable
private fun Empty() {
    val strings = LocalStrings.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Text(strings.historyEmpty(Mirror.SESSION_DAYS), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        MutedText(strings.historyEmptyHint, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SessionRow(
    session: SessionResponse,
    title: String,
    timeZone: String,
    onEdit: () -> Unit,
    onKeep: () -> Unit,
    onDelete: () -> Unit,
) {
    val strings = LocalStrings.current
    Column(
        Modifier.fillMaxWidth().background(if (session.overlaps) Focus.colors.surfaceSunken else Focus.colors.surface)
            .clickable(onClickLabel = strings.editSessionTitle, role = Role.Button, onClick = onEdit)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            MutedText("${localTime(parseInstant(session.startedAt), timeZone)}–${localTime(parseInstant(session.endedAt), timeZone)}")
            Text(strings.duration(maxOf(60, session.shownSeconds)), style = MaterialTheme.typography.titleSmall)
        }
        Text(title, style = MaterialTheme.typography.titleMedium)
        val details = listOfNotNull(
            strings.phaseFlow.takeIf { session.mode == TimerMode.FLOW },
            strings.endedEarly.takeIf { session.outcome == SessionOutcome.INTERRUPTED },
            session.rating?.let(strings::rating),
            session.distractions?.takeIf { it > 0 }?.let(strings::distractionCount),
        )
        if (details.isNotEmpty()) MutedText(details.joinToString(" · "))
        (session.resumeNote ?: session.intent)?.ifBlank { null }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        // Trimming is in the sheet.
        strings.cutoff(session, timeZone)?.let { Text(it, color = Focus.colors.dab, style = MaterialTheme.typography.bodyMedium) }
        webLink(session.returnLink)?.let { OpenLink(it) }
        if (session.overlaps) {
            Text(strings.overlapping, color = Focus.colors.dab, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                SecondaryButton(strings.keepSession, onKeep, Modifier.weight(1f))
                SecondaryButton(strings.delete, onDelete, Modifier.weight(1f), color = Focus.colors.danger)
            }
        }
    }
}
