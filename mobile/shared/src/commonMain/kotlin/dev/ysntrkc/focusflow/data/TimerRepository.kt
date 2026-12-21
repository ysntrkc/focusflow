package dev.ysntrkc.focusflow.data

import dev.ysntrkc.focusflow.api.ApiException
import dev.ysntrkc.focusflow.api.ApiJson
import dev.ysntrkc.focusflow.api.FocusFlowApi
import dev.ysntrkc.focusflow.api.NetworkException
import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.data.db.TimerDao
import dev.ysntrkc.focusflow.data.db.TimerSnapshotEntity
import dev.ysntrkc.focusflow.timer.MachineDecision
import dev.ysntrkc.focusflow.timer.OfflineTimer
import dev.ysntrkc.focusflow.timer.OfflineTimerData
import dev.ysntrkc.focusflow.timer.ServerClock
import dev.ysntrkc.focusflow.timer.TimerMachine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

public sealed interface CommandOutcome {
    /** The server applied it. */
    public data class Applied(val snapshot: TimerSnapshot) : CommandOutcome

    /** No network: applied on the device and queued for offline sync. */
    public data class Queued(val snapshot: TimerSnapshot) : CommandOutcome

    /** Refused, by the server ([error]) or by the local machine ([decision]); [snapshot] is the state to show. */
    public data class Refused(
        val snapshot: TimerSnapshot?,
        val decision: MachineDecision?,
        val error: ApiException?,
    ) : CommandOutcome
}

/**
 * The timer as the phone sees it: the latest server snapshot, or the local offline timer while
 * an outbox exists (commands then stay local until offline sync reconciles, as on the web).
 */
public class TimerRepository(
    private val userId: String,
    private val dao: TimerDao,
    private val api: FocusFlowApi,
    private val offline: OfflineTimer,
    private val clock: ServerClock,
    private val longBreakEvery: suspend () -> Int,
) {
    private val ingestLock = Mutex()

    /** The snapshot to show; a local timer is evaluated at the time of emission. */
    public val snapshot: Flow<TimerSnapshot?> =
        combine(dao.observeSnapshot(userId), dao.observeOffline(userId)) { server, local ->
            val outbox = local?.let { RoomOfflineTimerStore.decode(it.json).outbox }
            if (outbox != null) {
                TimerMachine.snapshotAt(outbox.state, clock.serverNow())
            } else {
                server?.let(::decode)
            }
        }

    /** The offline outbox and the syncs the server refused. */
    public val offlineData: Flow<OfflineTimerData> =
        dao.observeOffline(userId).map { row -> row?.let { RoomOfflineTimerStore.decode(it.json) } ?: OfflineTimerData() }

    public suspend fun serverSnapshot(): TimerSnapshot? = dao.snapshot(userId)?.let(::decode)

    /** Stores a snapshot from the event stream or a response; older versions are ignored. */
    public suspend fun ingest(snapshot: TimerSnapshot, replaceClockSamples: Boolean = false) {
        clock.recordSample(snapshot.serverTime, replace = replaceClockSamples)
        ingestLock.withLock {
            val current = dao.snapshot(userId)
            if (current == null || snapshot.version >= current.version) {
                dao.putSnapshot(TimerSnapshotEntity(userId, snapshot.version, ApiJson.encodeToString(TimerSnapshot.serializer(), snapshot)))
            }
        }
    }

    /** Reads `GET /timer`; throws [NetworkException] when offline. */
    public suspend fun refresh(): TimerSnapshot = api.timer().also { ingest(it) }

    public suspend fun send(command: TimerCommand): CommandOutcome {
        if (offline.hasOutbox()) return applyLocally(command)
        return try {
            CommandOutcome.Applied(api.sendTimerCommand(command).also { ingest(it) })
        } catch (e: NetworkException) {
            applyLocally(command)
        } catch (e: ApiException) {
            e.problem.snapshot?.let { ingest(it) }
            CommandOutcome.Refused(e.problem.snapshot ?: serverSnapshot(), null, e)
        }
    }

    /**
     * Asks for the result of a phase that reached zero. Without a network the local timer ends it,
     * starting from [shown] when nothing is queued yet.
     */
    public suspend fun expire(shown: TimerSnapshot) {
        if (offline.hasOutbox()) {
            offline.expire(clock.serverNow())
            return
        }
        try {
            refresh()
        } catch (_: NetworkException) {
            offline.expire(clock.serverNow(), baseSnapshot = shown)
        }
    }

    private suspend fun applyLocally(command: TimerCommand): CommandOutcome {
        val base = serverSnapshot() ?: TimerMachine.snapshotAt(TimerMachine.initialState(), clock.serverNow())
        val result = offline.applyCommand(base, command, clock.serverNow(), longBreakEvery())
        return if (result.decision == MachineDecision.APPLIED) {
            CommandOutcome.Queued(result.snapshot)
        } else {
            CommandOutcome.Refused(result.snapshot, result.decision, null)
        }
    }

    private fun decode(entity: TimerSnapshotEntity): TimerSnapshot? =
        runCatching { ApiJson.decodeFromString(TimerSnapshot.serializer(), entity.json) }.getOrNull()
}
