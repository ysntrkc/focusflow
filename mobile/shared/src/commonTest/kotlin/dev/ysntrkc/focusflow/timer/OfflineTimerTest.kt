package dev.ysntrkc.focusflow.timer

import dev.ysntrkc.focusflow.api.ApiException
import dev.ysntrkc.focusflow.api.ApiJson
import dev.ysntrkc.focusflow.api.ApiProblem
import dev.ysntrkc.focusflow.api.NetworkException
import dev.ysntrkc.focusflow.api.generated.OfflineSyncRequest
import dev.ysntrkc.focusflow.api.generated.OfflineSyncResponse
import dev.ysntrkc.focusflow.api.generated.OfflineSyncResult
import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.util.UuidV7
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A store that keeps the serialized form, like the Room outbox, so a "process death" reloads it. */
class SerializedStore : OfflineTimerStore {
    var raw: String? = null
    var failWrites = false

    override suspend fun read(): OfflineTimerData =
        raw?.let { ApiJson.decodeFromString(OfflineTimerData.serializer(), it) } ?: OfflineTimerData()

    override suspend fun write(data: OfflineTimerData) {
        if (failWrites) error("disk full")
        raw = ApiJson.encodeToString(OfflineTimerData.serializer(), data)
    }
}

class OfflineTimerTest {
    private val t0 = parseInstant("2026-12-15T10:00:00Z")
    private var now = t0
    private val store = SerializedStore()
    private val sent = mutableListOf<OfflineSyncRequest>()
    private var respond: (OfflineSyncRequest) -> OfflineSyncResponse = { adopted(it, version = 10) }
    private var commandSeq = 0

    private fun timer() = OfflineTimer(store, { now }, { now }, UuidV7 { now }) { request ->
        sent += request
        respond(request)
    }

    private val offline = timer()

    private fun idle(version: Long = 1) = TimerSnapshot(
        version = version,
        status = TimerStatus.IDLE,
        phase = TimerPhase.FOCUS,
        mode = TimerMode.TIMED,
        cycleIndex = 0,
        focusedSeconds = 0,
        segments = emptyList(),
        serverTime = formatInstant(now),
        suggestedNextPhase = TimerPhase.FOCUS,
    )

    private fun adopted(request: OfflineSyncRequest, version: Long) = OfflineSyncResponse(
        result = OfflineSyncResult.ADOPTED,
        snapshot = idle(version).copy(sessionId = request.live.sessionId),
    )

    private fun command(type: TimerCommandType, mode: TimerMode? = null, duration: Int? = 1_500) = TimerCommand(
        commandId = "019b0000-0000-7000-8000-" + (++commandSeq).toString().padStart(12, '0'),
        expectedVersion = 999,
        type = type,
        sessionId = if (type == TimerCommandType.START) "019b0000-0000-7000-8000-0000000000aa" else null,
        mode = mode,
        durationSeconds = if (type == TimerCommandType.START && mode != TimerMode.FLOW) duration else null,
    )

    private suspend fun run(type: TimerCommandType, mode: TimerMode? = null, duration: Int? = 1_500) =
        offline.applyCommand(idle(), command(type, mode, duration), now, 4)

    @Test
    fun should_queue_commands_and_send_one_frozen_sync_when_back_online() = runTest {
        assertEquals(MachineDecision.APPLIED, run(TimerCommandType.START).decision)
        now += 300_000
        run(TimerCommandType.PAUSE)
        now += 60_000
        val resumed = run(TimerCommandType.RESUME)
        assertEquals(TimerStatus.RUNNING, resumed.snapshot.status)

        now += 60_000
        val outcome = offline.flush()

        val synced = assertIs<OfflineFlushOutcome.Synced>(outcome)
        assertEquals(false, synced.hasMore)
        val payload = sent.single()
        assertEquals(1, payload.baseVersion)
        assertEquals(3, payload.appliedCommandIds.size)
        assertEquals(TimerStatus.RUNNING, payload.live.status)
        assertEquals(2, payload.live.segments.size + 1)
        assertEquals(formatInstant(now), payload.deviceNow)
        assertNull(store.read().outbox)
        assertEquals(OfflineFlushOutcome.Idle, offline.flush())
    }

