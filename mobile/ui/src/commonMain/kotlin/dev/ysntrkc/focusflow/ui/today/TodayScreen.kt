package dev.ysntrkc.focusflow.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.ysntrkc.focusflow.api.generated.TaskResponse
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.app.TodayPlan
import dev.ysntrkc.focusflow.app.UserSession
import dev.ysntrkc.focusflow.app.focusedSecondsBetween
import dev.ysntrkc.focusflow.app.todayPlan
import dev.ysntrkc.focusflow.timer.isActive
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.i18n.Strings
import dev.ysntrkc.focusflow.ui.i18n.decimalHours
import dev.ysntrkc.focusflow.ui.i18n.duration
import dev.ysntrkc.focusflow.ui.i18n.longDate
import dev.ysntrkc.focusflow.ui.i18n.shortDate
import dev.ysntrkc.focusflow.ui.kit.AddToTodaySheet
import dev.ysntrkc.focusflow.ui.kit.BottomSheet
import dev.ysntrkc.focusflow.ui.kit.FocusCard
import dev.ysntrkc.focusflow.ui.kit.GhostButton
import dev.ysntrkc.focusflow.ui.kit.IconAction
import dev.ysntrkc.focusflow.ui.kit.Icons
import dev.ysntrkc.focusflow.ui.kit.MutedText
import dev.ysntrkc.focusflow.ui.kit.PrimaryButton
import dev.ysntrkc.focusflow.ui.kit.Refreshable
import dev.ysntrkc.focusflow.ui.kit.ResumeNote
import dev.ysntrkc.focusflow.ui.kit.SecondaryButton
import dev.ysntrkc.focusflow.ui.kit.SectionTitle
import dev.ysntrkc.focusflow.ui.kit.SheetAction
import dev.ysntrkc.focusflow.ui.shell.ScreenHeader
import dev.ysntrkc.focusflow.ui.theme.Focus
import dev.ysntrkc.focusflow.util.shiftDate
import dev.ysntrkc.focusflow.util.startOfDayMs
import dev.ysntrkc.focusflow.util.weekStart

private const val FIVE_MINUTES = 5

@Composable
fun TodayScreen(session: UserSession, onSettings: () -> Unit, onFocus: () -> Unit) {
    val strings = LocalStrings.current
    val today by session.today.collectAsState()
    val planned by session.plannedToday.collectAsState()
    val tasks by session.tasks.collectAsState()
    val snapshot by session.timer.snapshot.collectAsState()
    val pending by session.timer.pending.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var following by remember { mutableStateOf<TaskResponse?>(null) }
    val plan = remember(planned, tasks, today) { planned?.let { todayPlan(it, tasks.orEmpty(), today) } }
    val timerActive = snapshot?.isActive == true

    fun focusOn(task: TaskResponse, minutes: Int) {
        session.timer.startFocus(minutes, task.id)
        onFocus()
    }

    Refreshable(session) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
            val count = plan?.planned?.size ?: 0
            ScreenHeader(strings.navToday, onSettings, meta = strings.longDate(today) + if (count > 0) " · ${strings.taskCount(count)}" else "")
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(20.dp)) {
                WeeklyGoal(session, today)
                if (plan == null) {
                    MutedText(strings.loading)
                    return@Column
                }
                plan.next?.let { task ->
                    NextTask(
                        task,
                        timerActive,
                        enabled = snapshot != null && !pending,
                        onFocus = {
                            if (timerActive) onFocus() else focusOn(task, task.focusMinutes ?: session.settings.value?.focusMinutes ?: UserSession.DEFAULT_FOCUS_MINUTES)
                        },
                        onFiveMinutes = { focusOn(task, FIVE_MINUTES) },
                        onDone = { session.dayTasks.setStatus(task.id, TaskStatus.DONE) },
                        onRemove = { session.dayTasks.removeFromToday(task.id) },
                    )
                }
                if (plan.next == null) NothingNext(plan, onPick = { picking = true })
                if (plan.followUps.isNotEmpty()) FollowUps(plan.followUps) { following = it }
                if (plan.planned.isNotEmpty()) {
                    RestOfToday(session, plan, canStart = !timerActive && !pending, onPick = { picking = true }) { focusOn(it, FIVE_MINUTES) }
                }
            }
        }
    }

    if (picking) {
        val open = tasks.orEmpty().filter { it.id !in planned.orEmpty() && it.status in PICKABLE }.sortedBy { PICKABLE.indexOf(it.status) }
        AddToTodaySheet(open, session.dayTasks::addToToday) { picking = false }
    }
    following?.let { task ->
        fun choose(action: () -> Unit): () -> Unit = {
            action()
            following = null
        }
        BottomSheet(task.title, { following = null }) {
            SheetAction(strings.moveToTodo, choose { session.dayTasks.setStatus(task.id, TaskStatus.TODO) })
            for ((label, days) in listOf(strings.askTomorrow to 1, strings.askInThreeDays to 3, strings.askInAWeek to 7)) {
                SheetAction(label, choose { session.dayTasks.followUpOn(task.id, shiftDate(today, days)) })
            }
            Box(Modifier.height(16.dp))
        }
    }
}

