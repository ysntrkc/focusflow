package dev.ysntrkc.focusflow.data

import dev.ysntrkc.focusflow.api.ApiJson
import dev.ysntrkc.focusflow.api.FocusFlowApi
import dev.ysntrkc.focusflow.api.generated.DayPlanResponse
import dev.ysntrkc.focusflow.api.generated.ProjectResponse
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.SettingsResponse
import dev.ysntrkc.focusflow.api.generated.TagResponse
import dev.ysntrkc.focusflow.api.generated.TaskResponse
import dev.ysntrkc.focusflow.api.generated.UserResponse
import dev.ysntrkc.focusflow.data.db.AccountDao
import dev.ysntrkc.focusflow.data.db.AccountEntity
import dev.ysntrkc.focusflow.data.db.DayPlanEntity
import dev.ysntrkc.focusflow.data.db.MirrorDao
import dev.ysntrkc.focusflow.data.db.ProjectEntity
import dev.ysntrkc.focusflow.data.db.SessionEntity
import dev.ysntrkc.focusflow.data.db.SettingsEntity
import dev.ysntrkc.focusflow.data.db.TagEntity
import dev.ysntrkc.focusflow.data.db.TaskEntity
import dev.ysntrkc.focusflow.timer.formatInstant
import dev.ysntrkc.focusflow.timer.parseInstant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer

/**
 * The read-only copy every screen but the timer reads from (§3.13). Each list is replaced by a
 * full fetch on foreground and reconnect; edits go to the api first and then land here.
 */
public class Mirror(
    private val userId: String,
    private val dao: MirrorDao,
    private val api: FocusFlowApi,
    private val nowMs: () -> Long,
) {
    public val tasks: Flow<List<TaskResponse>> = dao.observeTasks(userId).map { rows -> rows.mapNotNull { decode(TaskResponse.serializer(), it.json) } }
    public val projects: Flow<List<ProjectResponse>> = dao.observeProjects(userId).map { rows -> rows.mapNotNull { decode(ProjectResponse.serializer(), it.json) } }
    public val tags: Flow<List<TagResponse>> = dao.observeTags(userId).map { rows -> rows.mapNotNull { decode(TagResponse.serializer(), it.json) } }
    public val sessions: Flow<List<SessionResponse>> = dao.observeSessions(userId).map { rows -> rows.mapNotNull { decode(SessionResponse.serializer(), it.json) } }
    public val settings: Flow<SettingsResponse?> = dao.observeSettings(userId).map { row -> row?.let { decode(SettingsResponse.serializer(), it.json) } }

    public fun dayPlan(date: String): Flow<DayPlanResponse?> =
        dao.observeDayPlan(userId, date).map { row -> row?.let { decode(DayPlanResponse.serializer(), it.json) } }

    public suspend fun cachedSettings(): SettingsResponse? = dao.settings(userId)?.let { decode(SettingsResponse.serializer(), it.json) }

    /** Fetches everything; [today] is the user's local date (`yyyy-MM-dd`) for the day plan. */
    public suspend fun refreshAll(today: String) {
        refreshSettings()
        refreshTasks()
        dao.replaceProjects(userId, api.projects().map { ProjectEntity(userId, it.id, encode(ProjectResponse.serializer(), it)) })
        dao.replaceTags(userId, api.tags().map { TagEntity(userId, it.id, encode(TagResponse.serializer(), it)) })
        refreshDayPlan(today)
        refreshSessions()
    }

    public suspend fun refreshSettings() {
        dao.putSettings(SettingsEntity(userId, encode(SettingsResponse.serializer(), api.settings())))
    }

    public suspend fun refreshTasks() {
        dao.replaceTasks(userId, api.tasks().map(::taskEntity))
    }

    public suspend fun refreshDayPlan(date: String) {
        putDayPlan(api.dayPlan(date))
    }

    /** Stores a plan the api returned after an edit. */
    public suspend fun putDayPlan(plan: DayPlanResponse) {
        dao.putDayPlan(DayPlanEntity(userId, plan.date, encode(DayPlanResponse.serializer(), plan)))
    }

    public suspend fun task(id: String): TaskResponse? = dao.task(userId, id)?.let { decode(TaskResponse.serializer(), it.json) }

    /**
     * History keeps a [SESSION_DAYS]-day window, the most the api serves in one request, ending an
     * hour ahead of the device clock for skew; `session-completed` and `session-changed` call this.
     */
    public suspend fun refreshSessions() {
        val toMs = nowMs() + HOUR_MS
        val fromMs = toMs - SESSION_DAYS * DAY_MS
        val sessions = api.sessions(formatInstant(fromMs), formatInstant(toMs)).map(::sessionEntity)
        dao.replaceSessions(userId, fromMs, sessions)
    }

    /** Stores a task the api returned after an edit. */
    public suspend fun putTask(task: TaskResponse): Unit = dao.putTask(taskEntity(task))

    public suspend fun putSession(session: SessionResponse): Unit = dao.putSession(sessionEntity(session))

    public suspend fun removeSession(id: String): Unit = dao.deleteSession(userId, id)

    private fun taskEntity(task: TaskResponse) = TaskEntity(userId, task.id, task.status.name, encode(TaskResponse.serializer(), task))

    private fun sessionEntity(session: SessionResponse) =
        SessionEntity(userId, session.id, parseInstant(session.startedAt), encode(SessionResponse.serializer(), session))

    public companion object {
        public const val SESSION_DAYS: Long = 62
        private const val DAY_MS = 86_400_000L
        private const val HOUR_MS = 3_600_000L

        /** Saves the profile used to start offline next time. */
        public suspend fun rememberAccount(dao: AccountDao, user: UserResponse) {
            dao.put(AccountEntity(userId = user.id, json = encode(UserResponse.serializer(), user)))
        }

        public suspend fun cachedAccount(dao: AccountDao): UserResponse? =
            dao.get()?.let { decode(UserResponse.serializer(), it.json) }
    }
}

private fun <T> encode(serializer: KSerializer<T>, value: T): String = ApiJson.encodeToString(serializer, value)

private fun <T> decode(serializer: KSerializer<T>, json: String): T? =
    runCatching { ApiJson.decodeFromString(serializer, json) }.getOrNull()
