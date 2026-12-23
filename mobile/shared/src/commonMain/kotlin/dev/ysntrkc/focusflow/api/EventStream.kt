package dev.ysntrkc.focusflow.api

import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.utils.io.readLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.Serializable
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.random.Random

public sealed interface StreamEvent {
    /** The stream (re)connected; the next timer event is the snapshot. */
    public data object Connected : StreamEvent

    /** The connection dropped or could not be opened; the stream tries again after a pause. */
    public data object Disconnected : StreamEvent

    public data class Timer(val snapshot: TimerSnapshot) : StreamEvent

    public data class SessionCompleted(val sessionId: String) : StreamEvent

    public data class SessionChanged(val sessionId: String) : StreamEvent
}

@Serializable
private data class SessionEventPayload(val sessionId: String? = null)

/**
 * `GET /events` with the bearer header (§3.13). The first timer event after a connect is the
 * snapshot; older versions are ignored and a skipped version refetches `GET /timer`. An expired
 * token reopens the stream with a fresh one; other drops back off from 1 s to 30 s. The flow
 * completes when the session has ended.
 */
public class EventStream(
    private val http: HttpClient,
    private val auth: AuthSession,
    private val fetchTimer: suspend () -> TimerSnapshot,
    private val random: Random = Random.Default,
    private val nowMs: () -> Long,
) {
    public fun events(): Flow<StreamEvent> = channelFlow {
        var attempt = 0
        var lastVersion: Long? = null
        while (true) {
            val connectedAt = nowMs()
            when (val result = connectOnce(lastVersion) { lastVersion = it }) {
                ConnectResult.SessionEnded -> return@channelFlow
                ConnectResult.Reauthorized -> continue
                ConnectResult.Dropped -> {
                    send(StreamEvent.Disconnected)
                    if (nowMs() - connectedAt >= HEALTHY_CONNECTION_MS) attempt = 0
                    delay(backoffMs(attempt))
                    attempt += 1
                }
            }
        }
    }

    private enum class ConnectResult { SessionEnded, Reauthorized, Dropped }

    private suspend fun ProducerScope<StreamEvent>.connectOnce(
        lastVersion: Long?,
        setLastVersion: (Long) -> Unit,
    ): ConnectResult {
        var token = auth.accessToken()
        if (token.value == null || token.stale) {
            refresh(token.refreshCount)?.let { return it }
            token = auth.accessToken()
        }
        return try {
            http.prepareGet("events") {
                header(HttpHeaders.Accept, "text/event-stream")
                token.value?.let { bearerAuth(it) }
            }.execute { response ->
                if (response.status == HttpStatusCode.Unauthorized) {
                    return@execute refresh(token.refreshCount) ?: ConnectResult.Reauthorized
                }
                if (!response.status.isSuccess()) return@execute ConnectResult.Dropped

                send(StreamEvent.Connected)
                var last = lastVersion
                var first = true
                val pending = mutableListOf<SseEvent>()
                val parser = SseParser { pending += it }
                val channel = response.bodyAsChannel()
                while (true) {
                    val line = channel.readLine() ?: break
                    parser.line(line)
                    val batch = pending.toList()
                    pending.clear()
                    for (event in batch) {
                        val snapshot = timerSnapshot(event)
                        if (snapshot != null) {
                            val previous = last
                            if (previous != null && snapshot.version < previous) continue
                            if (previous != null && !first && snapshot.version > previous + 1) {
                                val fetched = runCatching { fetchTimer() }.getOrNull()
                                val newest = if (fetched != null && fetched.version > snapshot.version) fetched else snapshot
                                send(StreamEvent.Timer(newest))
                                last = newest.version
                            } else {
                                send(StreamEvent.Timer(snapshot))
                                last = snapshot.version
                            }
                            first = false
                            setLastVersion(last)
                        } else {
                            sessionEvent(event)?.let { send(it) }
                        }
                    }
                }
                parser.finish()
                ConnectResult.Dropped
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ConnectResult.Dropped
        }
    }

    /** Null when the token was refreshed; otherwise why the stream cannot continue now. */
    private suspend fun refresh(seen: Int): ConnectResult? = try {
        auth.refresh(seen)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (endsSession(e)) ConnectResult.SessionEnded else ConnectResult.Dropped
    }

    private fun timerSnapshot(event: SseEvent): TimerSnapshot? =
        if (event.event != "timer") null else runCatching { ApiJson.decodeFromString(TimerSnapshot.serializer(), event.data) }.getOrNull()

    private fun sessionEvent(event: SseEvent): StreamEvent? {
        val id = when (event.event) {
            "session-completed", "session-changed" ->
                runCatching { ApiJson.decodeFromString(SessionEventPayload.serializer(), event.data).sessionId }.getOrNull()
            else -> null
        }?.takeIf { it.isNotEmpty() } ?: return null
        return if (event.event == "session-completed") StreamEvent.SessionCompleted(id) else StreamEvent.SessionChanged(id)
    }

    private fun backoffMs(attempt: Int): Long {
        val exponential = min(MAX_DELAY_MS.toDouble(), BASE_DELAY_MS * 2.0.pow(attempt))
        val jittered = exponential * (0.5 + random.nextDouble() * 0.5)
        return jittered.roundToLong().coerceIn(100, MAX_DELAY_MS)
    }

    private fun Double.pow(n: Int): Double {
        var result = 1.0
        repeat(min(n, 30)) { result *= this }
        return result
    }

    public companion object {
        public const val BASE_DELAY_MS: Long = 1_000
        public const val MAX_DELAY_MS: Long = 30_000
        public const val HEALTHY_CONNECTION_MS: Long = 15_000
    }
}
