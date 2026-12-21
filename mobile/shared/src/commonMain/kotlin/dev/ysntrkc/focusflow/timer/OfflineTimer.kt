package dev.ysntrkc.focusflow.timer

import dev.ysntrkc.focusflow.api.ApiException
import dev.ysntrkc.focusflow.api.generated.OfflineSession
import dev.ysntrkc.focusflow.api.generated.OfflineSyncRequest
import dev.ysntrkc.focusflow.api.generated.OfflineSyncResponse
import dev.ysntrkc.focusflow.api.generated.OfflineSyncResult
import dev.ysntrkc.focusflow.api.generated.SegmentResponse
import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.util.UuidV7
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/*
 * The offline timer of design §3.3 rule 9 and §3.8, ported from web/src/timer/offline.ts.
 *
 * A command that fails with a network error is applied to a local copy of the machine and
 * queued. On reconnect one POST /timer/offline-sync carries the finished sessions and the live
 * state. The payload is frozen under its syncId before it is sent and resent unchanged after a
 * process death; a 200 clears exactly what that sync carried; OFFLINE_SYNC_REJECTED moves it to
 * the failed slot, shown as "Çevrimdışı oturum kaydedilemedi" with the local times.
 */

@Serializable
public data class FrozenOfflineSync(
    val payload: OfflineSyncRequest,
    val carriedCommandIds: List<String>,
    val carriedSessionIds: List<String>,
    val carriedStateVersion: Long,
)

@Serializable
public data class FailedOfflineSync(
    val syncId: String,
    val failedAt: String,
    val detail: String?,
    val payload: OfflineSyncRequest,
)

@Serializable
public data class OfflineTimerOutbox(
    val baseVersion: Long,
    val state: TimerMachineState,
    val appliedCommandIds: List<String>,
    val commands: List<TimerCommand>,
    val sessions: List<OfflineSession>,
    val pendingSync: FrozenOfflineSync?,
)

@Serializable
public data class OfflineTimerData(
    val outbox: OfflineTimerOutbox? = null,
    val failed: List<FailedOfflineSync> = emptyList(),
)

/** Durable storage for one user's [OfflineTimerData]; `write` must be atomic and throw on failure. */
public interface OfflineTimerStore {
    public suspend fun read(): OfflineTimerData

    public suspend fun write(data: OfflineTimerData)
}

public data class OfflineCommandResult(
    val decision: MachineDecision,
    val snapshot: TimerSnapshot,
    val storedSession: StoredSession?,
)

public data class OfflineExpiry(val snapshot: TimerSnapshot, val storedSession: StoredSession?)

public sealed interface OfflineFlushOutcome {
    public data object Idle : OfflineFlushOutcome

    public data class Synced(val response: OfflineSyncResponse, val hasMore: Boolean) : OfflineFlushOutcome

    public data class Rejected(val failedSync: FailedOfflineSync, val hasMore: Boolean) : OfflineFlushOutcome

    public data class RetryLater(val error: Throwable) : OfflineFlushOutcome
}

public data class FailedSessionRange(val id: String, val startedAt: String, val endedAt: String)

/**
 * @param serverNowMs server time (`ServerClock.serverNow`).
 * @param wallClockMs the device clock, only for the failed slot's timestamp.
 * @param sync sends the payload (`FocusFlowApi.offlineSync`).
 */
