package dev.ysntrkc.focusflow.ui.kit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ysntrkc.focusflow.ui.theme.Focus

/* The building blocks of design §2.6, beside web/src/ui: card, buttons, segmented choice. */

val CardShape = RoundedCornerShape(12.dp)
val ControlShape = RoundedCornerShape(8.dp)
private val ButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)

@Composable
fun FocusCard(
    modifier: Modifier = Modifier,
    background: Color = Focus.colors.surface,
    padding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth().clip(CardShape).background(background).border(1.dp, Focus.colors.line, CardShape).padding(padding),
        content = content,
    )
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(onClick, modifier.heightIn(min = 48.dp), enabled, ControlShape, contentPadding = ButtonPadding) { Text(text) }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Focus.colors.ink,
) {
    OutlinedButton(
        onClick,
        modifier.heightIn(min = 48.dp),
        enabled,
        ControlShape,
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Focus.colors.surface, contentColor = color),
        border = BorderStroke(1.dp, Focus.colors.line),
        contentPadding = ButtonPadding,
    ) { Text(text) }
}

@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Focus.colors.inkSoft,
) {
    TextButton(
        onClick,
        modifier.heightIn(min = 48.dp),
        enabled,
        ControlShape,
        colors = ButtonDefaults.textButtonColors(contentColor = color),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) { Text(text) }
}

@Composable
fun IconAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Focus.colors.inkSoft,
) {
    IconButton(onClick, modifier.size(48.dp), enabled) {
        Icon(icon, label, Modifier.size(20.dp), if (enabled) tint else tint.copy(alpha = 0.35f))
    }
}

@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
fun MutedText(text: String, modifier: Modifier = Modifier, textAlign: TextAlign? = null) {
    Text(text, modifier, color = Focus.colors.inkSoft, style = MaterialTheme.typography.bodyMedium, textAlign = textAlign)
}

/** One choice out of a few, side by side on a sunken track. */
@Composable
fun <T> SegmentedChoice(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().clip(ControlShape).background(Focus.colors.surfaceSunken).padding(4.dp).selectableGroup(),
        Arrangement.spacedBy(4.dp),
    ) {
        for ((value, label) in options) Segment(label, value == selected) { onSelect(value) }
    }
}

@Composable
private fun RowScope.Segment(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.weight(1f).heightIn(min = 44.dp).clip(shape)
            .background(if (selected) Focus.colors.surface else Color.Transparent)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp),
        Alignment.Center,
    ) {
        Text(label, color = if (selected) Focus.colors.hema else Focus.colors.inkSoft, style = MaterialTheme.typography.labelLarge)
    }
}

/** One option among others that stand apart from each other. */
@Composable
fun Choice(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 44.dp).clip(ControlShape)
            .background(if (selected) Focus.colors.hemaSoft else Focus.colors.surface)
            .border(1.dp, if (selected) Focus.colors.hema else Focus.colors.line, ControlShape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 14.dp),
        Alignment.Center,
    ) {
        Text(label, color = if (selected) Focus.colors.hema else Focus.colors.ink, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = Focus.colors.surface,
    unfocusedContainerColor = Focus.colors.surface,
    disabledContainerColor = Focus.colors.surface,
    errorContainerColor = Focus.colors.surface,
    unfocusedBorderColor = Focus.colors.line,
    disabledBorderColor = Focus.colors.line,
    focusedBorderColor = Focus.colors.hema,
)
