package dev.ysntrkc.focusflow.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.app.UserSession
import dev.ysntrkc.focusflow.timer.isActive
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.i18n.formatClock
import dev.ysntrkc.focusflow.ui.kit.IconAction
import dev.ysntrkc.focusflow.ui.kit.Icons
import dev.ysntrkc.focusflow.ui.theme.Focus

/** The active timer above the bottom bar, on every page but Focus. */
@Composable
fun TimerBar(session: UserSession, onOpen: () -> Unit) {
    val strings = LocalStrings.current
    val timer = session.timer
    val snapshot = timer.snapshot.collectAsState().value?.takeIf { it.isActive } ?: return
    val tasks by session.tasks.collectAsState()
    val pending by timer.pending.collectAsState()
    val face by clockFace(timer, snapshot, UserSession.DEFAULT_FOCUS_MINUTES)
    val tone = toneOf(snapshot)
    val title = if (snapshot.phase != TimerPhase.FOCUS) null else tasks?.find { it.id == snapshot.taskId }?.title ?: strings.freeFocus

    Column(Modifier.background(washOf(tone))) {
        HorizontalDivider(color = Focus.colors.line)
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = strings.openTimer, role = Role.Button, onClick = onOpen)
                .heightIn(min = 60.dp).padding(start = 16.dp, end = 4.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(tone))
            Column(Modifier.weight(1f)) {
                Text(strings.timerLabel(snapshot), color = Focus.colors.inkSoft, style = MaterialTheme.typography.labelMedium)
                if (title != null) Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(formatClock(face.seconds), color = tone, style = MaterialTheme.typography.displayLarge.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize, lineHeight = MaterialTheme.typography.titleLarge.lineHeight))
            if (snapshot.status == TimerStatus.RUNNING) {
                IconAction(Icons.Pause, strings.pause, timer::pause, enabled = !pending, tint = Focus.colors.ink)
            } else {
                IconAction(Icons.Play, strings.resume, timer::resume, enabled = !pending, tint = Focus.colors.ink)
            }
        }
    }
}
