package dev.ysntrkc.focusflow.ui

import androidx.room3.Room
import dev.ysntrkc.focusflow.api.ApiJson
import dev.ysntrkc.focusflow.api.ApiProblem
import dev.ysntrkc.focusflow.api.Patch
import dev.ysntrkc.focusflow.api.TokenStore
import dev.ysntrkc.focusflow.api.createHttpClient
import dev.ysntrkc.focusflow.api.generated.CreateTaskRequest
import dev.ysntrkc.focusflow.api.generated.DayPlanResponse
import dev.ysntrkc.focusflow.api.generated.ReplaceDayPlanRequest
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.SessionSource
import dev.ysntrkc.focusflow.api.generated.SettingsResponse
import dev.ysntrkc.focusflow.api.generated.TaskResponse
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TokenPairResponse
import dev.ysntrkc.focusflow.api.generated.UpdateTaskRequest
import dev.ysntrkc.focusflow.api.generated.UserResponse
import dev.ysntrkc.focusflow.api.generated.UserRole
import dev.ysntrkc.focusflow.app.AppGraph
import dev.ysntrkc.focusflow.data.db.FocusFlowDatabase
import dev.ysntrkc.focusflow.data.db.buildFocusFlow
import dev.ysntrkc.focusflow.timer.MachineDecision
import dev.ysntrkc.focusflow.timer.MachineResult
import dev.ysntrkc.focusflow.timer.ServerClock
import dev.ysntrkc.focusflow.timer.TimerMachine
import dev.ysntrkc.focusflow.timer.formatInstant
import dev.ysntrkc.focusflow.timer.parseInstant
import dev.ysntrkc.focusflow.ui.i18n.AppLocale
import dev.ysntrkc.focusflow.ui.theme.ThemeChoice
import dev.ysntrkc.focusflow.util.localDate
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.serializer
import java.util.concurrent.CopyOnWriteArrayList

/** A small in-memory api, so tests run the real app graph, database and screens end to end. */
class Backend {
    /** Monday 21 December 2026, 10:00 in Istanbul. */
    @Volatile var now = parseInstant("2026-12-21T07:00:00Z")
    @Volatile var online = true

    val user = UserResponse(displayName = "Deniz", email = "deniz@example.com", id = "019b0000-0000-7000-8000-0000000000d1", role = UserRole.USER)
    var settings = SettingsResponse(focusMinutes = 25, longBreakEvery = 4, longBreakMinutes = 15, shortBreakMinutes = 5, timeZone = "Europe/Istanbul", weeklyGoalHours = 20)
    val tasks = CopyOnWriteArrayList<TaskResponse>()
    val sessions = CopyOnWriteArrayList<SessionResponse>()
    @Volatile var plan: List<String> = emptyList()
    @Volatile var timer = TimerMachine.initialState()
    val commands = CopyOnWriteArrayList<TimerCommand>()

    private val engine = MockEngine { request -> if (online) handle(request) else error("offline") }
    private val http = createHttpClient(engine, "https://focusflow.test")
    private val database: FocusFlowDatabase = Room.inMemoryDatabaseBuilder<FocusFlowDatabase>().buildFocusFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    val graph = AppGraph(http, MemoryTokenStore(), database, ServerClock({ now }, { now }), { now }, scope)
    val preferences = MemoryPreferences()

    fun close() {
        scope.cancel()
        database.close()
    }

    fun task(id: String, title: String, status: TaskStatus = TaskStatus.TODO, edit: TaskResponse.() -> TaskResponse = { this }): TaskResponse =
        TaskResponse(
            checklist = emptyList(), createdAt = formatInstant(now), focusedSeconds = 0, id = id, status = status, tagIds = emptyList(),
            title = title, updatedAt = formatInstant(now), version = 1,
        ).edit().also { tasks += it }

