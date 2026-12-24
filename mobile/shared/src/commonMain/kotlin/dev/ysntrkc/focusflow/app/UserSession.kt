package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.ApiException
import dev.ysntrkc.focusflow.api.AuthSession
import dev.ysntrkc.focusflow.api.EventStream
import dev.ysntrkc.focusflow.api.FocusFlowApi
import dev.ysntrkc.focusflow.api.NetworkException
import dev.ysntrkc.focusflow.api.StreamEvent
import dev.ysntrkc.focusflow.api.generated.OfflineSyncResult
import dev.ysntrkc.focusflow.api.generated.PushConfigResponse
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.SettingsResponse
import dev.ysntrkc.focusflow.api.generated.TaskResponse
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
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How the local copy stands against the server. */
public enum class SyncStatus { SYNCING, SYNCED, OFFLINE, FAILED }

/**
 * Everything one signed-in user works with. While the app is visible or the timer service runs it
 * keeps the event stream open, pings presence and runs the reconnect steps of §3.13. The stream
 * reopening after a drop is the signal that the network is back.
 */
public class UserSession internal constructor(
    public val user: UserResponse,
    http: HttpClient,
    auth: AuthSession,
    internal val api: FocusFlowApi,
    database: FocusFlowDatabase,
    internal val clock: ServerClock,
    wallClockMs: () -> Long,
    private val visible: StateFlow<Boolean>,
    service: Flow<Boolean>,
    finishedStore: FinishedFocusStore,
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
    /** The timer, its commands and what runs at zero. */
    public val timer: TimerController =
        TimerController(timerRepository, clock, scope, ::notify, { mirror.cachedSettings()?.focusMinutes ?: DEFAULT_FOCUS_MINUTES })
    private val captures = CaptureQueue(user.id, database.captureDao(), api, wallClockMs)
    private val coordinator = SyncCoordinator(api, timerRepository, offline, captures, mirror)
    private val stream = EventStream(http, auth, fetchTimer = api::timer, nowMs = wallClockMs)

    private val networks = MutableStateFlow(0)
    private val syncRequests = Channel<Unit>(Channel.CONFLATED)
    private val _syncStatus = MutableStateFlow(SyncStatus.SYNCING)
    public val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    private val _notices = Channel<Notice>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Messages to show once, for a single collector. */
    public val notices: Flow<Notice> = _notices.receiveAsFlow()

    private val _backgroundNudges = Channel<Int>(Channel.CONFLATED)

    /** Flow reminders (focused minutes) that came up with the app out of sight, for a notification. */
    public val backgroundNudges: Flow<Int> = _backgroundNudges.receiveAsFlow()

    public val pendingCaptures: StateFlow<Int> = captures.pendingCount.stateIn(scope, SharingStarted.Eagerly, 0)

    private val offlineData: StateFlow<OfflineTimerData> =
        timerRepository.offlineData.stateIn(scope, SharingStarted.Eagerly, OfflineTimerData())

    /** Offline sessions the server refused, kept with their local times until dismissed. */
    public val failedSyncs: StateFlow<List<FailedOfflineSync>> =
        offlineData.map { it.failed }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The user's time zone; Istanbul, the server's default, until the settings arrive. */
    public val timeZone: StateFlow<String> =
        mirror.settings.map { it?.timeZone ?: DEFAULT_TIME_ZONE }.stateIn(scope, SharingStarted.Eagerly, DEFAULT_TIME_ZONE)

    /** The user's settings; null until they are read. */
    public val settings: StateFlow<SettingsResponse?> = mirror.settings.stateIn(scope, SharingStarted.Eagerly, null)

    /** Every task that was not deleted, done and dropped ones included; null until they are read. */
    public val tasks: StateFlow<List<TaskResponse>?> = mirror.tasks.stateIn(scope, SharingStarted.Eagerly, null)

    /** The last 62 days; null until they are read. */
    public val sessions: StateFlow<List<SessionResponse>?> = mirror.sessions.stateIn(scope, SharingStarted.Eagerly, null)

    /** The user's local date (`yyyy-MM-dd`); it moves on at their midnight. */
    public val today: StateFlow<String> = timeZone.flatMapLatest(::days)
        .stateIn(scope, SharingStarted.Eagerly, localDate(clock.serverNow(), DEFAULT_TIME_ZONE))

    /** Task ids planned for [today] in order; null until that plan is read. */
    public val plannedToday: StateFlow<List<String>?> =
        today.flatMapLatest(mirror::dayPlan).map { it?.taskIds }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Today's first open task, one tap away from focus; null when there is none or it is not read yet. */
    public val nextTask: Flow<TaskResponse?> = combine(plannedToday, tasks, today) { planned, tasks, date ->
        if (planned == null || tasks == null) null else todayPlan(planned, tasks, date).next
    }

    public val dayTasks: DayTasks = DayTasks(api, mirror, scope, { today.value }, ::edit)

    public val sessionEdits: SessionEdits = SessionEdits(api, mirror, scope, ::attempt, ::quietly, ::notify)

    private val finishedFocus = FinishedFocusTracker(
        timer.snapshot,
        sessions,
        timer::distractionsIn,
        timer::isFiveMinuteStart,
        refresh = {
            quietly {
                mirror.refreshSessions()
                mirror.refreshTasks()
            }
        },
        scope,
        finishedStore,
        visible = { visible.value },
    )

    /** The focus that just ended, until [dismissFinishedFocus]. */
    public val finished: StateFlow<FinishedFocus?> = finishedFocus.finished

    init {
        scope.launch {
            combine(visible, service) { seen, running -> seen || running }.distinctUntilChanged()
                .collectLatest { awake -> if (awake) runAwake() }
        }
    }

    /** True while something here still has to be sent; offline sessions the server refused do not count. */
    public val unsentWork: Flow<Boolean> =
        combine(timerRepository.offlineData, captures.pendingCount) { offline, waiting -> offline.outbox != null || waiting > 0 }
            .distinctUntilChanged()

    /**
     * One run of the reconnect steps with the app closed; true when the server was reached. It belongs
     * to this session: signing out stops it before the rows are cleared, and the caller gets false.
     */
    public suspend fun syncNow(): Boolean {
        val run = scope.async {
            clock.markResyncPending()
            sync()
            syncStatus.value == SyncStatus.SYNCED
        }
        return try {
            run.await()
        } catch (_: CancellationException) {
            run.cancel()
            currentCoroutineContext().ensureActive()
            false
        }
    }

    /** The old connection may hang without an error after a change of network, so the stream starts over. */
    internal fun networkReturned() {
        networks.value += 1
        refresh()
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

    /** As [capture], for a dialog outside the app: true when the server has it, false when it waits here. */
    public suspend fun captureOutside(title: String): Boolean {
        val id = captures.enqueue(title)
        val sending = scope.launch {
            captures.flush()
            quietly { mirror.refreshTasks() }
        }
        withTimeoutOrNull(CAPTURE_WAIT_MS) { sending.join() }
        return !captures.isPending(id)
    }

    /** The Firebase project behind the server's phone messages; null when it sends none. */
    public suspend fun pushConfig(): PushConfigResponse? = api.pushConfig()

    /** Where the server reaches this phone about changes made on other devices. */
    public suspend fun registerPush(installationId: String): Unit = api.registerPush(installationId)

    public suspend fun unregisterPush(): Unit = api.unregisterPush()

    public fun dismissFinishedFocus(): Unit = finishedFocus.dismiss()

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
        when {
            visible.value -> _notices.trySend(notice)
            notice is Notice.FlowNudge -> _backgroundNudges.trySend(notice.minutes)
            // The notification already shows the state that stands; later the message would be stale.
            notice == Notice.TimerConflict -> Unit
            else -> _notices.trySend(notice)
        }
    }

    /** Runs an online-only edit; true when it went through. A failure becomes a notice. */
    internal suspend fun edit(onConflict: suspend () -> Unit, block: suspend () -> Unit): Boolean {
        val failure = attempt(onConflict, block) ?: return true
        notify(failure)
        return false
    }

    /** As [edit], but returns what went wrong. After a conflict [onConflict] loads the current version. */
    internal suspend fun attempt(onConflict: suspend () -> Unit, block: suspend () -> Unit): Notice? = try {
        block()
        null
    } catch (_: NetworkException) {
        Notice.NeedsNetwork
    } catch (e: ApiException) {
        if (e.status == 409 || e.status == 404) {
            quietly(onConflict)
            Notice.Conflict
        } else {
            Notice.Failed(e.problem.detail)
        }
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

    private suspend fun runAwake(): Unit = coroutineScope {
        clock.markResyncPending()
        refresh()
        // Opening the app while the service runs refreshes the copy as well.
        launch { visible.drop(1).collect { if (it) refresh() } }
        launch { for (request in syncRequests) sync() }
        launch { networks.collectLatest { followStream() } }
        launch { coordinator.runPresence(timerRepository.snapshot.map { it?.status }) }
        launch { retryUnsentWork() }
        launch { timer.runWhileAwake() }
        launch { today.drop(1).collect { refresh() } }
    }

    /** The clock may be corrected or the phone may sleep, so the date is checked every minute. */
    private fun days(timeZone: String): Flow<String> = flow {
        while (true) {
            emit(localDate(clock.serverNow(), timeZone))
            delay(MINUTE_MS)
        }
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
        public const val DEFAULT_FOCUS_MINUTES: Int = 25
        private const val CAPTURE_WAIT_MS = 4_000L
        private const val MINUTE_MS = 60_000L
        private const val OFFLINE_AFTER_MS = 4_000L
        private const val RETRY_UNSENT_MS = 15_000L
    }
}
