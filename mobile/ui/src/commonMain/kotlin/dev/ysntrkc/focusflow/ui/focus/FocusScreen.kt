package dev.ysntrkc.focusflow.ui.focus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ysntrkc.focusflow.api.generated.TaskResponse
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.app.TimerController
import dev.ysntrkc.focusflow.app.UserSession
import dev.ysntrkc.focusflow.timer.isActive
import dev.ysntrkc.focusflow.timer.isFlow
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.i18n.formatClock
import dev.ysntrkc.focusflow.ui.kit.CardShape
import dev.ysntrkc.focusflow.ui.kit.ControlShape
import dev.ysntrkc.focusflow.ui.kit.FocusCard
import dev.ysntrkc.focusflow.ui.kit.GhostButton
import dev.ysntrkc.focusflow.ui.kit.Icons
import dev.ysntrkc.focusflow.ui.kit.MutedText
import dev.ysntrkc.focusflow.ui.kit.PrimaryButton
import dev.ysntrkc.focusflow.ui.kit.ResumeNote
import dev.ysntrkc.focusflow.ui.kit.SecondaryButton
import dev.ysntrkc.focusflow.ui.kit.TaskPickerSheet
import dev.ysntrkc.focusflow.ui.kit.fieldColors
import dev.ysntrkc.focusflow.ui.shell.ScreenHeader
import dev.ysntrkc.focusflow.ui.theme.Focus

private val PRESETS = listOf(25, 50, 90)

/** A preset choice that stands for flow, beside the lengths in minutes. */
private const val FLOW = 0

@Composable
fun FocusScreen(session: UserSession, onSettings: () -> Unit) {
    val strings = LocalStrings.current
    val timer = session.timer
    val snapshot by timer.snapshot.collectAsState()
    val pending by timer.pending.collectAsState()
    val settings by session.settings.collectAsState()
    val allTasks by session.tasks.collectAsState()
    val planned by session.plannedToday.collectAsState()
    val focusMinutes = settings?.focusMinutes ?: UserSession.DEFAULT_FOCUS_MINUTES
    val tasks = remember(allTasks, planned) { focusableTasks(allTasks.orEmpty(), planned.orEmpty()) }

    var taskId by rememberSaveable { mutableStateOf<String?>(null) }
    // Null follows the task's or the settings' length.
    var minutes by rememberSaveable { mutableStateOf<Int?>(null) }
    var intent by rememberSaveable { mutableStateOf("") }
    var skippedBreak by rememberSaveable { mutableStateOf<Long?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
        ScreenHeader(strings.phaseFocus, onSettings)
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(16.dp)) {
            val current = snapshot
            when {
                current == null -> MutedText(strings.loading)
                current.isActive -> {
                    val task = allTasks?.find { it.id == current.taskId }
                    ActiveTimer(timer, current, task, tasks, pending, focusMinutes)
                    if (current.phase == TimerPhase.FOCUS) ResumeNote(task?.resumeNote, task?.returnLink)
                }
                current.suggestedNextPhase != TimerPhase.FOCUS && skippedBreak != current.version -> {
                    val seconds = current.suggestedBreakSeconds ?: (60 * when (current.suggestedNextPhase) {
                        TimerPhase.LONG_BREAK -> settings?.longBreakMinutes ?: 15
                        else -> settings?.shortBreakMinutes ?: 5
                    })
                    BreakOffer(current.suggestedNextPhase, seconds, pending, { timer.startBreak(current.suggestedNextPhase, seconds) }) {
                        skippedBreak = current.version
                    }
                }
                else -> {
                    val task = tasks.find { it.id == taskId }
                    val length = minutes ?: task?.focusMinutes ?: focusMinutes
                    StartFocus(
                        lengths = (PRESETS + focusMinutes + listOfNotNull(task?.focusMinutes)).distinct().sorted(),
                        length = length,
                        onLength = { minutes = it },
                        task = task,
                        tasks = tasks,
                        onTask = {
                            taskId = it
                            minutes = null
                        },
                        intent = intent,
                        onIntent = { intent = it },
                        enabled = !pending,
                        onStart = {
                            timer.startFocus(length.takeIf { it != FLOW }, task?.id, intent)
                            intent = ""
                        },
                    )
                    ResumeNote(task?.resumeNote, task?.returnLink)
                }
            }
        }
    }
}

