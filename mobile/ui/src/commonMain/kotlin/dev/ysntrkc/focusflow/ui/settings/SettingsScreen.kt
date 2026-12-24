package dev.ysntrkc.focusflow.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ysntrkc.focusflow.api.generated.UserResponse
import dev.ysntrkc.focusflow.app.UpdateCheck
import dev.ysntrkc.focusflow.ui.PhoneAccess
import dev.ysntrkc.focusflow.ui.i18n.AppLocale
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.kit.FocusCard
import dev.ysntrkc.focusflow.ui.kit.GhostButton
import dev.ysntrkc.focusflow.ui.kit.Icons
import dev.ysntrkc.focusflow.ui.kit.IconAction
import dev.ysntrkc.focusflow.ui.kit.MutedText
import dev.ysntrkc.focusflow.ui.kit.PageTitle
import dev.ysntrkc.focusflow.ui.kit.SecondaryButton
import dev.ysntrkc.focusflow.ui.kit.SectionTitle
import dev.ysntrkc.focusflow.ui.kit.SegmentedChoice
import dev.ysntrkc.focusflow.ui.theme.Focus
import dev.ysntrkc.focusflow.ui.theme.ThemeChoice
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    user: UserResponse,
    theme: ThemeChoice,
    locale: AppLocale,
    versionName: String,
    phone: PhoneAccess?,
    updates: UpdateCheck?,
    onTheme: (ThemeChoice) -> Unit,
    onLocale: (AppLocale) -> Unit,
    onBack: () -> Unit,
    hasUnsentWork: suspend () -> Boolean,
    onSignOut: () -> Unit,
) {
    val strings = LocalStrings.current
    val scope = rememberCoroutineScope()
    // Null while the dialog is closed; otherwise whether signing out would lose something.
    var confirm by remember { mutableStateOf<Boolean?>(null) }
    var signingOut by remember { mutableStateOf(false) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.ArrowLeft, strings.back, onBack)
            PageTitle(strings.navSettings, Modifier.padding(start = 4.dp))
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(strings.account)
            FocusCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(Focus.colors.hemaSoft), Alignment.Center) {
                        Text(user.displayName.trim().take(1).uppercase().ifEmpty { "?" }, color = Focus.colors.hema, style = MaterialTheme.typography.titleLarge)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(user.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(user.email, color = Focus.colors.inkSoft, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                SecondaryButton(
                    if (signingOut) strings.signingOut else strings.signOut,
                    { scope.launch { confirm = hasUnsentWork() } },
                    Modifier.fillMaxWidth().padding(top = 16.dp),
                    enabled = !signingOut,
                )
            }
        }

        updates?.let { UpdateCard(it) }

        if (phone != null) {
            NotificationsLine(phone)
            OtherDevicesSection(phone)
            BackgroundSection(phone)
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(strings.appearance)
            SegmentedChoice(
                listOf(ThemeChoice.SYSTEM to strings.themeSystem, ThemeChoice.LIGHT to strings.themeLight, ThemeChoice.DARK to strings.themeDark),
                theme,
                onTheme,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(strings.language)
            SegmentedChoice(listOf(AppLocale.TR to "Türkçe", AppLocale.EN to "English"), locale, onLocale)
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MutedText(strings.moreOnWeb)
            MutedText(strings.version(versionName))
        }
    }

    confirm?.let { unsent ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(strings.signOutTitle, style = MaterialTheme.typography.titleLarge) },
            text = { Text(if (unsent) strings.signOutUnsentBody else strings.signOutBody, style = MaterialTheme.typography.bodyLarge) },
            confirmButton = {
                GhostButton(
                    strings.signOut,
                    {
                        confirm = null
                        signingOut = true
                        onSignOut()
                    },
                    color = if (unsent) Focus.colors.danger else Focus.colors.hema,
                )
            },
            dismissButton = { GhostButton(strings.cancel, { confirm = null }) },
            containerColor = Focus.colors.surface,
        )
    }
}

@Composable
private fun UpdateCard(updates: UpdateCheck) {
    val strings = LocalStrings.current
    val uris = LocalUriHandler.current
    val update = updates.available.collectAsState().value ?: return
    FocusCard {
        Text(strings.updateReady(update.version), style = MaterialTheme.typography.titleMedium)
        MutedText(strings.updateHint, Modifier.padding(top = 4.dp))
        SecondaryButton(strings.download, { runCatching { uris.openUri(update.downloadUrl) } }, Modifier.fillMaxWidth().padding(top = 12.dp))
    }
}

@Composable
private fun OtherDevicesSection(phone: PhoneAccess) {
    val strings = LocalStrings.current
    val on = phone.otherDevices.collectAsState().value ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(strings.otherDevicesTitle)
        SegmentedChoice(listOf(true to strings.on, false to strings.off), on, phone::setOtherDevices)
        MutedText(strings.otherDevicesHint)
    }
}

@Composable
private fun NotificationsLine(phone: PhoneAccess) {
    val strings = LocalStrings.current
    val off by phone.notificationsOff.collectAsState()
    if (!off) return
    FocusCard {
        Text(strings.notificationsOff, style = MaterialTheme.typography.bodyLarge)
        SecondaryButton(strings.openNotificationSettings, phone::openNotificationSettings, Modifier.fillMaxWidth().padding(top = 12.dp))
    }
}
