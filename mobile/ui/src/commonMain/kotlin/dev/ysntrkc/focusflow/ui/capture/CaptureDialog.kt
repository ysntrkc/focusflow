package dev.ysntrkc.focusflow.ui.capture

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import dev.ysntrkc.focusflow.data.CaptureQueue
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.kit.GhostButton
import dev.ysntrkc.focusflow.ui.kit.PrimaryButton
import dev.ysntrkc.focusflow.ui.kit.fieldColors
import dev.ysntrkc.focusflow.ui.theme.Focus

/** One line into the Inbox. It is stored on the phone first, so it never waits for the network. */
@Composable
fun CaptureDialog(onDismiss: () -> Unit, initial: String = "", onCapture: (String) -> Unit) {
    val strings = LocalStrings.current
    var title by rememberSaveable { mutableStateOf(initial.take(CaptureQueue.MAX_TITLE_LENGTH)) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun submit() {
        if (title.isBlank()) return
        onCapture(title.trim())
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.captureTitle, style = MaterialTheme.typography.titleLarge) },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.replace('\n', ' ').take(CaptureQueue.MAX_TITLE_LENGTH) },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = { Text(strings.capturePlaceholder) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                maxLines = 4,
                colors = fieldColors(),
            )
        },
        confirmButton = { PrimaryButton(strings.captureAdd, ::submit, enabled = title.isNotBlank()) },
        dismissButton = { GhostButton(strings.cancel, onDismiss) },
        containerColor = Focus.colors.surface,
    )
}