/** Open tasks with today's first, for the picker. */
private fun focusableTasks(tasks: List<TaskResponse>, planned: List<String>): List<TaskResponse> {
    val order = planned.withIndex().associate { it.value to it.index }
    return tasks.filter { it.status != TaskStatus.DONE && it.status != TaskStatus.DROPPED }.sortedBy { order[it.id] ?: Int.MAX_VALUE }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartFocus(
    lengths: List<Int>,
    length: Int,
    onLength: (Int) -> Unit,
    task: TaskResponse?,
    tasks: List<TaskResponse>,
    onTask: (String?) -> Unit,
    intent: String,
    onIntent: (String) -> Unit,
    enabled: Boolean,
    onStart: () -> Unit,
) {
    val strings = LocalStrings.current
    FocusCard {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            ClockText(length * 60L, Focus.colors.ink, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.focusLength, style = MaterialTheme.typography.titleSmall)
                FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    for (minutes in lengths) Choice(strings.minutesShort(minutes.toLong()), length == minutes) { onLength(minutes) }
                    Choice(strings.phaseFlow, length == FLOW) { onLength(FLOW) }
                }
            }
            TaskField(task?.title, tasks, task?.id, strings.noTask, enabled, onTask)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.intent, style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    intent,
                    onIntent,
                    Modifier.fillMaxWidth(),
                    placeholder = { MutedText(strings.intentPlaceholder) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    maxLines = 3,
                    shape = ControlShape,
                    colors = fieldColors(),
                )
            }
            PrimaryButton(strings.startFocus, onStart, Modifier.fillMaxWidth(), enabled)
        }
    }
}

@Composable
private fun BreakOffer(phase: TimerPhase, seconds: Int, pending: Boolean, onStart: () -> Unit, onSkip: () -> Unit) {
    val strings = LocalStrings.current
    FocusCard {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            Text(strings.phaseName(phase), color = Focus.colors.inkSoft, style = MaterialTheme.typography.titleMedium)
            ClockText(seconds.toLong(), Focus.colors.sage)
            MutedText(strings.breakOffer)
            val start = if (phase == TimerPhase.LONG_BREAK) strings.startLongBreak else strings.startShortBreak
            PrimaryButton(start, onStart, Modifier.fillMaxWidth(), !pending)
            GhostButton(strings.skipBreak, onSkip, enabled = !pending)
        }
    }
}

