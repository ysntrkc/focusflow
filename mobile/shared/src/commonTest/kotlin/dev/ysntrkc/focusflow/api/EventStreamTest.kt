package dev.ysntrkc.focusflow.api

import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TimerPhase
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EventStreamTest {
    private val server = FakeServer()
    private val store = FakeTokenStore()
    private val auth = AuthSession(server.http, store) { server.now }
    private var timerFetches = 0
    private val stream = EventStream(server.http, auth, { timerFetches += 1; snapshot(99) }, Random(1)) { server.now }

    private fun snapshot(version: Long) = TimerSnapshot(
        version = version,
        status = TimerStatus.IDLE,
        phase = TimerPhase.FOCUS,
        mode = TimerMode.TIMED,
        cycleIndex = 0,
        focusedSeconds = 0,
        segments = emptyList(),
        serverTime = "2026-12-15T09:00:00Z",
        suggestedNextPhase = TimerPhase.FOCUS,
    )

    private fun timerEvent(version: Long) =
        "event: timer\ndata: ${ApiJson.encodeToString(TimerSnapshot.serializer(), snapshot(version))}\n\n"

    private suspend fun signIn() {
        server.handler = { tokenJson(tokens("a1", "r1")) }
        auth.signIn("alice@example.com", "secret")
        server.requests.clear()
    }

    @Test
    fun should_deliver_the_snapshot_and_session_events_with_the_bearer_token() = runTest {
        signIn()
        server.handler = {
            respond(
                ": keep-alive\n" + timerEvent(3) + "event: session-completed\ndata: {\"sessionId\":\"s1\"}\n\n" +
                    "event: session-changed\r\ndata: {\"sessionId\":\"s2\"}\r\n\r\n" + "event: run-finished\ndata: {}\n\n",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "text/event-stream"),
            )
        }

        val events = stream.events().take(4).toList()

        assertEquals(
            listOf(
                StreamEvent.Connected,
                StreamEvent.Timer(snapshot(3)),
                StreamEvent.SessionCompleted("s1"),
                StreamEvent.SessionChanged("s2"),
            ),
            events,
        )
        assertEquals("Bearer a1", server.requests.first().headers["Authorization"])
        assertEquals("text/event-stream", server.requests.first().headers["Accept"])
    }

    @Test
    fun should_ignore_older_versions_and_refetch_after_a_gap() = runTest {
        signIn()
        server.handler = {
            respond(timerEvent(5) + timerEvent(4) + timerEvent(6) + timerEvent(8), HttpStatusCode.OK)
        }

        val timers = stream.events().take(5).toList().filterIsInstance<StreamEvent.Timer>().map { it.snapshot.version }

        assertEquals(listOf(5L, 6L, 99L), timers)
        assertEquals(1, timerFetches)
    }

    @Test
    fun should_reconnect_after_a_drop() = runTest {
        signIn()
        var connects = 0
        server.handler = {
            connects += 1
            if (connects == 1) throw NetworkDown() else respond(timerEvent(connects.toLong()), HttpStatusCode.OK)
        }

        val events = stream.events().take(3).toList()

        assertEquals(listOf(StreamEvent.Disconnected, StreamEvent.Connected, StreamEvent.Timer(snapshot(2))), events)
    }

    @Test
    fun should_reopen_with_a_fresh_token_when_the_token_expired() = runTest {
        signIn()
        server.handler = { request ->
            when {
                request.path == "auth/refresh" -> tokenJson(tokens("a2", "r2"))
                request.headers["Authorization"] == "Bearer a1" -> problem(401)
                else -> respond(timerEvent(3), HttpStatusCode.OK)
            }
        }

        val events = stream.events().take(2).toList()

        assertEquals(StreamEvent.Timer(snapshot(3)), events[1])
        assertEquals(listOf("events", "auth/refresh", "events"), server.requests.map { it.path })
        assertEquals("Bearer a2", server.requests.last().headers["Authorization"])
    }

    @Test
    fun should_stop_when_the_session_has_ended() = runTest {
        signIn()
        server.handler = { problem(401) }

        val events = stream.events().toList()

        assertTrue(events.isEmpty())
        assertEquals(AuthState.SignedOut, auth.state.value)
    }

    @Test
    fun should_parse_multi_line_data_and_a_trailing_event() {
        val events = mutableListOf<SseEvent>()
        val parser = SseParser { events += it }
        listOf("data: one", "data:two", "", "event: timer", "data: last").forEach(parser::line)
        parser.finish()
        assertEquals(listOf(SseEvent("message", "one\ntwo"), SseEvent("timer", "last")), events)
    }
}
