package dev.ysntrkc.focusflow.android.push

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.messaging.FirebaseMessaging
import dev.ysntrkc.focusflow.api.generated.PushConfigResponse
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The part of Firebase the app uses, so tests run without Play services. */
interface Messaging {
    /** Must run before anything else here, also in a process that a message started. */
    fun prepare(config: PushConfigResponse)

    /** Registers this installation and returns its address; throws when Google cannot be reached. */
    suspend fun register(): String

    suspend fun unregister()
}

class FirebaseGateway(private val context: Context) : Messaging {
    override fun prepare(config: PushConfigResponse) {
        // Another project is picked up at the next start of the process.
        if (FirebaseApp.getApps(context).isNotEmpty()) return
        FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder().setProjectId(config.projectId).setApplicationId(config.applicationId)
                .setApiKey(config.apiKey).setGcmSenderId(config.senderId).build(),
        )
    }

    override suspend fun register(): String {
        FirebaseMessaging.getInstance().register().await()
        return FirebaseInstallations.getInstance().id.await()
    }

    override suspend fun unregister() {
        FirebaseMessaging.getInstance().unregister().await()
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { waiting ->
    addOnCompleteListener { done ->
        val error = done.exception
        when {
            done.isCanceled -> waiting.cancel()
            error != null -> waiting.resumeWithException(error)
            else -> waiting.resume(done.result)
        }
    }
}