/** Waiting tasks come back through "Takip zamanı" instead. */
private val PICKABLE = listOf(TaskStatus.DOING, TaskStatus.TODO, TaskStatus.INBOX)

@Composable
private fun WeeklyGoal(session: UserSession, today: String) {
    val strings = LocalStrings.current
    val sessions = session.sessions.collectAsState().value ?: return
    val goalHours = session.settings.collectAsState().value?.weeklyGoalHours ?: return
    val timeZone by session.timeZone.collectAsState()
    val focused = remember(sessions, today, timeZone) {
        val monday = weekStart(today)
        focusedSecondsBetween(sessions, startOfDayMs(monday, timeZone), startOfDayMs(shiftDate(monday, 7), timeZone))
    }
    val reached = if (focused < 3600) strings.minutesShort(focused / 60) else strings.decimalHours(focused)
    val share = if (goalHours > 0) (focused / (goalHours * 3600f)).coerceIn(0f, 1f) else 0f
    val label = "$reached / ${strings.hoursShort("$goalHours")}"
    Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            MutedText(strings.thisWeek)
            Text(label, style = MaterialTheme.typography.titleSmall)
        }
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Focus.colors.line)) {
            Box(Modifier.fillMaxWidth(share).fillMaxHeight().clip(CircleShape).background(Focus.colors.sage))
        }
    }
}

@Composable
private fun NextTask(
    task: TaskResponse,
    timerActive: Boolean,
    enabled: Boolean,
    onFocus: () -> Unit,
    onFiveMinutes: () -> Unit,
    onDone: () -> Unit,
    onRemove: () -> Unit,
) {
    val strings = LocalStrings.current
    FocusCard(padding = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Focus.colors.hema))
                    Text(strings.now, Modifier.padding(start = 8.dp), Focus.colors.hema, style = MaterialTheme.typography.titleSmall)
                }
                Text(task.title, style = MaterialTheme.typography.headlineSmall)
                task.nextStep?.ifBlank { null }?.let { Text(it, color = Focus.colors.inkSoft, style = MaterialTheme.typography.bodyLarge) }
                if (task.checklist.isNotEmpty()) MutedText(strings.checklist(task.checklist.count { it.done }, task.checklist.size))
            }
            ResumeNote(task.resumeNote, task.returnLink)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(if (timerActive) strings.focusPage else strings.startFocus, onFocus, Modifier.fillMaxWidth(), enabled)
                if (!timerActive) SecondaryButton(strings.startFiveMinutes, onFiveMinutes, Modifier.fillMaxWidth(), enabled)
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    GhostButton(strings.finish, onDone)
                    GhostButton(strings.removeFromToday, onRemove)
                }
            }
        }
    }
}