public class OfflineTimer(
    private val store: OfflineTimerStore,
    private val serverNowMs: () -> Long,
    private val wallClockMs: () -> Long,
    private val ids: UuidV7 = UuidV7(),
    private val sync: suspend (OfflineSyncRequest) -> OfflineSyncResponse,
) {
    /** Guards every read-modify-write of the store. */
    private val outboxLock = Mutex()

    /** At most one sync in flight. */
    private val syncLock = Mutex()

    public suspend fun data(): OfflineTimerData = outboxLock.withLock { store.read() }

    public suspend fun hasOutbox(): Boolean = data().outbox != null

    /** Applies [command] locally after it failed with a network error. EXCLUDE is online only. */
    public suspend fun applyCommand(
        baseSnapshot: TimerSnapshot,
        command: TimerCommand,
        nowMs: Long,
        longBreakEvery: Int,
    ): OfflineCommandResult {
        require(command.type != TimerCommandType.EXCLUDE) { "EXCLUDE is online only and cannot be queued offline" }
        return outboxLock.withLock {
            val data = store.read()
            val hadOutbox = data.outbox != null
            var outbox = data.outbox ?: newOutbox(baseSnapshot, nowMs)

            val expiry = TimerMachine.expire(outbox.state, nowMs)
            outbox = outbox.copy(
                state = expiry.state,
                sessions = outbox.sessions + listOfNotNull(expiry.storedSession?.let(::toOfflineSession)),
            )

            val localCommand = command.copy(expectedVersion = outbox.state.version)
            val result = TimerMachine.apply(outbox.state, localCommand, nowMs, longBreakEvery)

            if (result.decision == MachineDecision.APPLIED) {
                outbox = outbox.copy(
                    state = result.state,
                    appliedCommandIds = if (command.commandId in outbox.appliedCommandIds) {
                        outbox.appliedCommandIds
                    } else {
                        outbox.appliedCommandIds + command.commandId
                    },
                    commands = outbox.commands + localCommand,
                    sessions = outbox.sessions + listOfNotNull(result.storedSession?.let(::toOfflineSession)),
                )
                store.write(data.copy(outbox = outbox))
                return@withLock OfflineCommandResult(
                    MachineDecision.APPLIED,
                    TimerMachine.snapshotAt(outbox.state, nowMs),
                    result.storedSession,
                )
            }

            if (hadOutbox && expiry.decision == MachineDecision.APPLIED) store.write(data.copy(outbox = outbox))
            OfflineCommandResult(result.decision, TimerMachine.snapshotAt(outbox.state, nowMs), expiry.storedSession)
        }
    }

    /**
     * Ends a local timer that ran out. With no outbox, [baseSnapshot] (the last server snapshot)
     * starts one, so an online timer that reaches zero without a network is kept.
     */
    public suspend fun expire(nowMs: Long, baseSnapshot: TimerSnapshot? = null): OfflineExpiry? = outboxLock.withLock {
        val data = store.read()
        val outbox = data.outbox ?: baseSnapshot?.let { newOutbox(it, nowMs) } ?: return@withLock null
        val expiry = TimerMachine.expire(outbox.state, nowMs)
        if (expiry.decision != MachineDecision.APPLIED) return@withLock null
        val next = outbox.copy(
            state = expiry.state,
            sessions = outbox.sessions + listOfNotNull(expiry.storedSession?.let(::toOfflineSession)),
        )
        store.write(data.copy(outbox = next))
        OfflineExpiry(TimerMachine.snapshotAt(next.state, nowMs), expiry.storedSession)
    }

    public suspend fun dismissFailed(syncId: String) {
        outboxLock.withLock {
            val data = store.read()
            val next = data.failed.filterNot { it.syncId == syncId }
            if (next.size != data.failed.size) store.write(data.copy(failed = next))
        }
    }

    /** Sends the outbox once. Call again while the outcome says `hasMore`. */
    public suspend fun flush(): OfflineFlushOutcome = syncLock.withLock {
        val frozen = try {
            freeze() ?: return@withLock OfflineFlushOutcome.Idle
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withLock OfflineFlushOutcome.RetryLater(e)
        }

        val response = try {
            sync(frozen.payload)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withLock if (isRejected(e)) reject(frozen, e as ApiException) else OfflineFlushOutcome.RetryLater(e)
        }

        try {
            outboxLock.withLock {
                val latest = store.read()
                val outbox = latest.outbox
                if (outbox == null || outbox.pendingSync?.payload?.syncId != frozen.payload.syncId) {
                    return@withLock OfflineFlushOutcome.Idle
                }
                val nextBase = if (response.result == OfflineSyncResult.ADOPTED) response.snapshot.version else outbox.baseVersion
                val next = clearCarried(outbox, frozen, nextBase, splitCutoffMs(frozen, response))
                store.write(latest.copy(outbox = next))
                OfflineFlushOutcome.Synced(response, hasMore = next != null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OfflineFlushOutcome.RetryLater(e)
        }
    }

    /** Returns the pending payload, freezing a new one when none is pending. */
    private suspend fun freeze(): FrozenOfflineSync? = outboxLock.withLock {
        val data = store.read()
        val outbox = data.outbox ?: return@withLock null
        outbox.pendingSync?.let { return@withLock it }

        val deviceNowMs = maxOf(serverNowMs(), latestTimestamp(outbox))
        val expiry = TimerMachine.expire(outbox.state, deviceNowMs)
        val sessions = outbox.sessions + listOfNotNull(expiry.storedSession?.let(::toOfflineSession))
        val payload = OfflineSyncRequest(
            syncId = ids.next(),
            baseVersion = outbox.baseVersion,
            appliedCommandIds = outbox.appliedCommandIds,
            deviceNow = formatInstant(deviceNowMs),
            sessions = sessions,
            live = TimerMachine.liveState(expiry.state),
        )
        val frozen = FrozenOfflineSync(
            payload = payload,
            carriedCommandIds = outbox.appliedCommandIds,
            carriedSessionIds = sessions.map { it.id },
            carriedStateVersion = expiry.state.version,
        )
        store.write(data.copy(outbox = outbox.copy(state = expiry.state, sessions = sessions, pendingSync = frozen)))
        frozen
    }

    private suspend fun reject(frozen: FrozenOfflineSync, error: ApiException): OfflineFlushOutcome {
        val failed = FailedOfflineSync(
            syncId = frozen.payload.syncId,
            failedAt = formatInstant(wallClockMs()),
            detail = error.problem.detail,
            payload = frozen.payload,
        )
        return try {
            outboxLock.withLock {
                val latest = store.read()
                val outbox = latest.outbox
                if (outbox == null || outbox.pendingSync?.payload?.syncId != frozen.payload.syncId) {
                    return@withLock OfflineFlushOutcome.Idle
                }
                val nextFailed = if (latest.failed.any { it.syncId == failed.syncId }) latest.failed else latest.failed + failed
                val next = clearCarried(outbox, frozen, null, null)
                store.write(OfflineTimerData(outbox = next, failed = nextFailed))
                OfflineFlushOutcome.Rejected(failed, hasMore = next != null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OfflineFlushOutcome.RetryLater(e)
        }
    }

    private fun newOutbox(base: TimerSnapshot, nowMs: Long) = OfflineTimerOutbox(
        baseVersion = base.version,
        state = TimerMachine.stateFromSnapshot(base, nowMs),
        appliedCommandIds = emptyList(),
        commands = emptyList(),
        sessions = emptyList(),
        pendingSync = null,
    )

    /**
     * Removes what [frozen] carried. When the server did not adopt the live focus, the work done on
     * the device after the freeze continues as a new session that starts at [splitCutoffMs], so
     * focus time already sent is never sent twice.
     */
    private fun clearCarried(
        latest: OfflineTimerOutbox,
        frozen: FrozenOfflineSync,
        nextBaseVersion: Long?,
        splitCutoffMs: Long?,
    ): OfflineTimerOutbox? {
        val carriedCommands = frozen.carriedCommandIds.toSet()
        val carriedSessions = frozen.carriedSessionIds.toSet()
        val remainingCommandIds = latest.appliedCommandIds.filterNot { it in carriedCommands }
        val remainingCommands = latest.commands.filterNot { it.commandId in carriedCommands }
        var remainingSessions = latest.sessions.filterNot { it.id in carriedSessions }
        var nextState = latest.state

        val hasNewWork = remainingCommandIds.isNotEmpty() || remainingSessions.isNotEmpty() ||
            latest.state.version > frozen.carriedStateVersion
        if (!hasNewWork) return null

        val live = frozen.payload.live
        val frozenSessionId = live.sessionId
        if (splitCutoffMs != null && live.status != TimerStatus.IDLE && live.phase == TimerPhase.FOCUS && frozenSessionId != null) {
            remainingSessions = remainingSessions.flatMap { session ->
                if (session.id != frozenSessionId) return@flatMap listOf(session)
                val clipped = clipSegmentsAfter(session.segments, splitCutoffMs)
                if (clipped.isEmpty() || TimerMachine.totalSegmentsDurationMs(clipped) < MINIMUM_FOCUS_MS) {
                    return@flatMap emptyList()
                }
                val firstStartMs = parseInstant(clipped.first().startedAt)
                val lastEndMs = parseInstant(clipped.last().endedAt)
                val endedMs = parseInstantOrNull(session.endedAt)
                val startedMs = maxOf(firstStartMs, splitCutoffMs)
                listOf(
                    session.copy(
                        id = ids.next(),
                        startedAt = formatInstant(startedMs),
                        // The api rejects an attendance cutoff before the session's start.
                        attendedUntil = parseInstantOrNull(session.attendedUntil)?.let { formatInstant(maxOf(it, startedMs)) },
                        endedAt = formatInstant(if (endedMs != null && endedMs >= lastEndMs) endedMs else lastEndMs),
                        segments = clipped,
                    ),
                )
            }

            val active = nextState.active
            if (active != null && active.id == frozenSessionId) {
                val clippedClosed = clipSegmentsAfter(active.closedSegments, splitCutoffMs)
                val nextSegmentStartMs = active.segmentStartedAtMs?.let { maxOf(it, splitCutoffMs) }
                val endsAt = nextState.endsAtMs
                val hasOpenSegment = nextState.status == TimerStatus.RUNNING && nextSegmentStartMs != null &&
                    (endsAt == null || nextSegmentStartMs < endsAt)
                nextState = if (clippedClosed.isEmpty() && !hasOpenSegment) {
                    nextState.copy(
                        status = TimerStatus.IDLE,
                        active = null,
                        endsAtMs = null,
                        pausedRemainingMs = null,
                        lastSeenAtMs = null,
                    )
                } else {
                    nextState.copy(
                        active = active.copy(
                            id = ids.next(),
                            startedAtMs = maxOf(active.startedAtMs, splitCutoffMs),
                            segmentStartedAtMs = if (hasOpenSegment) nextSegmentStartMs else null,
                            closedSegments = clippedClosed,
                        ),
                        lastSeenAtMs = nextState.lastSeenAtMs?.let { maxOf(it, splitCutoffMs) },
                        // A flow's cap uses the last command as its attendance cutoff (§3.12).
                        lastCommandAtMs = nextState.lastCommandAtMs?.let { maxOf(it, splitCutoffMs) },
                    )
                }
            }

            if (remainingSessions.isEmpty() && nextState.status == TimerStatus.IDLE) return null
        }

        return OfflineTimerOutbox(
            baseVersion = nextBaseVersion ?: latest.baseVersion,
            state = nextState,
            appliedCommandIds = remainingCommandIds,
            commands = remainingCommands,
            sessions = remainingSessions,
            pendingSync = null,
        )
    }

    public companion object {
        /** Local time ranges of a rejected payload, for the failed-sync notice and History. */
        public fun failedSessionRanges(payload: OfflineSyncRequest): List<FailedSessionRange> {
            val ranges = payload.sessions.map { FailedSessionRange(it.id, it.startedAt, it.endedAt) }
            val live = payload.live
            val liveId = live.sessionId
            val liveStart = live.startedAt
            return if (live.status != TimerStatus.IDLE && live.phase == TimerPhase.FOCUS && liveId != null && liveStart != null) {
                ranges + FailedSessionRange(liveId, liveStart, payload.deviceNow)
            } else {
                ranges
            }
        }

        internal fun toOfflineSession(stored: StoredSession): OfflineSession {
            // The server accepts an offline AUTO_COMPLETED only for a flow that reached its cap
            // (§3.12); a timed session that ran out on the device uploads as COMPLETED.
            val flowCap = stored.outcome == SessionOutcome.AUTO_COMPLETED && stored.mode == TimerMode.FLOW
            return OfflineSession(
                id = stored.id,
                startedAt = stored.startedAt,
                endedAt = stored.endedAt,
                outcome = when {
                    flowCap -> SessionOutcome.AUTO_COMPLETED
                    stored.outcome == SessionOutcome.INTERRUPTED -> SessionOutcome.INTERRUPTED
                    else -> SessionOutcome.COMPLETED
                },
                attendedUntil = if (flowCap) stored.attendedUntil else null,
                mode = stored.mode,
                intent = stored.intent,
                segments = stored.segments,
            )
        }

        private fun isRejected(error: Throwable): Boolean =
            error is ApiException && error.status == 422 &&
                (error.problem.code == null || error.problem.code == "OFFLINE_SYNC_REJECTED")

        private fun latestTimestamp(outbox: OfflineTimerOutbox): Long {
            var latest = 0L
            outbox.sessions.forEach { s -> parseInstantOrNull(s.endedAt)?.let { latest = maxOf(latest, it) } }
            outbox.state.active?.let { active ->
                latest = maxOf(latest, active.startedAtMs)
                active.segmentStartedAtMs?.let { latest = maxOf(latest, it) }
                active.closedSegments.forEach { seg -> parseInstantOrNull(seg.endedAt)?.let { latest = maxOf(latest, it) } }
            }
            return latest
        }

        private fun clipSegmentsAfter(segments: List<SegmentResponse>, cutoffMs: Long): List<SegmentResponse> =
            segments.mapNotNull { segment ->
                val startMs = parseInstantOrNull(segment.startedAt) ?: return@mapNotNull null
                val endMs = parseInstantOrNull(segment.endedAt) ?: return@mapNotNull null
                if (endMs <= cutoffMs) return@mapNotNull null
                val nextStartMs = maxOf(startMs, cutoffMs)
                if (endMs <= nextStartMs) null else segment.copy(startedAt = formatInstant(nextStartMs), endedAt = formatInstant(endMs))
            }

        private fun splitCutoffMs(frozen: FrozenOfflineSync, response: OfflineSyncResponse): Long? {
            val live = frozen.payload.live
            val frozenSessionId = live.sessionId
            if (live.status == TimerStatus.IDLE || live.phase != TimerPhase.FOCUS || frozenSessionId == null) return null
            val deviceNowMs = parseInstantOrNull(frozen.payload.deviceNow) ?: return null
            val endsAtMs = parseInstantOrNull(live.endsAt)
            if (response.result == OfflineSyncResult.ADOPTED) {
                if (response.snapshot.sessionId == frozenSessionId) return null
                if (response.snapshot.lastCompletedSessionId == frozenSessionId && endsAtMs != null) return endsAtMs
            }
            return if (endsAtMs != null && endsAtMs < deviceNowMs) endsAtMs else deviceNowMs
        }
    }
}
