package dev.ysntrkc.focusflow.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.ysntrkc.focusflow.api.Patch
import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.app.FinishedFocus
import dev.ysntrkc.focusflow.app.Notice
import dev.ysntrkc.focusflow.app.UserSession
import dev.ysntrkc.focusflow.timer.isActive
import dev.ysntrkc.focusflow.timer.parseInstantOrNull
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.i18n.Strings
import dev.ysntrkc.focusflow.ui.kit.BottomSheet
import dev.ysntrkc.focusflow.ui.kit.Choice
import dev.ysntrkc.focusflow.ui.kit.ControlShape
import dev.ysntrkc.focusflow.ui.kit.FocusCard
import dev.ysntrkc.focusflow.ui.kit.GhostButton
import dev.ysntrkc.focusflow.ui.kit.IconAction
import dev.ysntrkc.focusflow.ui.kit.Icons
import dev.ysntrkc.focusflow.ui.kit.MutedText
import dev.ysntrkc.focusflow.ui.kit.PrimaryButton
import dev.ysntrkc.focusflow.ui.kit.SecondaryButton
import dev.ysntrkc.focusflow.ui.kit.fieldColors
import dev.ysntrkc.focusflow.ui.shell.noticeText
import dev.ysntrkc.focusflow.ui.theme.Focus
import dev.ysntrkc.focusflow.util.localTime
import kotlinx.coroutines.launch

private const val MAX_DISTRACTIONS = 99

/** "Nerede kaldın?" after a focus ends; [onFocus] opens the timer, where the break is offered. */
@Composable
fun FinishedFocusSheet(app: UserSession, onFocus: () -> Unit) {
    val finished = app.finished.collectAsState().value ?: return
    key(finished.session.id) {
        SessionSheet(
            app,
            finished.session,
            finished,
            onSaved = {
                app.dismissFinishedFocus()
                val timer = app.timer.snapshot.value
                if (timer?.isActive == false && timer.suggestedNextPhase != TimerPhase.FOCUS) onFocus()
            },
            onDismiss = app::dismissFinishedFocus,
            onFocus = onFocus,
        )
    }
}

/** History's edit sheet; [onDelete] asks before deleting. */
@Composable
fun EditSessionSheet(app: UserSession, record: SessionResponse, onDismiss: () -> Unit, onDelete: () -> Unit) {
    SessionSheet(app, record, null, onDismiss, onDismiss, onDelete = onDelete)
}

/**
 * The form both sheets share. Untouched fields follow the server; when the session changes
 * elsewhere under a draft, the user chooses which one stays.
 */
@Composable
private fun SessionSheet(
    app: UserSession,
    record: SessionResponse,
    finished: FinishedFocus?,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
    onFocus: () -> Unit = {},
    onDelete: (() -> Unit)? = null,
) {
    val strings = LocalStrings.current
    val scope = rememberCoroutineScope()
    val draft = rememberSessionDraft(record)
    val tasks by app.tasks.collectAsState()
    val timeZone by app.timeZone.collectAsState()
    val timer by app.timer.snapshot.collectAsState()
    val settings by app.settings.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var trimmed by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Notice?>(null) }

    val task = record.segments.lastOrNull()?.taskId?.let { id -> tasks?.find { it.id == id } }
    val prefill = if (finished == null) Prefill() else Prefill(
        note = task?.resumeNote.takeIf { record.resumeNote == null },
        link = task?.returnLink.takeIf { record.returnLink == null },
        distractions = finished.distractions.takeIf { it > 0 && record.distractions == null },
    )
    // A trim made here changes the version too; the draft moves on to it without a question.
    val changedElsewhere = draft.touched && record.version != draft.base && !busy && !trimmed
    LaunchedEffect(record.version, draft.touched, trimmed) {
        if (record.version != draft.base && (trimmed || !draft.touched)) {
            draft.base = record.version
            trimmed = false
        }
    }

    fun submit(then: () -> Unit) {
        scope.launch {
            busy = true
            failure = app.sessionEdits.save(record.id, if (draft.touched) draft.base else record.version, draft.request(prefill))
            if (failure == null) then() else busy = false
        }
    }

    BottomSheet(if (finished == null) strings.editSessionTitle else strings.finishedTitle, onDismiss) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            val intent = record.intent?.ifBlank { null }
            if (task != null || intent != null) {
                Column {
                    if (task != null) Text(task.title, style = MaterialTheme.typography.titleMedium)
                    if (intent != null) MutedText("${strings.intent}: $intent")
                }
            }
            if (finished?.fiveMinuteStart == true && timer?.isActive == false) {
                val minutes = task?.focusMinutes ?: settings?.focusMinutes ?: UserSession.DEFAULT_FOCUS_MINUTES
                Offer(strings.starterDone(minutes), strings.resume, !busy && !changedElsewhere) {
                    val goOn = {
                        app.timer.startFocus(minutes, record.segments.lastOrNull()?.taskId)
                        app.dismissFinishedFocus()
                        onFocus()
                    }
                    if (draft.touched) submit(goOn) else goOn()
                }
            }
            strings.cutoff(record, timeZone)?.let { text ->
                Offer(text, strings.trim, !busy && !changedElsewhere) {
                    scope.launch {
                        busy = true
                        failure = app.sessionEdits.trim(record)
                        trimmed = failure == null
                        busy = false
                    }
                }
            }
            if (changedElsewhere) {
                Conflict(
                    record,
                    onLoad = {
                        draft.clear()
                        failure = null
                    },
                    onKeep = {
                        draft.base = record.version
                        failure = null
                    },
                )
            }
            Fields(record, draft, prefill, !busy)
            if (onDelete != null) GhostButton(strings.deleteSessionTitle, onDelete, enabled = !busy, color = Focus.colors.danger)
        }
        failure?.takeIf { !changedElsewhere }?.let {
            Text(
                noticeText(it, strings),
                Modifier.padding(horizontal = 20.dp).padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                Focus.colors.danger,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
            GhostButton(if (finished == null) strings.cancel else strings.skip, onDismiss, enabled = !busy)
            PrimaryButton(if (busy) strings.saving else strings.save, { submit(onSaved) }, Modifier.weight(1f), !busy && !changedElsewhere)
        }
    }
}

