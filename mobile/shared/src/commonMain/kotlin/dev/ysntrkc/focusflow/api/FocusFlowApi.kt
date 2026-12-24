package dev.ysntrkc.focusflow.api

import dev.ysntrkc.focusflow.api.generated.CreateTaskRequest
import dev.ysntrkc.focusflow.api.generated.DayPlanResponse
import dev.ysntrkc.focusflow.api.generated.OfflineSyncRequest
import dev.ysntrkc.focusflow.api.generated.OfflineSyncResponse
import dev.ysntrkc.focusflow.api.generated.ProjectResponse
import dev.ysntrkc.focusflow.api.generated.PushConfigResponse
import dev.ysntrkc.focusflow.api.generated.PushRegistrationRequest
import dev.ysntrkc.focusflow.api.generated.ReplaceDayPlanRequest
import dev.ysntrkc.focusflow.api.generated.ResolveSessionRequest
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.SettingsResponse
import dev.ysntrkc.focusflow.api.generated.TagResponse
import dev.ysntrkc.focusflow.api.generated.TaskResponse
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.UpdateSessionRequest
import dev.ysntrkc.focusflow.api.generated.UpdateTaskRequest
import dev.ysntrkc.focusflow.api.generated.UserResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException

/**
 * The `/api/v1` calls the phone needs, written by hand (§3.13). A request that gets 401 refreshes
 * once through [AuthSession] and is sent again; a stale or missing access token refreshes first.
 */
public class FocusFlowApi(
    private val http: HttpClient,
    private val auth: AuthSession,
) {
    public suspend fun me(): UserResponse = get("users/me").body()

    public suspend fun settings(): SettingsResponse = get("settings").body()

    public suspend fun timer(): TimerSnapshot = get("timer").body()

    public suspend fun sendTimerCommand(command: TimerCommand): TimerSnapshot =
        authorized { method = HttpMethod.Post; url("timer/commands"); json(command) }.body()

    public suspend fun recordPresence() {
        authorized { method = HttpMethod.Post; url("timer/presence") }
    }

    public suspend fun offlineSync(request: OfflineSyncRequest): OfflineSyncResponse =
        authorized { method = HttpMethod.Post; url("timer/offline-sync"); json(request) }.body()

    /**
     * Tasks with the given statuses. The api returns only open tasks when none is named, so the
     * default asks for all six: the mirror keeps done and dropped tasks so History can name them.
     */
    public suspend fun tasks(statuses: List<TaskStatus> = TaskStatus.entries): List<TaskResponse> =
        authorized { method = HttpMethod.Get; url("tasks"); statuses.forEach { parameter("status", it.name) } }.body()

    public suspend fun createTask(request: CreateTaskRequest): TaskResponse =
        authorized { method = HttpMethod.Post; url("tasks"); json(request) }.body()

    public suspend fun updateTask(id: String, version: Long, request: UpdateTaskRequest): TaskResponse =
        authorized { method = HttpMethod.Patch; url("tasks/${id.encodeURLPathPart()}"); ifMatch(version); json(request) }.body()

    public suspend fun projects(): List<ProjectResponse> = get("projects").body()

    public suspend fun tags(): List<TagResponse> = get("tags").body()

    /** [date] is a local date, `yyyy-MM-dd`. */
    public suspend fun dayPlan(date: String): DayPlanResponse = get("day-plans/${date.encodeURLPathPart()}").body()

    /** Replaces the plan; [taskIds] must be distinct tasks that exist. */
    public suspend fun putDayPlan(date: String, taskIds: List<String>): DayPlanResponse = authorized {
        method = HttpMethod.Put
        url("day-plans/${date.encodeURLPathPart()}")
        json(ReplaceDayPlanRequest(taskIds))
    }.body()

    /** Sessions overlapping [from]..[to] (ISO instants). */
    public suspend fun sessions(from: String, to: String): List<SessionResponse> =
        authorized { method = HttpMethod.Get; url("sessions"); parameter("from", from); parameter("to", to) }.body()

    public suspend fun updateSession(id: String, version: Long, request: UpdateSessionRequest): SessionResponse =
        authorized { method = HttpMethod.Patch; url("sessions/${id.encodeURLPathPart()}"); ifMatch(version); json(request) }.body()

    public suspend fun deleteSession(id: String, version: Long) {
        authorized { method = HttpMethod.Delete; url("sessions/${id.encodeURLPathPart()}"); ifMatch(version) }
    }

    public suspend fun trimSession(id: String, version: Long) {
        authorized { method = HttpMethod.Post; url("sessions/${id.encodeURLPathPart()}/trim"); ifMatch(version) }
    }

    public suspend fun resolveSession(id: String, version: Long, request: ResolveSessionRequest) {
        authorized { method = HttpMethod.Post; url("sessions/${id.encodeURLPathPart()}/resolve"); ifMatch(version); json(request) }
    }

    /** The Firebase project behind this server's phone messages; null when it sends none. */
    public suspend fun pushConfig(): PushConfigResponse? = try {
        get("push").body()
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    public suspend fun registerPush(installationId: String) {
        authorized { method = HttpMethod.Put; url("push/registration"); json(PushRegistrationRequest(installationId)) }
    }

    public suspend fun unregisterPush() {
        authorized { method = HttpMethod.Delete; url("push/registration") }
    }

    private suspend fun get(path: String): HttpResponse = authorized { method = HttpMethod.Get; url(path) }

    private suspend fun authorized(block: HttpRequestBuilder.() -> Unit): HttpResponse {
        var token = auth.accessToken()
        if (token.value == null || token.stale) {
            refreshQuietly(token.refreshCount)
            token = auth.accessToken()
        }
        val response = http.send { block(); token.value?.let { bearerAuth(it) } }
        if (!response.isUnauthorized) return response.orThrow()

        val refreshed = refreshQuietly(token.refreshCount) ?: return response.orThrow()
        return http.send { block(); bearerAuth(refreshed) }.orThrow()
    }

    /** Refreshes; a failure leaves the caller to surface the original response or error. */
    private suspend fun refreshQuietly(seenRefreshCount: Int): String? = try {
        auth.refresh(seenRefreshCount)
    } catch (e: CancellationException) {
        throw e
    } catch (e: NetworkException) {
        throw e
    } catch (_: ApiException) {
        null
    }

    private inline fun <reified T : Any> HttpRequestBuilder.json(body: T) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private fun HttpRequestBuilder.ifMatch(version: Long) = header(HttpHeaders.IfMatch, version.toString())
}