@Composable
private fun NothingNext(plan: TodayPlan, onPick: () -> Unit) {
    val strings = LocalStrings.current
    FocusCard(padding = 24.dp) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            if (plan.planned.isEmpty()) {
                Text(strings.pickTasksTitle, style = MaterialTheme.typography.titleLarge)
                MutedText(strings.pickTasksHint, textAlign = TextAlign.Center)
                PrimaryButton(strings.pickTasks, onPick)
            } else {
                Text(strings.allDone, color = Focus.colors.sage, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun FollowUps(tasks: List<TaskResponse>, onFollowedUp: (TaskResponse) -> Unit) {
    val strings = LocalStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(strings.followUpTime)
        FocusCard(padding = 0.dp) {
            tasks.forEachIndexed { index, task ->
                if (index > 0) HorizontalDivider(color = Focus.colors.line)
                Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
                    Column {
                        Text(task.title, style = MaterialTheme.typography.titleMedium)
                        val date = task.followUpOn?.let { strings.followUpDate(strings.shortDate(it)) }
                        MutedText(listOfNotNull(task.waitingOn?.ifBlank { null }, date).joinToString(" · "))
                    }
                    SecondaryButton(strings.followedUp, { onFollowedUp(task) })
                }
            }
        }
    }
}

@Composable
private fun RestOfToday(session: UserSession, plan: TodayPlan, canStart: Boolean, onPick: () -> Unit, onFiveMinutes: (TaskResponse) -> Unit) {
    val strings = LocalStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            SectionTitle(strings.restOfToday)
            GhostButton(strings.pickTasks, onPick, color = Focus.colors.hema)
        }
        if (plan.rest.isNotEmpty()) {
            FocusCard(padding = 0.dp) {
                plan.rest.forEachIndexed { index, task ->
                    if (index > 0) HorizontalDivider(color = Focus.colors.line)
                    PlannedTask(
                        task,
                        canStart = canStart,
                        isFirst = plan.planned.first().id == task.id,
                        isLast = plan.planned.last().id == task.id,
                        onDone = { session.dayTasks.setStatus(task.id, if (it) TaskStatus.DONE else TaskStatus.TODO) },
                        onFiveMinutes = { onFiveMinutes(task) },
                        onMove = { up -> session.dayTasks.move(task.id, up) },
                        onRemove = { session.dayTasks.removeFromToday(task.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PlannedTask(
    task: TaskResponse,
    canStart: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    onDone: (Boolean) -> Unit,
    onFiveMinutes: () -> Unit,
    onMove: (up: Boolean) -> Unit,
    onRemove: () -> Unit,
) {
    val strings = LocalStrings.current
    val done = task.status == TaskStatus.DONE
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.padding(start = 4.dp, top = 4.dp, bottom = 4.dp)) {
        Checkbox(done, onDone, Modifier.semantics { contentDescription = strings.markDone(task.title) })
        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
            Text(
                task.title,
                color = if (done) Focus.colors.inkSoft else Focus.colors.ink,
                style = MaterialTheme.typography.titleMedium,
                textDecoration = if (done) TextDecoration.LineThrough else null,
            )
            task.nextStep?.ifBlank { null }?.let { MutedText(it) }
            strings.progress(task)?.let { Text(it, color = Focus.colors.dab, style = MaterialTheme.typography.bodyMedium) }
        }
        Box {
            IconAction(Icons.More, strings.taskOptions(task.title), { menu = true })
            DropdownMenu(menu, { menu = false }, containerColor = Focus.colors.surface) {
                @Composable
                fun Item(label: String, enabled: Boolean = true, action: () -> Unit) = DropdownMenuItem(
                    { Text(label, style = MaterialTheme.typography.bodyLarge) },
                    {
                        menu = false
                        action()
                    },
                    enabled = enabled,
                )
                if (!done) Item(strings.startFiveMinutes, canStart, onFiveMinutes)
                Item(strings.moveUp, !isFirst) { onMove(true) }
                Item(strings.moveDown, !isLast) { onMove(false) }
                Item(strings.removeFromToday, action = onRemove)
            }
        }
    }
}

/** Focused time, against the estimate when there is one. */
private fun Strings.progress(task: TaskResponse): String? {
    val estimate = task.estimateMinutes?.let { duration(it * 60L) }
    if (task.focusedSeconds < 60 && estimate == null) return null
    return listOfNotNull(duration(task.focusedSeconds), estimate).joinToString(" / ")
}
