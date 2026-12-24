package dev.ysntrkc.focusflow.android.push

import android.content.Context
import android.util.Log
import dev.ysntrkc.focusflow.android.sync.SyncWorker
import dev.ysntrkc.focusflow.android.timer.PhaseEnd
import dev.ysntrkc.focusflow.android.timer.TimerService
import dev.ysntrkc.focusflow.android.timer.TimerSurfaces
import dev.ysntrkc.focusflow.android.timer.msUntilEnd
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.app.AppGraph
import dev.ysntrkc.focusflow.app.AppState
import dev.ysntrkc.focusflow.app.UserSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Messages about timer changes made on the user's other devices (§3.15). A message only says that
 * something changed; the timer itself is read from the server, and the notification, the alarm and
 * the "announced once" rule are the ones every other timer on this phone uses.
 */
class Push(
    private val context: Context,
    private val graph: AppGraph,
    private val timer: TimerSurfaces,
    private val preferences: PushPreferences,
    private val notificationsAllowed: StateFlow<Boolean>,
    private val messaging: Messaging,
    private val scope: CoroutineScope,
) {
    private val address = MutableStateFlow<String?>(null)

    fun start() {
        preferences.config?.let(messaging::prepare)
        val session = graph.state.map { (it as? AppState.SignedIn)?.session }.distinctUntilChanged()
        scope.launch {
            combine(session, preferences.enabled, notificationsAllowed) { signedIn, on, allowed -> Triple(signedIn, on, on && allowed) }
                .distinctUntilChanged()
                .collectLatest { (signedIn, _, wanted) -> if (signedIn != null) keepRegistered(signedIn, wanted) }
        }
    }

    fun addressChanged(installationId: String) {
        address.value = installationId
    }

    /** Runs until the session or the choice changes; every start of the process repeats it. */
    private suspend fun keepRegistered(session: UserSession, wanted: Boolean) {
        val config = untilDone { session.pushConfig() }
        preferences.remember(config)
        if (config == null) return
        messaging.prepare(config)
        if (!wanted) {
            untilDone { session.unregisterPush() }
            untilDone { messaging.unregister() }
            return
        }
        address.value = untilDone { messaging.register() }
        address.filterNotNull().collectLatest { untilDone { session.registerPush(it) } }
    }

    private suspend fun <T> untilDone(block: suspend () -> T): T {
        var wait = FIRST_RETRY_MS
        while (true) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No network, or no Play services; the app works without messages.
                Log.i(TAG, "Phone messages are not set up yet", e)
            }
            delay(wait)
            wait = minOf(wait * 2, LAST_RETRY_MS)
        }
    }

    /** [urgent] is false when Google lowered the priority; the service may not start then. */
    suspend fun receive(data: Map<String, String>, urgent: Boolean): Unit = withContext(Dispatchers.Main) {
        val session = (graph.state.first { it != AppState.Loading } as? AppState.SignedIn)?.session ?: return@withContext
        // Another account on this phone may still get what was on its way to the last one.
        if (!preferences.enabled.value || data["userId"] != session.user.id) return@withContext
        val version = data["version"]?.toLongOrNull() ?: return@withContext

        announceEnd(session, data)
        if (data["active"] == "true" && urgent && TimerService.start(context, TimerService.catchUpIntent(context, version))) return@withContext
        // Queued first: the system may cut this call short, and the job then finishes it.
        SyncWorker.enqueue(context)
        session.syncNow()
    }

    private suspend fun announceEnd(session: UserSession, data: Map<String, String>) {
        val ended = data["endedSessionId"] ?: return
        val known = withTimeoutOrNull(LOCAL_READ_MS) { session.timer.snapshot.first { it != null } }
        if (known?.sessionId == ended && !isDue(known, session)) {
            // Paused or extended here without a network, this phone is the witness (§3.3, rule 9);
            // otherwise it missed a change. The server settles which.
            session.syncNow()
            val settled = session.timer.snapshot.value
            if (settled?.sessionId == ended && !isDue(settled, session)) return
        }
        val tasks = withTimeoutOrNull(LOCAL_READ_MS) { session.tasks.first { it != null } }.orEmpty()
        timer.announce(
            PhaseEnd(
                sessionId = ended,
                focus = data["endedPhase"] == TimerPhase.FOCUS.name,
                flow = data["endedMode"] == TimerMode.FLOW.name,
                task = tasks.find { it.id == data["endedTaskId"] }?.title,
            ),
        )
    }

    private fun isDue(timer: TimerSnapshot, session: UserSession): Boolean =
        timer.status == TimerStatus.RUNNING && (msUntilEnd(timer, session.timer.nowMs()) ?: 0) <= CLOCK_TOLERANCE_MS

    private companion object {
        const val TAG = "Push"
        const val LOCAL_READ_MS = 1_000L
        const val CLOCK_TOLERANCE_MS = 5_000L
        const val FIRST_RETRY_MS = 30_000L
        const val LAST_RETRY_MS = 3_600_000L
    }
}
