package dev.ysntrkc.focusflow.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import dev.ysntrkc.focusflow.app.FinishedFocusStore
import dev.ysntrkc.focusflow.ui.PhoneAccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class AndroidPhoneAccess(private val context: Context) : PhoneAccess {
    private val store = context.getSharedPreferences("focusflow_device", Context.MODE_PRIVATE)

    private val _notificationsOff = MutableStateFlow(false)
    override val notificationsOff: StateFlow<Boolean> = _notificationsOff

    /** The settings can change while the app is away, so this runs whenever it comes back. */
    fun refresh() {
        // Before the first question it is not a refusal yet.
        _notificationsOff.value = !NotificationManagerCompat.from(context).areNotificationsEnabled() && !canAsk()
    }

    /** True once: Android stops showing the question after refusals, and the app does not nag. */
    fun shouldAskForNotifications(): Boolean {
        if (!canAsk()) return false
        store.edit { putBoolean(ASKED, true) }
        return true
    }

    override fun openNotificationSettings() {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun canAsk(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        !store.getBoolean(ASKED, false) &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    private companion object {
        const val ASKED = "asked_notifications"
    }
}

class PreferencesFinishedFocusStore(context: Context) : FinishedFocusStore {
    private val store = context.getSharedPreferences("focusflow_timer", Context.MODE_PRIVATE)

    override fun read(): String? = store.getString(FINISHED, null)

    override fun write(sessionId: String?) = store.edit { putString(FINISHED, sessionId) }

    private companion object {
        const val FINISHED = "finished"
    }
}
