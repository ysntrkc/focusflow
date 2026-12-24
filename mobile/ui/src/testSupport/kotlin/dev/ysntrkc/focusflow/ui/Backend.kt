package dev.ysntrkc.focusflow.ui

import dev.ysntrkc.focusflow.api.ApiJson
import dev.ysntrkc.focusflow.api.ApiProblem
import dev.ysntrkc.focusflow.api.Patch
import dev.ysntrkc.focusflow.api.TokenStore
import dev.ysntrkc.focusflow.api.createHttpClient
import dev.ysntrkc.focusflow.api.generated.CreateTaskRequest
import dev.ysntrkc.focusflow.api.generated.DayPlanResponse
import dev.ysntrkc.focusflow.api.generated.PushConfigResponse
import dev.ysntrkc.focusflow.api.generated.PushRegistrationRequest
import dev.ysntrkc.focusflow.api.generated.ReplaceDayPlanRequest
import dev.ysntrkc.focusflow.api.generated.ResolveSessionAction
import dev.ysntrkc.focusflow.api.generated.ResolveSessionRequest
import dev.ysntrkc.focusflow.api.generated.SegmentResponse
import dev.ysntrkc.focusflow.api.generated.SessionOutcome
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.SessionSource
import dev.ysntrkc.focusflow.api.generated.SettingsResponse
import dev.ysntrkc.focusflow.api.generated.TaskResponse
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerMode
import dev.ysntrkc.focusflow.api.generated.TokenPairResponse
import dev.ysntrkc.focusflow.api.generated.UpdateSessionRequest
import dev.ysntrkc.focusflow.api.generated.UpdateTaskRequest
import dev.ysntrkc.focusflow.api.generated.UserResponse
import dev.ysntrkc.focusflow.api.generated.UserRole
import dev.ysntrkc.focusflow.app.AppGraph
import dev.ysntrkc.focusflow.data.db.FocusFlowDatabase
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

/**
 * A small in-memory api, so tests run the real app graph, database and screens end to end. The
 * tests of ui (JVM) and androidApp (Robolectric) share it; each brings its own [database].
 */
class Backend(
    private val database: FocusFlowDatabase,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)),
) {
    /** Monday 21 December 2026, 10:00 in Istanbul. */
    @Volatile var now = parseInstant("2026-12-21T07:00:00Z")
    @Volatile var online = true

    val user = UserResponse(displayName = "Deniz", email = "deniz@example.com", id = "019b0000-0000-7000-8000-0000000000d1", role = UserRole.USER)
    var settings = SettingsResponse(focusMinutes = 25, longBreakEvery = 4, longBreakMinutes = 15, shortBreakMinutes = 5, timeZone = "Europe/Istanbul", weeklyGoalHours = 20)
    val tasks = CopyOnWriteArrayList<TaskResponse>()
    val sessions = CopyOnWriteArrayList<SessionResponse>()
    @Volatile var plan: List<String> = emptyList()
    @Volatile var timer = TimerMachine.initialState()
    val sessionEdits = CopyOnWriteArrayList<UpdateSessionRequest>()
    val commands = CopyOnWriteArrayList<TimerCommand>()
    @Volatile var push: PushConfigResponse? = null

    /** Where the phone asked to be reached. */
    @Volatile var pushAddress: String? = null

    private val engine = MockEngine { request -> if (online) handle(request) else error("offline") }
    private val http = createHttpClient(engine, "https://focusflow.test")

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

    /** A stored focus that started at [start] (an instant) and lasted [minutes]. */
    fun session(id: String, start: String, minutes: Int, taskId: String? = null, edit: SessionResponse.() -> SessionResponse = { this }) {
        val end = formatInstant(parseInstant(start) + minutes * 60_000L)
        sessions += SessionResponse(
            endedAt = end, focusedSeconds = minutes * 60L, id = id, mode = TimerMode.TIMED, outcome = SessionOutcome.COMPLETED, overlaps = false,
            segments = listOf(SegmentResponse(endedAt = end, startedAt = start, taskId = taskId)), source = SessionSource.LIVE, startedAt = start, version = 1,
        ).edit()
    }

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
            path.startsWith("sessions/") -> editSession(path.removePrefix("sessions/"), request)
            path == "push" -> push?.let { ok(it) } ?: problem(404, "Phone messages are not set up")
            path == "push/registration" -> {
                pushAddress = if (request.method == HttpMethod.Put) body<PushRegistrationRequest>(request).installationId else null
                respond("", HttpStatusCode.NoContent)
            }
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

    /** As SessionService: a stale version is refused, notes are copied to the last task. */
    private fun MockRequestHandleScope.editSession(path: String, request: HttpRequestData): HttpResponseData {
        val index = sessions.indexOfFirst { it.id == path.substringBefore('/') }
        if (index < 0) return problem(404, "No session $path")
        val session = sessions[index]
        if (request.headers["If-Match"] != "${session.version}") return problem(409, "Version conflict")
        val next = session.version + 1
        when {
            request.method == HttpMethod.Delete -> sessions.removeAt(index)
            path.endsWith("/resolve") -> when (body<ResolveSessionRequest>(request).action) {
                ResolveSessionAction.KEEP -> sessions[index] = session.copy(overlaps = false, version = next)
                ResolveSessionAction.DISCARD -> sessions.removeAt(index)
            }
            path.endsWith("/trim") -> {
                val cutoff = session.attendedUntil!!
                val seconds = (parseInstant(cutoff) - parseInstant(session.startedAt)) / 1000
                sessions[index] = session.copy(endedAt = cutoff, attendedUntil = null, focusedSeconds = seconds, version = next)
            }
            else -> {
                val edit = body<UpdateSessionRequest>(request)
                sessionEdits += edit
                fun <T> Patch<T>.or(current: T): T = if (this is Patch.Value) value else current
                val edited = session.copy(
                    resumeNote = edit.resumeNote.or(session.resumeNote), returnLink = edit.returnLink.or(session.returnLink),
                    rating = edit.rating.or(session.rating), distractions = edit.distractions.or(session.distractions), version = next,
                )
                sessions[index] = edited
                val task = tasks.indexOfFirst { it.id == session.segments.last().taskId }
                if (task >= 0) tasks[task] = tasks[task].copy(resumeNote = edited.resumeNote, returnLink = edited.returnLink)
                return ok(edited)
            }
        }
        return respond("", HttpStatusCode.NoContent)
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
