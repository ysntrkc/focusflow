package dev.ysntrkc.focusflow.android.entry

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import dev.ysntrkc.focusflow.android.FocusFlowApplication
import dev.ysntrkc.focusflow.android.MainActivity
import dev.ysntrkc.focusflow.app.AppState
import dev.ysntrkc.focusflow.data.CaptureQueue
import dev.ysntrkc.focusflow.ui.capture.CaptureDialog
import dev.ysntrkc.focusflow.ui.i18n.LocalStrings
import dev.ysntrkc.focusflow.ui.i18n.stringsFor
import dev.ysntrkc.focusflow.ui.theme.FocusTheme
import dev.ysntrkc.focusflow.ui.theme.isDark
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Quick capture over another app: from the widget, the launcher shortcut and the share sheet. */
class CaptureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as FocusFlowApplication
        val shared = sharedTitle(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getStringExtra(Intent.EXTRA_TEXT))
        lifecycleScope.launch {
            app.graph.state.first { it == AppState.SignedOut || it == AppState.WaitingForNetwork }
            startActivity(Intent(this@CaptureActivity, MainActivity::class.java))
            finish()
        }
        setContent {
            val theme by app.preferences.theme.collectAsState()
            val locale by app.preferences.locale.collectAsState()
            val state by app.graph.state.collectAsState()
            val session = (state as? AppState.SignedIn)?.session ?: return@setContent
            CompositionLocalProvider(LocalStrings provides stringsFor(locale)) {
                FocusTheme(theme.isDark()) {
                    CaptureDialog(::finish, shared) { title ->
                        app.launch {
                            val strings = stringsFor(locale)
                            val sent = session.captureOutside(title)
                            Toast.makeText(app, if (sent) strings.captureAdded else strings.captureQueued, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, CaptureActivity::class.java).setAction(Intent.ACTION_VIEW)
    }
}

/** A shared page as one line; when it is too long the words are cut, so the link stays whole. */
internal fun sharedTitle(subject: String?, text: String?): String {
    fun line(value: String?) = value.orEmpty().replace(Regex("\\s+"), " ").trim()
    val name = line(subject)
    val body = line(text)
    val whole = if (body.contains(name)) body else "$name $body".trim()
    val max = CaptureQueue.MAX_TITLE_LENGTH
    if (whole.length <= max) return whole
    val link = Regex("https?://\\S+").find(whole)?.value?.takeIf { it.length < max } ?: return whole.take(max)
    return "${whole.replaceFirst(link, "").trim().take(max - link.length - 1).trim()} $link"
}