@Composable
private fun ActiveTimer(
    timer: TimerController,
    snapshot: TimerSnapshot,
    task: TaskResponse?,
    tasks: List<TaskResponse>,
    pending: Boolean,
    lapMinutes: Int,
) {
    val strings = LocalStrings.current
    val tone = toneOf(snapshot)
    val isFocus = snapshot.phase == TimerPhase.FOCUS
    val face by clockFace(timer, snapshot, lapMinutes)
    val distractions by timer.distractions.collectAsState()
    var discarding by remember { mutableStateOf<TimerSnapshot?>(null) }

    FocusCard(background = washOf(tone)) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
            Box(Modifier.padding(top = 8.dp).size(256.dp), Alignment.Center) {
                ProgressRing(face.progress, tone)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(strings.timerLabel(snapshot), color = Focus.colors.inkSoft, style = MaterialTheme.typography.titleSmall)
                    ClockText(face.seconds, tone)
                }
            }
            snapshot.intent?.ifBlank { null }?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            if (isFocus) TaskField(task?.title, tasks, snapshot.taskId, strings.freeFocus, !pending) { timer.switchTask(it) }

            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                if (snapshot.status == TimerStatus.RUNNING) {
                    PrimaryButton(strings.pause, timer::pause, Modifier.weight(1f), !pending)
                } else {
                    PrimaryButton(strings.resume, timer::resume, Modifier.weight(1f), !pending)
                }
                if (isFocus) SecondaryButton(strings.finish, timer::finish, Modifier.weight(1f), !pending)
                if (!isFocus) SecondaryButton(strings.skipBreak, timer::skipBreak, Modifier.weight(1f), !pending)
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                if (!snapshot.isFlow) SecondaryButton(strings.plusFive, timer::extend, Modifier.weight(1f), !pending)
                if (isFocus) SecondaryButton(strings.distracted(distractions), timer::addDistraction, Modifier.weight(1f))
            }
            if (isFocus) GhostButton(strings.cancel, { discarding = snapshot }, enabled = !pending)
        }
    }

    discarding?.let { confirmed ->
        AlertDialog(
            onDismissRequest = { discarding = null },
            title = { Text(strings.discardTitle, style = MaterialTheme.typography.titleLarge) },
            text = { Text(strings.discardBody, style = MaterialTheme.typography.bodyLarge) },
            confirmButton = {
                GhostButton(
                    strings.discardConfirm,
                    {
                        discarding = null
                        timer.discard(confirmed)
                    },
                    color = Focus.colors.danger,
                )
            },
            dismissButton = { GhostButton(strings.resume, { discarding = null }) },
            containerColor = Focus.colors.surface,
        )
    }
}

@Composable
private fun ClockText(seconds: Long, color: Color, modifier: Modifier = Modifier) {
    val text = formatClock(seconds)
    // Flow passes 100 minutes; one more digit still fits the ring.
    val size = if (text.length > 5) 56.sp else 68.sp
    Text(text, modifier, color, style = MaterialTheme.typography.displayLarge.copy(fontSize = size), maxLines = 1)
}

/** Fills clockwise from the top; a break has no share to show and keeps an empty track. */
@Composable
private fun ProgressRing(progress: Float?, tone: Color) {
    val track = Focus.colors.line
    Canvas(Modifier.fillMaxSize().padding(4.dp)) {
        val stroke = Stroke(8.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(track, style = stroke)
        if (progress != null && progress > 0f) drawArc(tone, -90f, 360f * progress.coerceAtMost(1f), useCenter = false, style = stroke)
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 44.dp).clip(ControlShape)
            .background(if (selected) Focus.colors.hemaSoft else Focus.colors.surface)
            .border(1.dp, if (selected) Focus.colors.hema else Focus.colors.line, ControlShape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 14.dp),
        Alignment.Center,
    ) {
        Text(label, color = if (selected) Focus.colors.hema else Focus.colors.ink, style = MaterialTheme.typography.labelLarge)
    }
}

/** Shows the task and opens the picker. */
@Composable
private fun TaskField(
    title: String?,
    tasks: List<TaskResponse>,
    selectedId: String?,
    noTaskLabel: String,
    enabled: Boolean,
    onPick: (String?) -> Unit,
) {
    val strings = LocalStrings.current
    var picking by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.task, style = MaterialTheme.typography.titleSmall)
        Row(
            Modifier.fillMaxWidth().clip(CardShape).background(Focus.colors.surface).border(1.dp, Focus.colors.line, CardShape)
                .clickable(enabled, onClickLabel = strings.pickTask, role = Role.DropdownList) { picking = true }
                .heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title ?: noTaskLabel, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Icon(Icons.ChevronDown, null, Modifier.padding(start = 8.dp).size(18.dp), Focus.colors.inkSoft)
        }
    }
    if (picking) TaskPickerSheet(tasks, selectedId, noTaskLabel, { if (it != selectedId) onPick(it) }, { picking = false })
}