    private fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
        val path = request.url.encodedPath.removePrefix("/api/v1/")
        return when {
            path == "auth/login" && body<Map<String, String>>(request)["password"] != "secret" -> problem(401, "E-posta veya parola hatalı")
            path == "auth/login" || path == "auth/refresh" -> ok(TokenPairResponse("access", 900, "refresh", user))
            path == "auth/logout" || path == "timer/presence" -> respond("", HttpStatusCode.NoContent)
            path == "events" -> respond(ByteChannel(), headers = headersOf("Content-Type", "text/event-stream"))
            path == "settings" -> ok(settings)
            path == "timer" -> {
                TimerMachine.expire(timer, now).let(::accept)
                ok(TimerMachine.snapshotAt(timer, now))
            }
            path == "timer/commands" -> command(body(request))
            path == "tasks" && request.method == HttpMethod.Post ->
                body<CreateTaskRequest>(request).let { ok(task(it.id, it.title, it.status ?: TaskStatus.TODO)) }
            path == "tasks" -> ok(tasks.toList())
            path.startsWith("tasks/") -> editTask(path.removePrefix("tasks/"), body(request))
            path == "sessions" -> ok(sessions.toList())
            path == "projects" || path == "tags" -> json("[]")
            path.startsWith("day-plans/") && request.method == HttpMethod.Put -> {
                plan = body<ReplaceDayPlanRequest>(request).taskIds
                ok(DayPlanResponse(path.removePrefix("day-plans/"), plan))
            }
            path.startsWith("day-plans/") -> ok(DayPlanResponse(localDate(now, settings.timeZone), plan))
            else -> problem(404, "No route $path")
        }
    }

    private fun MockRequestHandleScope.command(command: TimerCommand): HttpResponseData {
        commands += command
        val result = TimerMachine.apply(timer, command, now, settings.longBreakEvery)
        accept(result)
        val snapshot = TimerMachine.snapshotAt(timer, now)
        if (result.decision == MachineDecision.APPLIED) return ok(snapshot)
        return json(ApiJson.encodeToString(ApiProblem(status = 409, code = "CONFLICT", detail = "Conflict", snapshot = snapshot)), HttpStatusCode.Conflict)
    }

    private fun accept(result: MachineResult) {
        timer = result.state
        val stored = result.storedSession ?: return
        sessions += SessionResponse(
            id = stored.id, startedAt = stored.startedAt, endedAt = stored.endedAt, outcome = stored.outcome, mode = stored.mode,
            intent = stored.intent, segments = stored.segments, attendedUntil = stored.attendedUntil, focusedSeconds = stored.focusedSeconds,
            overlaps = false, source = SessionSource.LIVE, version = 1,
        )
    }

    private fun MockRequestHandleScope.editTask(id: String, edit: UpdateTaskRequest): HttpResponseData {
        val index = tasks.indexOfFirst { it.id == id }
        if (index < 0) return problem(404, "No task $id")
        val task = tasks[index]
        tasks[index] = task.copy(
            status = (edit.status as? Patch.Value)?.value ?: task.status,
            followUpOn = (edit.followUpOn as? Patch.Value)?.value ?: task.followUpOn,
            version = task.version + 1,
        )
        return ok(tasks[index])
    }

    private inline fun <reified T> body(request: HttpRequestData): T =
        ApiJson.decodeFromString(serializer<T>(), (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString())

    private inline fun <reified T> MockRequestHandleScope.ok(value: T) = json(ApiJson.encodeToString(serializer<T>(), value))

    private fun MockRequestHandleScope.json(text: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(text, status, headersOf("Content-Type", "application/json"))

    private fun MockRequestHandleScope.problem(status: Int, detail: String) =
        json("""{"status":$status,"detail":"$detail"}""", HttpStatusCode.fromValue(status))
}

private class MemoryTokenStore : TokenStore {
    private var token: String? = null

    override suspend fun read() = token

    override suspend fun write(refreshToken: String) {
        token = refreshToken
    }

    override suspend fun clear() {
        token = null
    }
}

class MemoryPreferences : AppPreferences {
    override val theme = MutableStateFlow(ThemeChoice.LIGHT)
    override val locale = MutableStateFlow(AppLocale.TR)

    override fun setTheme(choice: ThemeChoice) {
        theme.value = choice
    }

    override fun setLocale(locale: AppLocale) {
        this.locale.value = locale
    }
}
