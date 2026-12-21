package dev.ysntrkc.focusflow.api

import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerCommandType
import dev.ysntrkc.focusflow.api.generated.UpdateTaskRequest
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FocusFlowApiTest {
    private val server = FakeServer()
    private val store = FakeTokenStore()
    private val auth = AuthSession(server.http, store) { server.now }
    private val api = FocusFlowApi(server.http, auth)

    private val snapshotJson = """{"version":3,"status":"IDLE","phase":"FOCUS","mode":"TIMED","cycleIndex":0,
        |"focusedSeconds":0,"segments":[],"serverTime":"2026-12-15T09:00:00Z","suggestedNextPhase":"FOCUS",
        |"sessionId":null,"taskId":null,"startedAt":null,"endsAt":null,"pausedRemainingSeconds":null,
        |"pausedRemainingMillis":null,"lastCompletedSessionId":null,"segmentStartedAt":null,"intent":null,
        |"longBreakEvery":null,"suggestedBreakSeconds":null,"futureField":true}""".trimMargin()

    private suspend fun signIn() {
        server.handler = { tokenJson(tokens("a1", "r1")) }
        auth.signIn("alice@example.com", "secret")
        server.requests.clear()
    }

    @Test
    fun should_send_the_bearer_token_and_ignore_unknown_fields() = runTest {
        signIn()
        server.handler = { json(snapshotJson) }

        val snapshot = api.timer()

        assertEquals(3, snapshot.version)
        assertEquals("Bearer a1", server.requests.single().headers["Authorization"])
    }

    @Test
    fun should_refresh_once_and_retry_when_a_request_gets_401() = runTest {
        signIn()
        server.handler = { request ->
            when {
                request.path == "auth/refresh" -> tokenJson(tokens("a2", "r2"))
                request.headers["Authorization"] == "Bearer a1" -> problem(401)
                else -> json(snapshotJson)
            }
        }

        api.timer()

        assertEquals(listOf("timer", "auth/refresh", "timer"), server.requests.map { it.path })
        assertEquals("Bearer a2", server.requests.last().headers["Authorization"])
        assertEquals("r2", store.token)
    }

    @Test
    fun should_surface_the_401_when_the_refresh_is_refused() = runTest {
        signIn()
        server.handler = { problem(401) }

        val error = assertFailsWith<ApiException> { api.timer() }

        assertEquals(401, error.status)
        assertEquals(AuthState.SignedOut, auth.state.value)
    }

    @Test
    fun should_refresh_first_when_the_token_is_stale() = runTest {
        signIn()
        server.now += 900_000
        server.handler = { request -> if (request.path == "auth/refresh") tokenJson(tokens("a2", "r2")) else json(snapshotJson) }

        api.timer()

        assertEquals(listOf("auth/refresh", "timer"), server.requests.map { it.path })
    }

    @Test
    fun should_map_problems_with_their_code_and_timer_snapshot() = runTest {
        signIn()
        server.handler = {
            json("""{"status":409,"title":"Conflict","code":"TIMER_CONFLICT","detail":"Stale version","snapshot":$snapshotJson}""", HttpStatusCode.Conflict)
        }
        val command = TimerCommand(commandId = "c1", expectedVersion = 1, type = TimerCommandType.PAUSE)

        val error = assertFailsWith<ApiException> { api.sendTimerCommand(command) }

        assertEquals(409, error.status)
        assertEquals("TIMER_CONFLICT", error.problem.code)
        assertEquals(3, error.problem.snapshot?.version)
        assertEquals("Stale version", error.message)
    }

    @Test
    fun should_omit_absent_optional_fields_in_commands() = runTest {
        signIn()
        server.handler = { json(snapshotJson) }

        api.sendTimerCommand(TimerCommand(commandId = "c1", expectedVersion = 3, type = TimerCommandType.PAUSE))

        assertEquals("""{"commandId":"c1","expectedVersion":3,"type":"PAUSE"}""", server.requests.single().bodyText)
    }

    @Test
    fun should_ask_for_every_status_when_listing_tasks() = runTest {
        signIn()
        server.handler = { json("[]") }

        api.tasks()

        assertEquals(TaskStatus.entries.map { it.name }, server.requests.single().url.parameters.getAll("status"))
    }

    @Test
    fun should_send_if_match_with_the_version_when_updating() = runTest {
        signIn()
        server.handler = { problem(409) }

        assertFailsWith<ApiException> { api.updateTask("t1", 7, UpdateTaskRequest(status = Patch.Value(TaskStatus.DONE))) }

        val request = server.requests.single()
        assertEquals("7", request.headers["If-Match"])
        assertEquals("tasks/t1", request.path)
    }

    @Test
    fun should_raise_a_network_exception_when_the_server_is_unreachable() = runTest {
        signIn()
        server.handler = { throw NetworkDown() }

        assertFailsWith<NetworkException> { api.timer() }
        assertTrue(store.token == "r1")
    }
}