/** Why the last part may not have been focus, for a session the server or phone ended on its own. */
internal fun Strings.cutoff(session: SessionResponse, timeZone: String): String? {
    if (session.outcome != SessionOutcome.AUTO_COMPLETED) return null
    val time = localTime(parseInstantOrNull(session.attendedUntil) ?: return null, timeZone)
    return if (session.mode == TimerMode.FLOW) flowCutoff(time) else deviceQuiet(time)
}

@Composable
private fun Offer(text: String, action: String, enabled: Boolean, onClick: () -> Unit) {
    FocusCard(background = Focus.colors.surfaceSunken, padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            GhostButton(action, onClick, enabled = enabled, color = Focus.colors.hema)
        }
    }
}

@Composable
private fun Conflict(record: SessionResponse, onLoad: () -> Unit, onKeep: () -> Unit) {
    val strings = LocalStrings.current
    FocusCard(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Focus.colors.surfaceSunken) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.sessionConflict, style = MaterialTheme.typography.titleSmall)
            MutedText(strings.currentNote(record.resumeNote?.ifBlank { null } ?: strings.emptyNote))
            SecondaryButton(strings.loadCurrent, onLoad, Modifier.fillMaxWidth())
            SecondaryButton(strings.keepDraft, onKeep, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Fields(record: SessionResponse, draft: SessionDraft, prefill: Prefill, enabled: Boolean) {
    val strings = LocalStrings.current
    val rating = draft.ratingOf(record)
    val distractions = draft.distractions ?: record.distractions ?: prefill.distractions ?: 0

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.howWasFocus, style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (value in 1..5) {
                // The chosen one can be taken back.
                Choice(
                    "$value",
                    rating == value,
                    { if (enabled) draft.rating = Patch.Value(value.takeIf { it != rating }) },
                    Modifier.weight(1f).semantics { contentDescription = strings.rating(value) },
                )
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(strings.distractionsLabel, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        IconAction(Icons.Minus, strings.fewerDistractions, { draft.distractions = distractions - 1 }, enabled = enabled && distractions > 0)
        Text("$distractions", Modifier.widthIn(min = 32.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        IconAction(Icons.Plus, strings.moreDistractions, { draft.distractions = distractions + 1 }, enabled = enabled && distractions < MAX_DISTRACTIONS)
    }
    OutlinedTextField(
        draft.note ?: record.resumeNote ?: prefill.note ?: "",
        { draft.note = it },
        Modifier.fillMaxWidth(),
        enabled,
        label = { Text(strings.resumeNote) },
        placeholder = { MutedText(strings.resumePlaceholder) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        minLines = 2,
        maxLines = 5,
        shape = ControlShape,
        colors = fieldColors(),
    )
    OutlinedTextField(
        draft.link ?: record.returnLink ?: prefill.link ?: "",
        { draft.link = it },
        Modifier.fillMaxWidth(),
        enabled,
        label = { Text(strings.returnLink) },
        placeholder = { MutedText("https://…") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        singleLine = true,
        shape = ControlShape,
        colors = fieldColors(),
    )
}
