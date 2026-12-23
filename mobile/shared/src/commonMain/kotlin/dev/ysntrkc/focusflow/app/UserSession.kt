package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.ApiException
import dev.ysntrkc.focusflow.api.AuthSession
import dev.ysntrkc.focusflow.api.EventStream
import dev.ysntrkc.focusflow.api.FocusFlowApi
import dev.ysntrkc.focusflow.api.NetworkException
import dev.ysntrkc.focusflow.api.StreamEvent
import dev.ysntrkc.focusflow.api.generated.OfflineSyncResult
import dev.ysntrkc.focusflow.api.generated.UserResponse
import dev.ysntrkc.focusflow.data.CaptureQueue
import dev.ysntrkc.focusflow.data.Mirror
import dev.ysntrkc.focusflow.data.RoomOfflineTimerStore
import dev.ysntrkc.focusflow.data.TimerRepository
import dev.ysntrkc.focusflow.data.db.FocusFlowDatabase
import dev.ysntrkc.focusflow.sync.SyncCoordinator
import dev.ysntrkc.focusflow.timer.FailedOfflineSync
import dev.ysntrkc.focusflow.timer.OfflineFlushOutcome
import dev.ysntrkc.focusflow.timer.OfflineTimer
import dev.ysntrkc.focusflow.timer.OfflineTimerData
import dev.ysntrkc.focusflow.timer.ServerClock
import dev.ysntrkc.focusflow.util.localDate
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** How the local copy stands against the server. */
public enum class SyncStatus { SYNCING, SYNCED, OFFLINE, FAILED }

/**
 * Everything one signed-in user works with. While the app is in the foreground it keeps the event
 * stream open, pings presence and runs the reconnect steps of §3.13; the foreground service takes
 * that over in 6c. The stream reopening after a drop is the signal that the network is back.
 */
