package dev.ysntrkc.focusflow.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.ysntrkc.focusflow.api.ApiException
import dev.ysntrkc.focusflow.api.NetworkException
import dev.ysntrkc.focusflow.ui.i18n.AppLocale
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.i18n.Strings
import dev.ysntrkc.focusflow.ui.kit.FocusCard
import dev.ysntrkc.focusflow.ui.kit.GhostButton
import dev.ysntrkc.focusflow.ui.kit.MutedText
import dev.ysntrkc.focusflow.ui.kit.PageTitle
import dev.ysntrkc.focusflow.ui.kit.PrimaryButton
import dev.ysntrkc.focusflow.ui.kit.fieldColors
import dev.ysntrkc.focusflow.ui.theme.Focus
import kotlinx.coroutines.launch

@Composable
fun SignInScreen(locale: AppLocale, onLocale: (AppLocale) -> Unit, signIn: suspend (String, String) -> Unit) {
    val strings = LocalStrings.current
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    // Not saveable: a password must not end up in the saved instance state.
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    val ready = email.isNotBlank() && password.isNotEmpty() && !pending

    fun submit() {
        if (!ready) return
        pending = true
        error = null
        scope.launch {
            try {
                signIn(email, password)
            } catch (e: ApiException) {
                error = e
            } catch (e: NetworkException) {
                error = e
            } finally {
                pending = false
            }
        }
    }

    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), Alignment.Center) {
        Column(
            Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(strings.appName, color = Focus.colors.hema, style = MaterialTheme.typography.titleLarge)
                val other = if (locale == AppLocale.TR) AppLocale.EN else AppLocale.TR
                GhostButton(if (other == AppLocale.EN) "English" else "Türkçe", { onLocale(other) })
            }
            FocusCard(padding = 20.dp) {
                PageTitle(strings.signIn)
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp).semantics { contentType = ContentType.Username },
                    enabled = !pending,
                    label = { Text(strings.email) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                    colors = fieldColors(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).semantics { contentType = ContentType.Password },
                    enabled = !pending,
                    label = { Text(strings.password) },
                    singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    colors = fieldColors(),
                )
                GhostButton(if (visible) strings.hidePassword else strings.showPassword, { visible = !visible }, Modifier.align(Alignment.End))
                error?.let {
                    Text(
                        signInError(it, strings),
                        Modifier.padding(bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        color = Focus.colors.danger,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                PrimaryButton(if (pending) strings.signingIn else strings.signIn, ::submit, Modifier.fillMaxWidth(), ready)
            }
            MutedText(strings.inviteHint)
        }
    }
}

internal fun signInError(error: Throwable, strings: Strings): String {
    if (error !is ApiException) return strings.signInOffline
    val message = error.problem.detail ?: strings.signInFailed
    if (error.status != 429) return message
    val seconds = error.retryAfter?.toIntOrNull()?.takeIf { it > 0 }
    return "$message ${seconds?.let(strings::retryAfterSeconds) ?: strings.retryLater}"
}

@Composable
fun WaitingForNetworkScreen() {
    val strings = LocalStrings.current
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
        Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Text(strings.waitingForNetwork, style = MaterialTheme.typography.titleLarge)
        MutedText(strings.waitingForNetworkHint, textAlign = TextAlign.Center)
    }
}