    @Test
    fun should_resend_the_same_payload_when_the_response_was_lost() = runTest {
        run(TimerCommandType.START)
        now += 120_000
        respond = { throw NetworkException(RuntimeException("timeout")) }
        assertIs<OfflineFlushOutcome.RetryLater>(offline.flush())

        // Work done after the freeze must survive the retry.
        now += 60_000
        run(TimerCommandType.PAUSE)

        respond = { adopted(it, version = 10).copy(snapshot = idle(10).copy(status = TimerStatus.RUNNING, sessionId = it.live.sessionId)) }
        val first = assertIs<OfflineFlushOutcome.Synced>(offline.flush())
        assertEquals(sent[0], sent[1], "the retry must resend the frozen payload unchanged")
        assertTrue(first.hasMore)

        assertIs<OfflineFlushOutcome.Synced>(offline.flush())
        val followUp = sent[2]
        assertNotEquals(sent[0].syncId, followUp.syncId)
        assertEquals(10, followUp.baseVersion)
        assertEquals(1, followUp.appliedCommandIds.size)
        assertEquals(TimerStatus.PAUSED, followUp.live.status)
    }

    @Test
    fun should_resend_the_frozen_payload_after_a_process_death() = runTest {
        run(TimerCommandType.START)
        now += 120_000
        respond = { throw NetworkException(RuntimeException("killed")) }
        offline.flush()

        now += 3_600_000
        respond = { adopted(it, version = 4) }
        assertIs<OfflineFlushOutcome.Synced>(timer().flush())

        assertEquals(2, sent.size)
        assertEquals(sent[0], sent[1])
    }

    @Test
    fun should_move_a_rejected_sync_to_the_failed_slot_and_not_retry_it() = runTest {
        run(TimerCommandType.START)
        now += 600_000
        run(TimerCommandType.FINISH)
        respond = { throw ApiException(422, ApiProblem(code = "OFFLINE_SYNC_REJECTED", detail = "Overlaps")) }

        val rejected = assertIs<OfflineFlushOutcome.Rejected>(offline.flush())

        assertEquals(false, rejected.hasMore)
        val data = store.read()
        assertNull(data.outbox)
        assertEquals("Overlaps", data.failed.single().detail)
        val ranges = OfflineTimer.failedSessionRanges(data.failed.single().payload)
        assertEquals(listOf("2026-12-15T10:00:00Z" to "2026-12-15T10:10:00Z"), ranges.map { it.startedAt to it.endedAt })
        assertEquals(OfflineFlushOutcome.Idle, offline.flush())
        assertEquals(1, sent.size)

        offline.dismissFailed(rejected.failedSync.syncId)
        assertTrue(store.read().failed.isEmpty())
    }

    @Test
    fun should_keep_the_base_version_when_the_sync_was_already_applied() = runTest {
        run(TimerCommandType.START)
        now += 60_000
        respond = { throw NetworkException(RuntimeException("timeout")) }
        offline.flush()
        now += 60_000
        run(TimerCommandType.PAUSE)

        respond = { OfflineSyncResponse(OfflineSyncResult.ALREADY_APPLIED, idle(42)) }
        assertIs<OfflineFlushOutcome.Synced>(offline.flush())
        respond = { adopted(it, 43) }
        offline.flush()

        assertEquals(1, sent.last().baseVersion)
    }

    @Test
    fun should_split_the_continuation_at_the_freeze_when_stored_separately() = runTest {
        run(TimerCommandType.START)
        now += 300_000
        respond = { throw NetworkException(RuntimeException("held")) }
        offline.flush()
        val firstDeviceNow = sent[0].deviceNow

        now += 120_000
        run(TimerCommandType.PAUSE)
        respond = { OfflineSyncResponse(OfflineSyncResult.STORED_SEPARATELY, idle(5)) }
        offline.flush()
        offline.flush()

        val second = sent.last()
        assertEquals(TimerStatus.PAUSED, second.live.status)
        assertNotEquals(sent[0].live.sessionId, second.live.sessionId)
        assertEquals(firstDeviceNow, second.live.startedAt)
        assertEquals(firstDeviceNow, second.live.segments.single().startedAt)
        assertEquals(formatInstant(t0 + 420_000), second.live.segments.single().endedAt)
    }

