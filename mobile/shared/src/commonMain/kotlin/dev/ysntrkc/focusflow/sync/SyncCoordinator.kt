package dev.ysntrkc.focusflow.sync

import dev.ysntrkc.focusflow.api.FocusFlowApi
import dev.ysntrkc.focusflow.api.NetworkException
import dev.ysntrkc.focusflow.api.StreamEvent
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.data.CaptureFlushResult
import dev.ysntrkc.focusflow.data.CaptureQueue
import dev.ysntrkc.focusflow.data.Mirror
import dev.ysntrkc.focusflow.data.TimerRepository
import dev.ysntrkc.focusflow.timer.OfflineFlushOutcome
import dev.ysntrkc.focusflow.timer.OfflineTimer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

public data class SyncReport(
    val online: Boolean,
    val offlineSync: List<OfflineFlushOutcome>,
    val captures: CaptureFlushResult?,
    val mirrorRefreshed: Boolean,
)

/**
 * The reconnect steps of §3.13, run when the network returns, the app comes to the foreground
 * or the timer service starts: read the timer, offline sync, flush the capture queue, refresh the
 * mirror. A network error stops the run; the next trigger starts it again.
 */
public class SyncCoordinator(
    private val api: FocusFlowApi,
    private val timer: TimerRepository,
    private val offline: OfflineTimer,
    private val captures: CaptureQueue,
    private val mirror: Mirror,
    private val presenceIntervalMs: Long = PRESENCE_INTERVAL_MS,
) {
    private val runLock = Mutex()

    /** [today] is the user's local date (`yyyy-MM-dd`). */
    public suspend fun reconnect(today: String): SyncReport = runLock.withLock {
        val syncs = mutableListOf<OfflineFlushOutcome>()
        try {
            timer.ingest(timer.refresh(), replaceClockSamples = true)

            for (round in 1..MAX_SYNC_ROUNDS) {
                val outcome = offline.flush()
                syncs += outcome
                val more = when (outcome) {
                    is OfflineFlushOutcome.Synced -> {
                        timer.ingest(outcome.response.snapshot)
                        outcome.hasMore
                    }
                    is OfflineFlushOutcome.Rejected -> outcome.hasMore
                    is OfflineFlushOutcome.RetryLater, OfflineFlushOutcome.Idle -> false
                }
                if (!more) break
            }

            val captureResult = captures.flush()
            mirror.refreshAll(today)
            SyncReport(online = true, offlineSync = syncs, captures = captureResult, mirrorRefreshed = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NetworkException) {
            SyncReport(online = false, offlineSync = syncs, captures = null, mirrorRefreshed = false)
        }
    }

    /** Applies one event-stream event to the local copy. */
    public suspend fun onStreamEvent(event: StreamEvent) {
        when (event) {
            is StreamEvent.Timer -> timer.ingest(event.snapshot)
            is StreamEvent.SessionCompleted, is StreamEvent.SessionChanged -> try {
                mirror.refreshSessions()
                // A task's focused time is the sum of its sessions.
                mirror.refreshTasks()
            } catch (_: NetworkException) {
                // The next reconnect refreshes both.
            }
            StreamEvent.Connected, StreamEvent.Disconnected -> Unit
        }
    }

    /**
     * `POST /timer/presence` every 45 s while the timer is RUNNING (§3.8), skipped while an offline
     * outbox exists. Runs until cancelled; the foreground service owns it in 6c.
     */
    public suspend fun runPresence(status: Flow<TimerStatus?>) {
        status.map { it == TimerStatus.RUNNING }.distinctUntilChanged().collectLatest { running ->
            while (running) {
                delay(presenceIntervalMs)
                if (offline.hasOutbox()) continue
                try {
                    api.recordPresence()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A missed ping only produces the neutral "sessizdi" line (§3.8).
                }
            }
        }
    }

    public companion object {
        public const val PRESENCE_INTERVAL_MS: Long = 45_000
        private const val MAX_SYNC_ROUNDS = 5
    }
}
