package dev.ysntrkc.focusflow.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ysntrkc.focusflow.app.UserSession
import dev.ysntrkc.focusflow.app.focusedSecondsBetween
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.i18n.decimalHours
import dev.ysntrkc.focusflow.ui.theme.Focus
import dev.ysntrkc.focusflow.util.shiftDate
import dev.ysntrkc.focusflow.util.startOfDayMs
import dev.ysntrkc.focusflow.util.weekStart

/** This week's focus against the goal; nothing until both are read. */
@Composable
fun WeeklyGoal(session: UserSession, today: String) {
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
