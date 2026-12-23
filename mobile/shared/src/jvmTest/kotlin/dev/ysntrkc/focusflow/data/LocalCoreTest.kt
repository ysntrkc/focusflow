package dev.ysntrkc.focusflow.data

import androidx.room3.Room
import dev.ysntrkc.focusflow.api.ApiJson
import dev.ysntrkc.focusflow.api.AuthSession
import dev.ysntrkc.focusflow.api.FakeServer
import dev.ysntrkc.focusflow.api.FakeTokenStore
import dev.ysntrkc.focusflow.api.FocusFlowApi
import dev.ysntrkc.focusflow.api.NetworkDown
import dev.ysntrkc.focusflow.api.StreamEvent
import dev.ysntrkc.focusflow.api.alice
import dev.ysntrkc.focusflow.api.bodyText
import dev.ysntrkc.focusflow.api.json
import dev.ysntrkc.focusflow.api.path
import dev.ysntrkc.focusflow.api.problem
import dev.ysntrkc.focusflow.api.tokenJson
import dev.ysntrkc.focusflow.api.tokens
import dev.ysntrkc.focusflow.api.generated.DayPlanResponse
import dev.ysntrkc.focusflow.api.generated.OfflineSyncResponse
import dev.ysntrkc.focusflow.api.generated.OfflineSyncResult
import dev.ysntrkc.focusflow.api.generated.ProjectResponse
import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.SessionSource
import dev.ysntrkc.focusflow.api.generated.SettingsResponse
import dev.ysntrkc.focusflow.api.generated.TagResponse
import dev.ysntrkc.focusflow.api.generated.TaskResponse
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import dev.ysntrkc.focusflow.data.db.FocusFlowDatabase
import dev.ysntrkc.focusflow.data.db.buildFocusFlow
import dev.ysntrkc.focusflow.sync.SyncCoordinator
import dev.ysntrkc.focusflow.timer.OfflineTimer
import dev.ysntrkc.focusflow.timer.ServerClock
import dev.ysntrkc.focusflow.timer.formatInstant
import dev.ysntrkc.focusflow.timer.parseInstant
import dev.ysntrkc.focusflow.util.UuidV7
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Room-backed pieces against an in-memory database and a mock server. */
class LocalCoreTest {
    private val db: FocusFlowDatabase = Room.inMemoryDatabaseBuilder<FocusFlowDatabase>().buildFocusFlow()
    private val server = FakeServer()
    private val auth = AuthSession(server.http, FakeTokenStore()) { server.now }
    private val api = FocusFlowApi(server.http, auth)
    private val clock = ServerClock({ server.now }, { server.now })
    private val userId = alice.id
    private val offline = OfflineTimer(RoomOfflineTimerStore(db.timerDao(), userId), clock::serverNow, { server.now }, UuidV7 { server.now }, api::offlineSync)
    private val timer = TimerRepository(userId, db.timerDao(), api, offline, clock) { 4 }
    private val captures = CaptureQueue(userId, db.captureDao(), api, { server.now }, UuidV7 { server.now })
    private val mirror = Mirror(userId, db.mirrorDao(), api) { server.now }
    private val sync = SyncCoordinator(api, timer, offline, captures, mirror)

    @AfterTest
    fun close() = db.close()

    private fun <T> enc(serializer: KSerializer<T>, value: T) = ApiJson.encodeToString(serializer, value)

    private fun snapshot(version: Long, status: TimerStatus = TimerStatus.IDLE) = TimerSnapshot(
        version = version,
        status = status,
        phase = TimerPhase.FOCUS,
        mode = TimerMode.TIMED,
        cycleIndex = 0,
        focusedSeconds = 0,
        segments = emptyList(),
        serverTime = formatInstant(server.now),
        suggestedNextPhase = TimerPhase.FOCUS,
    )

    private val task = TaskResponse(
        id = "t1", title = "Write the method section", status = TaskStatus.TODO, checklist = emptyList(), tagIds = emptyList(),
        createdAt = "2026-12-01T09:00:00Z", updatedAt = "2026-12-01T09:00:00Z", focusedSeconds = 0, version = 1,
    )
    private val settings = SettingsResponse(focusMinutes = 25, longBreakEvery = 4, longBreakMinutes = 15, shortBreakMinutes = 5, timeZone = "Europe/Istanbul", weeklyGoalHours = 20)

    private fun signIn() = runBlocking {
        server.handler = { tokenJson(tokens("a1", "r1")) }
        auth.signIn("alice@example.com", "secret")
        server.requests.clear()
    }

    private fun start() = TimerCommand(
        commandId = "019b0000-0000-7000-8000-000000000001",
        expectedVersion = 1,
        type = TimerCommandType.START,
        sessionId = "019b0000-0000-7000-8000-0000000000aa",
        durationSeconds = 1_500,
    )