public class UserSession internal constructor(
    public val user: UserResponse,
    http: HttpClient,
    auth: AuthSession,
    internal val api: FocusFlowApi,
    database: FocusFlowDatabase,
    internal val clock: ServerClock,
    wallClockMs: () -> Long,
    private val foreground: Flow<Boolean>,
    parent: CoroutineScope,
) {
    internal val scope: CoroutineScope =
        CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))

    private val offline = OfflineTimer(
        store = RoomOfflineTimerStore(database.timerDao(), user.id),
        serverNowMs = clock::serverNow,
        wallClockMs = wallClockMs,
        sync = api::offlineSync,
    )
    internal val mirror: Mirror = Mirror(user.id, database.mirrorDao(), api, clock::serverNow)
    internal val timerRepository: TimerRepository =
        TimerRepository(user.id, database.timerDao(), api, offline, clock) { mirror.cachedSettings()?.longBreakEvery ?: 4 }
    private val captures = CaptureQueue(user.id, database.captureDao(), api, wallClockMs)
    private val coordinator = SyncCoordinator(api, timerRepository, offline, captures, mirror)
    private val stream = EventStream(http, auth, fetchTimer = api::timer, nowMs = wallClockMs)

    private val syncRequests = Channel<Unit>(Channel.CONFLATED)
    private val _syncStatus = MutableStateFlow(SyncStatus.SYNCING)
    public val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    private val _notices = Channel<Notice>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Messages to show once, for a single collector. */
    public val notices: Flow<Notice> = _notices.receiveAsFlow()

    public val pendingCaptures: StateFlow<Int> = captures.pendingCount.stateIn(scope, SharingStarted.Eagerly, 0)

    private val offlineData: StateFlow<OfflineTimerData> =
        timerRepository.offlineData.stateIn(scope, SharingStarted.Eagerly, OfflineTimerData())

    /** Offline sessions the server refused, kept with their local times until dismissed. */
    public val failedSyncs: StateFlow<List<FailedOfflineSync>> =
        offlineData.map { it.failed }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The user's time zone; Istanbul, the server's default, until the settings arrive. */
    public val timeZone: StateFlow<String> =
        mirror.settings.map { it?.timeZone ?: DEFAULT_TIME_ZONE }.stateIn(scope, SharingStarted.Eagerly, DEFAULT_TIME_ZONE)

    init {
        scope.launch { foreground.distinctUntilChanged().collectLatest { visible -> if (visible) runForeground() } }
    }

    /** True while time or captures on this phone have not reached the server yet. */
    public suspend fun hasUnsentWork(): Boolean =
        offline.data().let { it.outbox != null || it.failed.isNotEmpty() } || captures.pendingCount.first() > 0

    /** Runs the reconnect steps now, for a retry button or a pull to refresh. */
    public fun refresh() {
        syncRequests.trySend(Unit)
    }

    /** Stores a line for the Inbox and sends it; without a network it waits on the phone. */
    public suspend fun capture(title: String) {
        val id = captures.enqueue(title)
        scope.launch {
            captures.flush()
            val waiting = captures.isPending(id)
            notify(if (waiting) Notice.CaptureQueued else Notice.CaptureAdded)
            if (!waiting) quietly { mirror.refreshTasks() }
        }
    }

    public fun dismissFailedSync(syncId: String) {
        scope.launch { offline.dismissFailed(syncId) }
    }

    internal fun close() {
        scope.cancel()
    }

    /** Closes and waits, so nothing writes to the database after it is cleared at sign-out. */
    internal suspend fun closeAndJoin() {
        scope.coroutineContext[Job]?.cancelAndJoin()
    }

    internal fun notify(notice: Notice) {
        _notices.trySend(notice)
    }

    /**
     * Runs an online-only edit; true when it went through. A failure becomes a notice, and after a
     * conflict [onConflict] loads the current version.
     */
    internal suspend fun edit(onConflict: suspend () -> Unit, block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (_: NetworkException) {
        notify(Notice.NeedsNetwork)
        false
    } catch (e: ApiException) {
        if (e.status == 409 || e.status == 404) {
            notify(Notice.Conflict)
            quietly(onConflict)
        } else {
            notify(Notice.Failed(e.problem.detail))
        }
        false
    }

    internal suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: NetworkException) {
            // The next sync brings the local copy up to date.
        } catch (_: ApiException) {
            // Same.
        }
    }

    private suspend fun runForeground(): Unit = coroutineScope {
        clock.markResyncPending()
        refresh()
        launch { for (request in syncRequests) sync() }
        launch { followStream() }
        launch { coordinator.runPresence(timerRepository.snapshot.map { it?.status }) }
        launch { retryUnsentWork() }
    }

    private suspend fun followStream(): Unit = coroutineScope {
        var offlineMark: Job? = null
        var dropped = false
        stream.events().collect { event ->
            if (event == StreamEvent.Disconnected) {
                dropped = true
                // Servers and proxies close long streams; only a drop that lasts means offline.
                if (offlineMark?.isActive != true) {
                    offlineMark = launch {
                        delay(OFFLINE_AFTER_MS)
                        _syncStatus.value = SyncStatus.OFFLINE
                    }
                }
                return@collect
            }
            offlineMark?.cancel()
            if (event == StreamEvent.Connected && dropped) {
                // Session events sent while the stream was down are not repeated.
                dropped = false
                refresh()
            }
            quietly { coordinator.onStreamEvent(event) }
        }
    }

    /** A command or capture can miss the network while the stream stays up; send those too. */
    private suspend fun retryUnsentWork() {
        while (true) {
            delay(RETRY_UNSENT_MS)
            if (offline.hasOutbox() || captures.pendingCount.first() > 0) refresh()
        }
    }

    private suspend fun sync() {
        if (_syncStatus.value != SyncStatus.OFFLINE) _syncStatus.value = SyncStatus.SYNCING
        _syncStatus.value = try {
            val report = coordinator.reconnect(localDate(clock.serverNow(), timeZone.value))
            if (report.offlineSync.any { it is OfflineFlushOutcome.Synced && it.response.result == OfflineSyncResult.STORED_SEPARATELY }) {
                notify(Notice.OfflineStoredSeparately)
            }
            if (report.online) SyncStatus.SYNCED else SyncStatus.OFFLINE
        } catch (e: CancellationException) {
            throw e
        } catch (_: ApiException) {
            SyncStatus.FAILED
        }
    }

    public companion object {
        public const val DEFAULT_TIME_ZONE: String = "Europe/Istanbul"
        private const val OFFLINE_AFTER_MS = 4_000L
        private const val RETRY_UNSENT_MS = 15_000L
    }
}
