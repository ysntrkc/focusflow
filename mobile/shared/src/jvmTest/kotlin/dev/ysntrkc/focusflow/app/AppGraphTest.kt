package dev.ysntrkc.focusflow.app

import androidx.room3.Room
import dev.ysntrkc.focusflow.api.FakeServer
import dev.ysntrkc.focusflow.api.FakeTokenStore
import dev.ysntrkc.focusflow.api.NetworkDown
import dev.ysntrkc.focusflow.api.alice
import dev.ysntrkc.focusflow.api.bodyText
import dev.ysntrkc.focusflow.api.json
import dev.ysntrkc.focusflow.api.path
import dev.ysntrkc.focusflow.api.problem
import dev.ysntrkc.focusflow.api.tokenJson
import dev.ysntrkc.focusflow.api.tokens
import dev.ysntrkc.focusflow.data.Mirror
import dev.ysntrkc.focusflow.data.db.CaptureEntity
import dev.ysntrkc.focusflow.data.db.FocusFlowDatabase
import dev.ysntrkc.focusflow.data.db.buildFocusFlow
import dev.ysntrkc.focusflow.timer.ServerClock
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Sign-in state and the foreground sync, against an in-memory database and a mock server. */
class AppGraphTest {
    private val db: FocusFlowDatabase = Room.inMemoryDatabaseBuilder<FocusFlowDatabase>().buildFocusFlow()
    private val server = FakeServer()
    private val store = FakeTokenStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val clock = ServerClock({ server.now }, { server.now })
    private val graph = AppGraph(server.http, store, db, clock, { server.now }, scope)
    private val created = mutableListOf<String>()

    @AfterTest
    fun close() {
        // Work still finishing against a closed database would fail whichever test runs next.
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        db.close()
    }

    /** Answers like an account with no data; the event stream stays open. */
    private fun emptyAccount() {
        server.handler = { request ->
            when (request.path) {
                "auth/login", "auth/refresh" -> tokenJson(tokens("a1", "r2"))
                "auth/logout" -> json("", HttpStatusCode.NoContent)
                "events" -> respond(ByteChannel(), headers = headersOf("Content-Type", "text/event-stream"))
                "timer" -> json("""{"version":1,"status":"IDLE","phase":"FOCUS","mode":"TIMED","cycleIndex":0,"focusedSeconds":0,"segments":[],"serverTime":"2025-12-17T19:33:20Z","suggestedNextPhase":"FOCUS"}""")
                "settings" -> json("""{"focusMinutes":25,"longBreakEvery":4,"longBreakMinutes":15,"shortBreakMinutes":5,"timeZone":"Europe/Istanbul","weeklyGoalHours":20}""")
                "tasks" -> if (request.method == HttpMethod.Post) created(request) else json("[]")
                "projects", "tags", "sessions" -> json("[]")
                else -> if (request.path.startsWith("day-plans/")) json("""{"date":"2025-12-17","taskIds":[]}""") else problem(404)
            }
        }
    }

    private fun MockRequestHandleScope.created(request: HttpRequestData): HttpResponseData {
        created += request.bodyText
        return json("""{"id":"x","title":"x","status":"INBOX","checklist":[],"tagIds":[],"createdAt":"2025-12-17T19:33:20Z","updatedAt":"2025-12-17T19:33:20Z","focusedSeconds":0,"version":1}""")
    }

    private suspend inline fun <reified T : AppState> awaitState(): T =
        withTimeout(5_000) { graph.state.first { it is T } } as T