    @Test
    fun should_store_the_server_snapshot_when_a_command_is_applied() = runBlocking {
        signIn()
        server.handler = { json(enc(TimerSnapshot.serializer(), snapshot(2, TimerStatus.RUNNING))) }

        val outcome = timer.send(start())

        assertIs<CommandOutcome.Applied>(outcome)
        assertEquals(2, timer.snapshot.first()?.version)
    }

    @Test
    fun should_queue_locally_and_stay_local_when_the_network_is_down() = runBlocking {
        signIn()
        timer.ingest(snapshot(1))
        server.handler = { throw NetworkDown() }

        val queued = assertIs<CommandOutcome.Queued>(timer.send(start()))
        assertEquals(TimerStatus.RUNNING, queued.snapshot.status)
        assertEquals(TimerStatus.RUNNING, timer.snapshot.first()?.status)

        server.requests.clear()
        server.now += 60_000
        val pause = TimerCommand(commandId = "019b0000-0000-7000-8000-000000000002", expectedVersion = 2, type = TimerCommandType.PAUSE)
        assertIs<CommandOutcome.Queued>(timer.send(pause))
        assertTrue(server.requests.isEmpty(), "with an outbox, commands stay local until offline sync")
        assertEquals(TimerStatus.PAUSED, timer.snapshot.first()?.status)
    }

    @Test
    fun should_show_the_server_state_when_a_command_conflicts() = runBlocking {
        signIn()
        timer.ingest(snapshot(1))
        server.handler = {
            json("""{"status":409,"code":"TIMER_CONFLICT","snapshot":${enc(TimerSnapshot.serializer(), snapshot(5, TimerStatus.PAUSED))}}""", HttpStatusCode.Conflict)
        }

        val refused = assertIs<CommandOutcome.Refused>(timer.send(start()))

        assertEquals(409, refused.error?.status)
        assertEquals(5, timer.snapshot.first()?.version)
    }

    @Test
    fun should_ignore_older_snapshots() = runBlocking {
        timer.ingest(snapshot(7))
        timer.ingest(snapshot(6, TimerStatus.RUNNING))
        assertEquals(7, timer.serverSnapshot()?.version)
    }

    @Test
    fun should_send_captures_in_order_and_keep_the_rest_when_the_network_drops() = runBlocking {
        signIn()
        val first = captures.enqueue("  Buy printer ink ")
        server.now += 1
        val second = captures.enqueue("Email the supervisor")
        server.now += 1
        captures.enqueue("Book the room")

        var calls = 0
        server.handler = {
            calls += 1
            when (calls) {
                1 -> json(enc(TaskResponse.serializer(), task.copy(id = first)), HttpStatusCode.Created)
                2 -> problem(409)
                else -> throw NetworkDown()
            }
        }
        val result = captures.flush()

        assertEquals(CaptureFlushResult(flushed = 2, remaining = 1), result)
        assertTrue(server.requests[0].bodyText.contains("\"title\":\"Buy printer ink\""))
        assertTrue(server.requests[0].bodyText.contains("\"status\":\"INBOX\""))
        assertTrue(server.requests[1].bodyText.contains(second))
        assertEquals(1, captures.pendingCount.first())
    }

    @Test
    fun should_refuse_a_capture_title_the_api_would_reject() = runBlocking {
        signIn()
        captures.enqueue("x".repeat(CaptureQueue.MAX_TITLE_LENGTH))

        assertFailsWith<IllegalArgumentException> { captures.enqueue("x".repeat(CaptureQueue.MAX_TITLE_LENGTH + 1)) }
        assertEquals(1, captures.pendingCount.first())
    }

    @Test
    fun should_replace_the_mirror_and_clear_it_at_sign_out() = runBlocking {
        signIn()
        stubReads()

        mirror.refreshAll("2026-12-21")

        assertEquals(listOf("t1"), mirror.tasks.first().map { it.id })
        assertEquals(listOf("p1"), mirror.projects.first().map { it.id })
        assertEquals(listOf("g1"), mirror.tags.first().map { it.id })
        assertEquals(listOf("t1"), mirror.dayPlan("2026-12-21").first()?.taskIds)
        assertEquals(listOf("s1"), mirror.sessions.first().map { it.id })
        assertEquals(4, mirror.cachedSettings()?.longBreakEvery)
        val sessionsRequest = server.requests.single { it.path == "sessions" }
        val from = parseInstant(sessionsRequest.url.parameters["from"]!!)
        val to = parseInstant(sessionsRequest.url.parameters["to"]!!)
        assertEquals(62 * 86_400_000L, to - from, "the api serves at most 62 days per request")
        assertTrue(to > server.now)

        // A later fetch replaces the list: a task deleted elsewhere disappears.
        server.handler = { if (it.path == "tasks") json("[]") else error("unexpected") }
        db.mirrorDao().replaceTasks(userId, emptyList())
        assertTrue(mirror.tasks.first().isEmpty())

        Mirror.rememberAccount(db.accountDao(), alice)
        db.signOutDao().clearUser(userId)
        assertTrue(mirror.sessions.first().isEmpty())
        assertNull(mirror.cachedSettings())
        assertNull(Mirror.cachedAccount(db.accountDao()))
    }

