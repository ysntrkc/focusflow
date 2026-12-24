package dev.ysntrkc.focusflow.android.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dev.ysntrkc.focusflow.android.FocusFlowApplication
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** Called by Play services on its own thread, also when the message had to start the process. */
class PushService : FirebaseMessagingService() {
    private val push get() = (application as FocusFlowApplication).push

    override fun onMessageReceived(message: RemoteMessage) {
        // The phone may sleep again as soon as this returns, so it waits for the work.
        runBlocking {
            withTimeoutOrNull(BUDGET_MS) { push.receive(message.data, urgent = message.priority == RemoteMessage.PRIORITY_HIGH) }
        }
    }

    override fun onRegistered(installationId: String) = push.addressChanged(installationId)

    private companion object {
        const val BUDGET_MS = 9_000L
    }
}