    @Test
    fun should_show_the_sign_in_form_when_no_session_is_stored() = runBlocking {
        graph.start()

        awaitState<AppState.SignedOut>()
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun should_open_the_cached_account_when_the_network_is_down() = runBlocking {
        store.token = "r1"
        Mirror.rememberAccount(db.accountDao(), alice)
        server.handler = { throw NetworkDown() }
        graph.start()

        val session = awaitState<AppState.SignedIn>().session
        assertEquals(alice, session.user)
    }

    @Test
    fun should_wait_for_the_network_when_nothing_is_cached() = runBlocking {
        store.token = "r1"
        server.handler = { throw NetworkDown() }
        graph.start()

        awaitState<AppState.WaitingForNetwork>()
        assertEquals("r1", store.token)
    }

    @Test
    fun should_sync_when_the_app_comes_to_the_foreground() = runBlocking {
        emptyAccount()
        graph.start()
        awaitState<AppState.SignedOut>()
        graph.signIn(" alice@example.com ", "secret")
        val session = awaitState<AppState.SignedIn>().session
        assertTrue(server.requestsTo("tasks").isEmpty(), "nothing is fetched before the app is visible")

        graph.setForeground(true)

        withTimeout(5_000) { session.syncStatus.first { it == SyncStatus.SYNCED } }
        assertEquals(1, server.requestsTo("tasks").size)
        assertTrue(server.requests.first().bodyText.contains("\"alice@example.com\""))
    }

    @Test
    fun should_stay_connected_out_of_sight_while_the_timer_service_runs() = runBlocking {
        emptyAccount()
        graph.start()
        awaitState<AppState.SignedOut>()
        graph.signIn("alice@example.com", "secret")
        val session = awaitState<AppState.SignedIn>().session

        graph.setServiceRunning(true)
        withTimeout(5_000) { session.syncStatus.first { it == SyncStatus.SYNCED } }
        assertEquals(1, server.requestsTo("tasks").size)

        graph.setForeground(true)
        withTimeout(5_000) { while (server.requestsTo("tasks").size < 2) delay(10) }
        assertEquals(1, server.requestsTo("events").size, "the stream stays open")
    }

    @Test
    fun should_send_a_flow_reminder_to_the_notification_when_the_app_is_out_of_sight() = runBlocking {
        emptyAccount()
        graph.start()
        awaitState<AppState.SignedOut>()
        graph.signIn("alice@example.com", "secret")
        val session = awaitState<AppState.SignedIn>().session

        session.notify(Notice.FlowNudge(25))
        session.notify(Notice.TimerConflict)
        assertEquals(25, withTimeout(5_000) { session.backgroundNudges.first() })

        graph.setForeground(true)
        session.notify(Notice.FlowNudge(50))
        assertEquals(Notice.FlowNudge(50), withTimeout(5_000) { session.notices.first() })
    }

    @Test
    fun should_keep_a_capture_until_the_server_has_it() = runBlocking {
        emptyAccount()
        graph.start()
        awaitState<AppState.SignedOut>()
        graph.signIn("alice@example.com", "secret")
        val session = awaitState<AppState.SignedIn>().session
        val online = server.handler
        server.handler = { throw NetworkDown() }

        session.capture("Read the paper")
        assertEquals(Notice.CaptureQueued, withTimeout(5_000) { session.notices.first() })
        assertTrue(session.hasUnsentWork())

        server.handler = online
        graph.setForeground(true)
        withTimeout(5_000) { while (session.hasUnsentWork()) delay(10) }
        assertEquals(1, created.size)
    }

    @Test
    fun should_clear_the_device_when_the_user_signs_out() = runBlocking {
        emptyAccount()
        graph.start()
        awaitState<AppState.SignedOut>()
        graph.signIn("alice@example.com", "secret")
        awaitState<AppState.SignedIn>()
        db.captureDao().insert(CaptureEntity(alice.id, "c1", "left behind", 1))

        graph.signOut()

        awaitState<AppState.SignedOut>()
        assertNull(store.token)
        assertTrue(db.captureDao().pending(alice.id).isEmpty())
        assertNull(db.accountDao().get())
    }

    @Test
    fun should_clear_the_device_when_the_screen_that_signed_out_is_gone() = runBlocking {
        emptyAccount()
        graph.start()
        awaitState<AppState.SignedOut>()
        graph.signIn("alice@example.com", "secret")
        awaitState<AppState.SignedIn>()
        db.captureDao().insert(CaptureEntity(alice.id, "c1", "left behind", 1))

        // The caller is cancelled in the middle, as a screen's scope is when it leaves.
        val screen = launch(start = CoroutineStart.UNDISPATCHED) { graph.signOut() }
        screen.cancelAndJoin()

        withTimeout(5_000) { while (db.captureDao().pending(alice.id).isNotEmpty()) delay(10) }
        awaitState<AppState.SignedOut>()
        Unit
    }

    @Test
    fun should_stop_a_background_sync_when_the_user_signs_out() = runBlocking {
        emptyAccount()
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        holdTasks(asked, answer)
        graph.start()
        awaitState<AppState.SignedOut>()
        graph.signIn("alice@example.com", "secret")
        val session = awaitState<AppState.SignedIn>().session

        val sync = async { session.syncNow() }
        withTimeout(5_000) { asked.await() }
        graph.signOut()
        answer.complete(Unit)

        assertFalse(withTimeout(5_000) { sync.await() })
        assertTrue(server.requestsTo("sessions").isEmpty(), "nothing more is asked for the old account")
        assertTrue(db.mirrorDao().observeTasks(alice.id).first().isEmpty())
        assertNull(db.mirrorDao().settings(alice.id))
    }

    @Test
    fun should_stop_a_background_sync_when_its_worker_is_cancelled() = runBlocking {
        emptyAccount()
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        holdTasks(asked, answer)
        graph.start()
        awaitState<AppState.SignedOut>()
        graph.signIn("alice@example.com", "secret")
        val session = awaitState<AppState.SignedIn>().session

        val worker = launch { session.syncNow() }
        withTimeout(5_000) { asked.await() }
        worker.cancelAndJoin()
        answer.complete(Unit)

        assertTrue(worker.isCancelled)
        // The session itself goes on and can sync again.
        assertTrue(withTimeout(5_000) { session.syncNow() })
    }

    private fun holdTasks(asked: CompletableDeferred<Unit>, answer: CompletableDeferred<Unit>) {
        val online = server.handler
        server.handler = { request ->
            if (request.path == "tasks") {
                asked.complete(Unit)
                answer.await()
            }
            online(this, request)
        }
    }

    @Test
    fun should_sync_again_after_a_short_drop_of_the_stream() = runBlocking {
        emptyAccount()
        val answer = server.handler
        var streams = 0
        server.handler = { request ->
            if (request.path == "events" && ++streams == 1) {
                respond(ByteReadChannel(""), headers = headersOf("Content-Type", "text/event-stream"))
            } else {
                answer(this, request)
            }
        }
        graph.start()
        awaitState<AppState.SignedOut>()
        graph.signIn("alice@example.com", "secret")
        awaitState<AppState.SignedIn>()
        graph.setForeground(true)

        withTimeout(5_000) { while (server.requestsTo("sessions").size < 2) delay(10) }
        assertEquals(2, streams)
    }

    @Test
    fun should_keep_unsent_work_when_the_server_ends_the_session() = runBlocking {
        store.token = "r1"
        Mirror.rememberAccount(db.accountDao(), alice)
        db.captureDao().insert(CaptureEntity(alice.id, "c1", "still here", 1))
        server.handler = { problem(401) }
        graph.start()

        awaitState<AppState.SignedOut>()
        assertNull(store.token)
        assertIs<CaptureEntity>(db.captureDao().pending(alice.id).single())
        Unit
    }
}