    @Test
    fun should_read_the_timer_sync_the_outbox_flush_captures_and_refresh_when_reconnecting() = runBlocking {
        signIn()
        timer.ingest(snapshot(1))
        server.handler = { throw NetworkDown() }
        timer.send(start())
        captures.enqueue("Call the library")
        server.now += 600_000

        stubReads(syncVersion = 4)
        server.requests.clear()
        val report = sync.reconnect("2026-12-21")

        assertTrue(report.online)
        assertIs<dev.ysntrkc.focusflow.timer.OfflineFlushOutcome.Synced>(report.offlineSync.single())
        assertEquals(CaptureFlushResult(1, 0), report.captures)
        assertNull(db.timerDao().offline(userId))
        assertEquals(4, timer.snapshot.first()?.version)
        val order = server.requests.map { it.path }
        assertEquals(listOf("timer", "timer/offline-sync", "tasks"), order.take(3))
    }

    @Test
    fun should_stop_and_report_offline_when_the_network_is_still_down() = runBlocking {
        signIn()
        server.handler = { throw NetworkDown() }

        val report = sync.reconnect("2026-12-21")

        assertEquals(false, report.online)
        assertEquals(false, report.mirrorRefreshed)
    }

    @Test
    fun should_refresh_history_and_task_totals_when_a_session_completes_elsewhere() = runBlocking {
        signIn()
        stubReads()

        sync.onStreamEvent(StreamEvent.SessionCompleted("s1"))

        assertEquals(listOf("s1"), mirror.sessions.first().map { it.id })
        assertEquals(listOf("t1"), mirror.tasks.first().map { it.id })
    }

    @Test
    fun should_ping_presence_on_the_interval_only_while_running() = runBlocking {
        signIn()
        server.handler = { json("", HttpStatusCode.NoContent) }
        val presence = SyncCoordinator(api, timer, offline, captures, mirror, presenceIntervalMs = 100)
        val status = kotlinx.coroutines.flow.MutableStateFlow<TimerStatus?>(TimerStatus.RUNNING)
        val job = launch { presence.runPresence(status) }
        fun pings() = server.requests.count { it.path == "timer/presence" }

        kotlinx.coroutines.delay(50)
        assertEquals(0, pings())
        kotlinx.coroutines.delay(300)
        assertTrue(pings() >= 2, "pings: ${pings()}")

        status.value = TimerStatus.PAUSED
        kotlinx.coroutines.delay(50)
        val afterPause = pings()
        kotlinx.coroutines.delay(300)
        assertEquals(afterPause, pings())
        job.cancel()
    }

    private fun stubReads(syncVersion: Long = 3) {
        val session = SessionResponse(
            id = "s1", startedAt = "2026-12-20T09:00:00Z", endedAt = "2026-12-20T09:25:00Z", focusedSeconds = 1_500,
            mode = TimerMode.TIMED, outcome = SessionOutcome.COMPLETED, overlaps = false, segments = emptyList(),
            source = SessionSource.LIVE, version = 1,
        )
        server.handler = { request ->
            when (request.path) {
                "timer" -> json(enc(TimerSnapshot.serializer(), snapshot(1)))
                "timer/offline-sync" -> json(enc(OfflineSyncResponse.serializer(), OfflineSyncResponse(OfflineSyncResult.ADOPTED, snapshot(syncVersion))))
                "tasks" -> if (request.method.value == "POST") {
                    json(enc(TaskResponse.serializer(), task), HttpStatusCode.Created)
                } else {
                    json(enc(ListSerializer(TaskResponse.serializer()), listOf(task)))
                }
                "settings" -> json(enc(SettingsResponse.serializer(), settings))
                "projects" -> json(enc(ListSerializer(ProjectResponse.serializer()), listOf(ProjectResponse(id = "p1", name = "Tez", color = "#3366ff", archived = false, createdAt = "2026-12-01T09:00:00Z", updatedAt = "2026-12-01T09:00:00Z", version = 1))))
                "tags" -> json(enc(ListSerializer(TagResponse.serializer()), listOf(TagResponse(id = "g1", name = "yazım", color = "#22aa66", version = 1))))
                "day-plans/2026-12-21" -> json(enc(DayPlanResponse.serializer(), DayPlanResponse(date = "2026-12-21", taskIds = listOf("t1"))))
                "sessions" -> json(enc(ListSerializer(SessionResponse.serializer()), listOf(session)))
                else -> error("unexpected ${request.url}")
            }
        }
    }
}
