package dev.ysntrkc.focusflow.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.ysntrkc.focusflow.ui.BackgroundAccess
import dev.ysntrkc.focusflow.ui.PhoneAccess
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.kit.FocusCard
import dev.ysntrkc.focusflow.ui.kit.GhostButton
import dev.ysntrkc.focusflow.ui.kit.MutedText
import dev.ysntrkc.focusflow.ui.kit.SecondaryButton
import dev.ysntrkc.focusflow.ui.kit.SectionTitle
import dev.ysntrkc.focusflow.ui.theme.Focus

/** Opens once on phones whose battery manager stops apps (§3.13); Ayarlar keeps the same buttons. */
@Composable
fun BackgroundGuide(phone: PhoneAccess) {
    val strings = LocalStrings.current
    val due by phone.guideDue.collectAsState()
    val access = phone.background.collectAsState().value
    if (!due || access == null) return
    AlertDialog(
        onDismissRequest = phone::closeGuide,
        title = { Text(strings.backgroundTitle, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(strings.backgroundBody, style = MaterialTheme.typography.bodyLarge)
                BackgroundSteps(phone, access)
            }
        },
        confirmButton = { GhostButton(strings.understood, phone::closeGuide, color = Focus.colors.hema) },
        containerColor = Focus.colors.surface,
    )
}

@Composable
fun BackgroundSection(phone: PhoneAccess) {
    val strings = LocalStrings.current
    val access = phone.background.collectAsState().value ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(strings.backgroundTitle)
        FocusCard {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { BackgroundSteps(phone, access) }
        }
    }
}

@Composable
private fun BackgroundSteps(phone: PhoneAccess, access: BackgroundAccess) {
    val strings = LocalStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SecondaryButton(if (access.unrestricted) strings.batteryStepDone else strings.batteryStep, phone::openBatterySettings, Modifier.fillMaxWidth())
        if (!access.unrestricted) MutedText(strings.batteryHint)
    }
    if (access.hasAutostart) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SecondaryButton(strings.autostartStep, phone::openAutostartSettings, Modifier.fillMaxWidth())
            MutedText(strings.autostartHint)
        }
    }
}
