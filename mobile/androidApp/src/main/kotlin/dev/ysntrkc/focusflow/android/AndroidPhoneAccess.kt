package dev.ysntrkc.focusflow.android

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import dev.ysntrkc.focusflow.android.push.PushPreferences
import dev.ysntrkc.focusflow.app.FinishedFocusStore
import dev.ysntrkc.focusflow.ui.BackgroundAccess
import dev.ysntrkc.focusflow.ui.PhoneAccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class AndroidPhoneAccess(private val context: Context, private val push: PushPreferences) : PhoneAccess {
    private val store = context.getSharedPreferences("focusflow_device", Context.MODE_PRIVATE)

    private val _notificationsOff = MutableStateFlow(false)
    override val notificationsOff: StateFlow<Boolean> = _notificationsOff

    private val _notificationsAllowed = MutableStateFlow(NotificationManagerCompat.from(context).areNotificationsEnabled())

    /** Messages from other devices are pointless without it, and Google slows them down. */
    val notificationsAllowed: StateFlow<Boolean> = _notificationsAllowed

    override val otherDevices: StateFlow<Boolean?> = push.offered

    override fun setOtherDevices(on: Boolean) = push.set(on)

    private val _background = MutableStateFlow(readBackground())
    override val background: StateFlow<BackgroundAccess?> = _background

    private val _guideDue = MutableStateFlow(!store.getBoolean(GUIDE_SEEN, false))
    override val guideDue: StateFlow<Boolean> = _guideDue

    /** The settings can change while the app is away, so this runs whenever it comes back. */
    fun refresh() {
        _background.value = readBackground()
        _notificationsAllowed.value = NotificationManagerCompat.from(context).areNotificationsEnabled()
        // Before the first question it is not a refusal yet.
        _notificationsOff.value = !_notificationsAllowed.value && !canAsk()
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

    override fun closeGuide() {
        store.edit { putBoolean(GUIDE_SEEN, true) }
        _guideDue.value = false
    }

    override fun openBatterySettings() = openFirst(
        // Xiaomi's own page for this app, where "Kısıtlama yok" is.
        Intent().setClassName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
            .putExtra("package_name", context.packageName)
            .putExtra("package_label", context.getString(R.string.app_name))
            .takeIf { isXiaomi },
        appDetails(),
    )

    override fun openAutostartSettings() = openFirst(
        Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity").takeIf { isXiaomi },
        appDetails(),
    )

    private fun readBackground(): BackgroundAccess? {
        if (Build.MANUFACTURER.lowercase() !in STRICT_VENDORS) return null
        val power = context.getSystemService(PowerManager::class.java)
        return BackgroundAccess(unrestricted = power.isIgnoringBatteryOptimizations(context.packageName), hasAutostart = isXiaomi)
    }

    /** Vendors move and lock these pages between versions; the app's own page always opens. */
    private fun openFirst(vararg pages: Intent?) {
        for (page in pages.filterNotNull()) {
            try {
                return context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: ActivityNotFoundException) {
                Log.i(TAG, "No page ${page.component}", e)
            } catch (e: SecurityException) {
                Log.i(TAG, "Not allowed to open ${page.component}", e)
            }
        }
    }

    private fun appDetails() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    private val isXiaomi get() = Build.MANUFACTURER.lowercase() in XIAOMI

    private fun canAsk(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        !store.getBoolean(ASKED, false) &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    private companion object {
        const val TAG = "PhoneAccess"
        const val ASKED = "asked_notifications"
        const val GUIDE_SEEN = "background_guide_seen"
        val XIAOMI = setOf("xiaomi", "redmi", "poco")

        /** Vendors known to stop foreground services to save battery. */
        val STRICT_VENDORS = XIAOMI + setOf("huawei", "honor", "oppo", "realme", "oneplus", "vivo", "samsung")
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