    @Test
    fun should_keep_the_attendance_cutoff_inside_a_split_flow() = runTest {
        run(TimerCommandType.START, mode = TimerMode.FLOW)
        now += 300_000
        respond = { throw NetworkException(RuntimeException("timeout")) }
        offline.flush()
        val freeze = parseInstant(sent[0].deviceNow)

        // The flow reaches its 3 h cap before the retry, with no command after the start.
        now = t0 + 4 * 3_600_000
        offline.expire(now)
        respond = { OfflineSyncResponse(OfflineSyncResult.STORED_SEPARATELY, idle(5)) }
        offline.flush()
        offline.flush()

        val continuation = sent.last().sessions.single()
        assertEquals(formatInstant(freeze), continuation.startedAt)
        assertEquals(SessionOutcome.AUTO_COMPLETED, continuation.outcome)
        assertEquals(formatInstant(freeze), continuation.attendedUntil)
    }

    @Test
    fun should_end_an_offline_flow_at_the_cap_as_auto_completed_with_the_last_command_cutoff() = runTest {
        run(TimerCommandType.START, mode = TimerMode.FLOW)
        now += 3_600_000
        run(TimerCommandType.PAUSE)
        now += 60_000
        run(TimerCommandType.RESUME)
        val resumedAt = now

        now = t0 + 4 * 3_600_000
        val expiry = offline.expire(now)

        assertEquals(SessionOutcome.AUTO_COMPLETED, expiry?.storedSession?.outcome)
        assertEquals(TimerMachine.computeSuggestedBreakSeconds(expiry!!.storedSession!!.focusedSeconds), expiry.snapshot.suggestedBreakSeconds)
        val session = store.read().outbox!!.sessions.single()
        assertEquals(SessionOutcome.AUTO_COMPLETED, session.outcome)
        assertEquals(formatInstant(resumedAt), session.attendedUntil)
    }

    @Test
    fun should_upload_a_timed_session_that_ran_out_offline_as_completed() = runTest {
        run(TimerCommandType.START, duration = 1_500)
        now += 3_600_000

        offline.flush()

        val session = sent.single().sessions.single()
        assertEquals(SessionOutcome.COMPLETED, session.outcome)
        assertNull(session.attendedUntil)
        assertEquals(formatInstant(t0 + 1_500_000), session.endedAt)
        assertEquals(TimerStatus.IDLE, sent.single().live.status)
    }

    @Test
    fun should_keep_an_online_timer_that_runs_out_without_a_network() = runTest {
        val running = TimerMachine.snapshotAt(
            TimerMachine.apply(TimerMachine.stateFromSnapshot(idle(), now), command(TimerCommandType.START).copy(expectedVersion = 1), now, 4).state,
            now,
        )
        now += 1_500_000

        val expiry = offline.expire(now, running)

        // Nobody was watching the phone, so the machine says AUTO_COMPLETED; a timed session
        // still uploads as COMPLETED (§3.12).
        assertEquals(SessionOutcome.AUTO_COMPLETED, expiry?.storedSession?.outcome)
        assertEquals(SessionOutcome.COMPLETED, store.read().outbox?.sessions?.single()?.outcome)
    }

    @Test
    fun should_fail_loudly_and_send_nothing_when_storage_fails() = runTest {
        store.failWrites = true
        assertFailsWith<IllegalStateException> { run(TimerCommandType.START) }

        store.failWrites = false
        run(TimerCommandType.START)
        store.failWrites = true
        assertIs<OfflineFlushOutcome.RetryLater>(offline.flush())
        assertTrue(sent.isEmpty())
    }

    @Test
    fun should_refuse_to_queue_exclude() = runTest {
        assertFailsWith<IllegalArgumentException> { run(TimerCommandType.EXCLUDE) }
    }
}
