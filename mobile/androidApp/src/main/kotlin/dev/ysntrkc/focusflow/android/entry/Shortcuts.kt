package dev.ysntrkc.focusflow.android.entry

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import dev.ysntrkc.focusflow.android.MainActivity
import dev.ysntrkc.focusflow.android.R
import dev.ysntrkc.focusflow.ui.i18n.Strings

/** The launcher's long-press menu; dynamic, so it follows the language chosen in the app. */
fun publishShortcuts(context: Context, strings: Strings) {
    fun shortcut(id: String, label: String, icon: Int, intent: Intent) =
        ShortcutInfoCompat.Builder(context, id).setShortLabel(label).setIcon(IconCompat.createWithResource(context, icon)).setIntent(intent).build()

    ShortcutManagerCompat.setDynamicShortcuts(
        context,
        listOf(
            shortcut(
                "focus", strings.startFocus, R.drawable.ic_shortcut_focus,
                Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_START_FOCUS),
            ),
            shortcut("capture", strings.quickAdd, R.drawable.ic_shortcut_add, CaptureActivity.intent(context)),
        ),
    )
}
