package dev.ysntrkc.focusflow.android.push

import android.content.Context
import androidx.core.content.edit
import dev.ysntrkc.focusflow.api.generated.PushConfigResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The user's choice and the server's Firebase project, which a message needs before any request. */
class PushPreferences(context: Context) {
    private val store = context.getSharedPreferences("focusflow_push", Context.MODE_PRIVATE)

    var config: PushConfigResponse? = readConfig()
        private set

    private val _enabled = MutableStateFlow(store.getBoolean(ENABLED, true))
    val enabled: StateFlow<Boolean> = _enabled

    private val _offered = MutableStateFlow(if (config == null) null else _enabled.value)

    /** The choice as Ayarlar shows it; null while the server sends no messages. */
    val offered: StateFlow<Boolean?> = _offered

    fun set(on: Boolean) {
        store.edit { putBoolean(ENABLED, on) }
        _enabled.value = on
        if (config != null) _offered.value = on
    }

    fun remember(config: PushConfigResponse?) {
        store.edit {
            putString(PROJECT, config?.projectId)
            putString(APPLICATION, config?.applicationId)
            putString(API_KEY, config?.apiKey)
            putString(SENDER, config?.senderId)
        }
        this.config = config
        _offered.value = if (config == null) null else _enabled.value
    }

    private fun readConfig(): PushConfigResponse? {
        return PushConfigResponse(
            projectId = store.getString(PROJECT, null) ?: return null,
            applicationId = store.getString(APPLICATION, null) ?: return null,
            apiKey = store.getString(API_KEY, null) ?: return null,
            senderId = store.getString(SENDER, null) ?: return null,
        )
    }

    private companion object {
        const val ENABLED = "enabled"
        const val PROJECT = "project"
        const val APPLICATION = "application"
        const val API_KEY = "api_key"
        const val SENDER = "sender"
    }
}
