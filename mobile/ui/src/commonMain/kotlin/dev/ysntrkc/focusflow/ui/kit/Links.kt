package dev.ysntrkc.focusflow.ui.kit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.theme.Focus

/** A web address the app may open; anything else (`javascript:`, `file:`, plain text) is null. */
fun webLink(raw: String?): String? = raw?.trim()?.takeIf { WEB_ADDRESS.matches(it) }

private val WEB_ADDRESS = Regex("https?://[^\\s/]\\S*", RegexOption.IGNORE_CASE)

/** "Kaldığın yer": what the last session left behind for this task. */
@Composable
fun ResumeNote(note: String?, link: String?, modifier: Modifier = Modifier) {
    val strings = LocalStrings.current
    val address = webLink(link)
    if (note.isNullOrBlank() && address == null) return
    FocusCard(modifier, Focus.colors.surfaceSunken, 12.dp) {
        Row {
            Icon(Icons.Flag, null, Modifier.padding(top = 1.dp, end = 10.dp).size(18.dp), Focus.colors.dab)
            Column(Modifier.weight(1f)) {
                Text(strings.resumeNote, color = Focus.colors.inkSoft, style = MaterialTheme.typography.titleSmall)
                if (!note.isNullOrBlank()) Text(note, style = MaterialTheme.typography.bodyLarge)
                if (address != null) OpenLink(address)
            }
        }
    }
}

@Composable
private fun OpenLink(address: String) {
    val uris = LocalUriHandler.current
    Row(
        Modifier.clip(ControlShape).clickable(role = Role.Button) { runCatching { uris.openUri(address) } }.heightIn(min = 44.dp).padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(LocalStrings.current.openLink, color = Focus.colors.hema, style = MaterialTheme.typography.labelLarge)
        Icon(Icons.ExternalLink, null, Modifier.padding(start = 6.dp).size(14.dp), Focus.colors.hema)
    }
}
