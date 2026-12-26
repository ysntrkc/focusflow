// Generated from docs/openapi.json by `./gradlew :shared:generateApiModels`. Do not edit.
@file:Suppress("PropertyName")

package dev.ysntrkc.focusflow.api.generated

import dev.ysntrkc.focusflow.api.Patch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
public data class ApiProblem(
    @SerialName("code") public val code: String,
    @SerialName("detail") public val detail: String,
    @SerialName("instance") public val instance: String,
    @SerialName("status") public val status: Int,
    @SerialName("title") public val title: String,
    @SerialName("traceId") public val traceId: String,
    @SerialName("type") public val type: String,
)

@Serializable
public data class ApiToken(
    @SerialName("createdAt") public val createdAt: String? = null,
    @SerialName("expiresAt") public val expiresAt: String? = null,
    @SerialName("id") public val id: String? = null,
    @SerialName("lastUsedAt") public val lastUsedAt: String? = null,
    @SerialName("name") public val name: String? = null,
    @SerialName("scopes") public val scopes: List<String>? = null,
)

@Serializable
public data class ApproveRequest(
    @SerialName("scopes") public val scopes: List<String>,
)

@Serializable
public data class AuthorizationRequestResponse(
    @SerialName("clientHost") public val clientHost: String,
    @SerialName("clientName") public val clientName: String,
    @SerialName("expiresAt") public val expiresAt: String,
    @SerialName("loopback") public val loopback: Boolean,
    @SerialName("redirectHost") public val redirectHost: String,
    @SerialName("requestedScopes") public val requestedScopes: List<String>,
    @SerialName("unavailableScopes") public val unavailableScopes: List<String>,
)

@Serializable
public data class ChangePasswordRequest(
    @SerialName("currentPassword") public val currentPassword: String,
    @SerialName("newPassword") public val newPassword: String,
)

@Serializable
public data class ChecklistItem(
    @SerialName("done") public val done: Boolean,
    @SerialName("id") public val id: String,
    @SerialName("text") public val text: String,
)

@Serializable
public data class ConsentRedirectResponse(
    @SerialName("redirectTo") public val redirectTo: String,
)

@Serializable
public data class CreateApiTokenRequest(
    @SerialName("expiresInDays") public val expiresInDays: Int,
    @SerialName("name") public val name: String,
    @SerialName("scopes") public val scopes: List<String>? = null,
)

@Serializable
public data class CreateInviteRequest(
    @SerialName("email") public val email: String? = null,
    @SerialName("expiresInDays") public val expiresInDays: Int,
)

@Serializable
public data class CreateMilestoneRequest(
    @SerialName("dueOn") public val dueOn: String,
    @SerialName("estimateHours") public val estimateHours: Int? = null,
    @SerialName("id") public val id: String,
    @SerialName("projectId") public val projectId: String,
    @SerialName("targetWords") public val targetWords: Int? = null,
    @SerialName("title") public val title: String,
)

@Serializable
public data class CreateProjectRequest(
    @SerialName("color") public val color: String,
    @SerialName("id") public val id: String,
    @SerialName("name") public val name: String,
)

@Serializable
public data class CreateSessionRequest(
    @SerialName("endedAt") public val endedAt: String,
    @SerialName("id") public val id: String,
    @SerialName("intent") public val intent: String? = null,
    @SerialName("resumeNote") public val resumeNote: String? = null,
    @SerialName("returnLink") public val returnLink: String? = null,
    @SerialName("segments") public val segments: List<SegmentResponse>,
    @SerialName("startedAt") public val startedAt: String,
)

@Serializable
public data class CreateTagRequest(
    @SerialName("color") public val color: String,
    @SerialName("id") public val id: String,
    @SerialName("name") public val name: String,
)

@Serializable
public data class CreateTaskRequest(
    @SerialName("checklist") public val checklist: List<ChecklistItem>? = null,
    @SerialName("dueOn") public val dueOn: String? = null,
    @SerialName("estimateMinutes") public val estimateMinutes: Int? = null,
    @SerialName("focusMinutes") public val focusMinutes: Int? = null,
    @SerialName("followUpOn") public val followUpOn: String? = null,
    @SerialName("id") public val id: String,
    @SerialName("link") public val link: String? = null,
    @SerialName("milestoneId") public val milestoneId: String? = null,
    @SerialName("nextStep") public val nextStep: String? = null,
    @SerialName("notes") public val notes: String? = null,
    @SerialName("projectId") public val projectId: String? = null,
    @SerialName("resumeNote") public val resumeNote: String? = null,
    @SerialName("returnLink") public val returnLink: String? = null,
    @SerialName("status") public val status: TaskStatus? = null,
    @SerialName("tagIds") public val tagIds: List<String>? = null,
    @SerialName("title") public val title: String,
    @SerialName("waitingOn") public val waitingOn: String? = null,
)

@Serializable
public data class CreatedApiToken(
    @SerialName("createdAt") public val createdAt: String? = null,
    @SerialName("expiresAt") public val expiresAt: String? = null,
    @SerialName("id") public val id: String? = null,
    @SerialName("name") public val name: String? = null,
    @SerialName("scopes") public val scopes: List<String>? = null,
    @SerialName("token") public val token: String? = null,
)

@Serializable
public data class Day(
    @SerialName("date") public val date: String? = null,
    @SerialName("focusedSeconds") public val focusedSeconds: Long? = null,
)

@Serializable
public data class DayPlanResponse(
    @SerialName("date") public val date: String,
    @SerialName("taskIds") public val taskIds: List<String>,
)

@Serializable
public data class DoneTask(
    @SerialName("completedAt") public val completedAt: String? = null,
    @SerialName("estimateMinutes") public val estimateMinutes: Int? = null,
    @SerialName("focusedSeconds") public val focusedSeconds: Long? = null,
    @SerialName("id") public val id: String? = null,
    @SerialName("title") public val title: String? = null,
)

@Serializable
public data class EstimateAccuracy(
    @SerialName("ratio") public val ratio: Double,
    @SerialName("tasks") public val tasks: Int,
)

@Serializable
public data class ExcludeSessionRequest(
    @SerialName("from") public val from: String,
    @SerialName("to") public val to: String,
)

@Serializable
public data class GrantResponse(
    @SerialName("clientHost") public val clientHost: String,
    @SerialName("clientName") public val clientName: String,
    @SerialName("createdAt") public val createdAt: String,
    @SerialName("id") public val id: String,
    @SerialName("lastUsedAt") public val lastUsedAt: String,
    @SerialName("scopes") public val scopes: List<String>,
)

@Serializable
public data class HealthResponse(
    @SerialName("status") public val status: String,
)

@Serializable
public data class HeatmapCell(
    @SerialName("avgRating") public val avgRating: Double? = null,
    @SerialName("focusedSeconds") public val focusedSeconds: Long,
    @SerialName("hour") public val hour: Int,
    @SerialName("weekday") public val weekday: Int,
)

@Serializable
public data class InsightsResponse(
    @SerialName("byProject") public val byProject: List<ProjectSeries>,
    @SerialName("estimateAccuracy") public val estimateAccuracy: EstimateAccuracy? = null,
    @SerialName("heatmap") public val heatmap: List<HeatmapCell>,
    @SerialName("weeks") public val weeks: List<WeekBucket>,
)

@Serializable
public data class InviteResponse(
    @SerialName("code") public val code: String,
    @SerialName("email") public val email: String? = null,
    @SerialName("expiresAt") public val expiresAt: String,
    @SerialName("id") public val id: String,
    @SerialName("link") public val link: String,
)

@Serializable
public data class InviteSummaryResponse(
    @SerialName("email") public val email: String? = null,
    @SerialName("expiresAt") public val expiresAt: String,
    @SerialName("id") public val id: String,
    @SerialName("status") public val status: InviteStatus,
)

@Serializable
public data class LiveState(
    @SerialName("cycleIndex") public val cycleIndex: Long,
    @SerialName("endsAt") public val endsAt: String? = null,
    @SerialName("intent") public val intent: String? = null,
    @SerialName("longBreakEvery") public val longBreakEvery: Int? = null,
    @SerialName("mode") public val mode: TimerMode? = null,
    @SerialName("pausedRemainingMillis") public val pausedRemainingMillis: Double? = null,
    @SerialName("pausedRemainingSeconds") public val pausedRemainingSeconds: Long? = null,
    @SerialName("phase") public val phase: TimerPhase,
    @SerialName("segmentStartedAt") public val segmentStartedAt: String? = null,
    @SerialName("segments") public val segments: List<SegmentResponse>,
    @SerialName("sessionId") public val sessionId: String? = null,
    @SerialName("startedAt") public val startedAt: String? = null,
    @SerialName("status") public val status: TimerStatus,
    @SerialName("suggestedBreakSeconds") public val suggestedBreakSeconds: Int? = null,
    @SerialName("suggestedNextPhase") public val suggestedNextPhase: TimerPhase,
    @SerialName("taskId") public val taskId: String? = null,
)

@Serializable
public data class LoginRequest(
    @SerialName("email") public val email: String,
    @SerialName("password") public val password: String,
)

@Serializable
public data class MilestoneForecast(
    @SerialName("basis") public val basis: ForecastBasis? = null,
    @SerialName("capacitySeconds") public val capacitySeconds: Long? = null,
    @SerialName("daysLeft") public val daysLeft: Long,
    @SerialName("demandSeconds") public val demandSeconds: Long? = null,
    @SerialName("focusedSeconds") public val focusedSeconds: Long,
    @SerialName("gapSeconds") public val gapSeconds: Long? = null,
    @SerialName("linkedTasks") public val linkedTasks: Int,
    @SerialName("openTasks") public val openTasks: Int,
    @SerialName("overEstimateOpenTasks") public val overEstimateOpenTasks: Int,
    @SerialName("paceSeconds") public val paceSeconds: Long,
    @SerialName("paceSource") public val paceSource: ForecastPaceSource,
    @SerialName("partial") public val partial: Boolean,
    @SerialName("remainingSeconds") public val remainingSeconds: Long? = null,
    @SerialName("status") public val status: ForecastStatus,
    @SerialName("unestimatedOpenTasks") public val unestimatedOpenTasks: Int,
    @SerialName("words") public val words: MilestoneWords? = null,
)

@Serializable
public data class MilestoneResponse(
    @SerialName("createdAt") public val createdAt: String,
    @SerialName("doneAt") public val doneAt: String? = null,
    @SerialName("dueOn") public val dueOn: String,
    @SerialName("estimateHours") public val estimateHours: Int? = null,
    @SerialName("forecast") public val forecast: MilestoneForecast,
    @SerialName("id") public val id: String,
    @SerialName("projectId") public val projectId: String,
    @SerialName("targetWords") public val targetWords: Int? = null,
    @SerialName("title") public val title: String,
    @SerialName("updatedAt") public val updatedAt: String,
    @SerialName("version") public val version: Long,
)

@Serializable
public data class MilestoneWords(
    @SerialName("latest") public val latest: Int,
    @SerialName("target") public val target: Int,
)

@Serializable
public data class OfflineSession(
    @SerialName("attendedUntil") public val attendedUntil: String? = null,
    @SerialName("endedAt") public val endedAt: String,
    @SerialName("id") public val id: String,
    @SerialName("intent") public val intent: String? = null,
    @SerialName("mode") public val mode: TimerMode? = null,
    @SerialName("outcome") public val outcome: SessionOutcome,
    @SerialName("segments") public val segments: List<SegmentResponse>,
    @SerialName("startedAt") public val startedAt: String,
)

@Serializable
public data class OfflineSyncRequest(
    @SerialName("appliedCommandIds") public val appliedCommandIds: List<String>,
    @SerialName("baseVersion") public val baseVersion: Long,
    @SerialName("deviceNow") public val deviceNow: String,
    @SerialName("live") public val live: LiveState,
    @SerialName("sessions") public val sessions: List<OfflineSession>,
    @SerialName("syncId") public val syncId: String,
)

@Serializable
public data class OfflineSyncResponse(
    @SerialName("result") public val result: OfflineSyncResult,
    @SerialName("snapshot") public val snapshot: TimerSnapshot,
)

@Serializable
public data class ProjectResponse(
    @SerialName("archived") public val archived: Boolean,
    @SerialName("color") public val color: String,
    @SerialName("createdAt") public val createdAt: String,
    @SerialName("id") public val id: String,
    @SerialName("name") public val name: String,
    @SerialName("updatedAt") public val updatedAt: String,
    @SerialName("version") public val version: Long,
)

@Serializable
public data class ProjectSeries(
    @SerialName("name") public val name: String,
    @SerialName("projectId") public val projectId: String? = null,
    @SerialName("weeks") public val weeks: List<Long>,
)

@Serializable
public data class ProjectTime(
    @SerialName("name") public val name: String? = null,
    @SerialName("projectId") public val projectId: String? = null,
    @SerialName("seconds") public val seconds: Long? = null,
)

@Serializable
public data class ProjectWordCountsResponse(
    @SerialName("baselineBeforeFrom") public val baselineBeforeFrom: WordCountResponse? = null,
    @SerialName("change") public val change: WordCountChange? = null,
    @SerialName("points") public val points: List<WordCountResponse>,
    @SerialName("projectId") public val projectId: String,
)

@Serializable
public data class ProjectWords(
    @SerialName("delta") public val delta: Int,
    @SerialName("fromFirst") public val fromFirst: Boolean,
    @SerialName("latestWords") public val latestWords: Int,
    @SerialName("name") public val name: String,
    @SerialName("projectId") public val projectId: String,
)

@Serializable
public data class PushConfigResponse(
    @SerialName("apiKey") public val apiKey: String,
    @SerialName("applicationId") public val applicationId: String,
    @SerialName("projectId") public val projectId: String,
    @SerialName("senderId") public val senderId: String,
)

@Serializable
public data class PushRegistrationRequest(
    @SerialName("installationId") public val installationId: String,
)

@Serializable
public data class RefreshRequest(
    @SerialName("refreshToken") public val refreshToken: String,
)

@Serializable
public data class RegisterRequest(
    @SerialName("displayName") public val displayName: String,
    @SerialName("email") public val email: String,
    @SerialName("inviteCode") public val inviteCode: String,
    @SerialName("password") public val password: String,
)

@Serializable
public data class ReplaceDayPlanRequest(
    @SerialName("taskIds") public val taskIds: List<String>,
)

@Serializable
public data class ResolveSessionRequest(
    @SerialName("action") public val action: ResolveSessionAction,
)

@Serializable
public data class ResumeNote(
    @SerialName("resumeNote") public val resumeNote: String? = null,
    @SerialName("returnLink") public val returnLink: String? = null,
    @SerialName("taskId") public val taskId: String? = null,
    @SerialName("title") public val title: String? = null,
)

@Serializable
public data class RunResponse(
    @SerialName("createdAt") public val createdAt: String,
    @SerialName("finishedAt") public val finishedAt: String? = null,
    @SerialName("host") public val host: String? = null,
    @SerialName("id") public val id: String,
    @SerialName("lastHeartbeatAt") public val lastHeartbeatAt: String? = null,
    @SerialName("metrics") public val metrics: Map<String, JsonElement>,
    @SerialName("name") public val name: String,
    @SerialName("note") public val note: String? = null,
    @SerialName("projectId") public val projectId: String? = null,
    @SerialName("startedAt") public val startedAt: String,
    @SerialName("status") public val status: RunStatus,
    @SerialName("taskId") public val taskId: String? = null,
    @SerialName("updatedAt") public val updatedAt: String,
    @SerialName("version") public val version: Long,
)

@Serializable
public data class SegmentResponse(
    @SerialName("endedAt") public val endedAt: String,
    @SerialName("startedAt") public val startedAt: String,
    @SerialName("taskId") public val taskId: String? = null,
)

@Serializable
public data class SessionResponse(
    @SerialName("attendedUntil") public val attendedUntil: String? = null,
    @SerialName("distractions") public val distractions: Int? = null,
    @SerialName("endedAt") public val endedAt: String,
    @SerialName("focusedSeconds") public val focusedSeconds: Long,
    @SerialName("id") public val id: String,
    @SerialName("intent") public val intent: String? = null,
    @SerialName("mode") public val mode: TimerMode,
    @SerialName("outcome") public val outcome: SessionOutcome,
    @SerialName("overlaps") public val overlaps: Boolean,
    @SerialName("rating") public val rating: Int? = null,
    @SerialName("resumeNote") public val resumeNote: String? = null,
    @SerialName("returnLink") public val returnLink: String? = null,
    @SerialName("segments") public val segments: List<SegmentResponse>,
    @SerialName("source") public val source: SessionSource,
    @SerialName("startedAt") public val startedAt: String,
    @SerialName("version") public val version: Long,
)

@Serializable
public data class SettingsResponse(
    @SerialName("focusMinutes") public val focusMinutes: Int,
    @SerialName("longBreakEvery") public val longBreakEvery: Int,
    @SerialName("longBreakMinutes") public val longBreakMinutes: Int,
    @SerialName("shortBreakMinutes") public val shortBreakMinutes: Int,
    @SerialName("timeZone") public val timeZone: String,
    @SerialName("weeklyGoalHours") public val weeklyGoalHours: Int,
)

@Serializable
public data class TagResponse(
    @SerialName("color") public val color: String,
    @SerialName("id") public val id: String,
    @SerialName("name") public val name: String,
    @SerialName("version") public val version: Long,
)

@Serializable
public data class TagTime(
    @SerialName("name") public val name: String? = null,
    @SerialName("seconds") public val seconds: Long? = null,
    @SerialName("tagId") public val tagId: String? = null,
)

@Serializable
public data class TaskResponse(
    @SerialName("checklist") public val checklist: List<ChecklistItem>,
    @SerialName("completedAt") public val completedAt: String? = null,
    @SerialName("createdAt") public val createdAt: String,
    @SerialName("dueOn") public val dueOn: String? = null,
    @SerialName("estimateMinutes") public val estimateMinutes: Int? = null,
    @SerialName("focusMinutes") public val focusMinutes: Int? = null,
    @SerialName("focusedSeconds") public val focusedSeconds: Long,
    @SerialName("followUpOn") public val followUpOn: String? = null,
    @SerialName("id") public val id: String,
    @SerialName("link") public val link: String? = null,
    @SerialName("milestoneId") public val milestoneId: String? = null,
    @SerialName("nextStep") public val nextStep: String? = null,
    @SerialName("notes") public val notes: String? = null,
    @SerialName("projectId") public val projectId: String? = null,
    @SerialName("resumeNote") public val resumeNote: String? = null,
    @SerialName("returnLink") public val returnLink: String? = null,
    @SerialName("status") public val status: TaskStatus,
    @SerialName("tagIds") public val tagIds: List<String>,
    @SerialName("title") public val title: String,
    @SerialName("updatedAt") public val updatedAt: String,
    @SerialName("version") public val version: Long,
    @SerialName("waitingOn") public val waitingOn: String? = null,
)

@Serializable
public data class TimerCommand(
    @SerialName("commandId") public val commandId: String,
    @SerialName("durationSeconds") public val durationSeconds: Int? = null,
    @SerialName("expectedVersion") public val expectedVersion: Long,
    @SerialName("extendSeconds") public val extendSeconds: Int? = null,
    @SerialName("from") public val from: String? = null,
    @SerialName("intent") public val intent: String? = null,
    @SerialName("mode") public val mode: TimerMode? = null,
    @SerialName("phase") public val phase: TimerPhase? = null,
    @SerialName("sessionId") public val sessionId: String? = null,
    @SerialName("taskId") public val taskId: String? = null,
    @SerialName("to") public val to: String? = null,
    @SerialName("type") public val type: TimerCommandType,
)

@Serializable
public data class TimerConflictProblem(
    @SerialName("code") public val code: String,
    @SerialName("detail") public val detail: String,
    @SerialName("instance") public val instance: String,
    @SerialName("snapshot") public val snapshot: TimerSnapshot,
    @SerialName("status") public val status: Int,
    @SerialName("title") public val title: String,
    @SerialName("traceId") public val traceId: String,
    @SerialName("type") public val type: String,
)

@Serializable
public data class TimerSnapshot(
    @SerialName("cycleIndex") public val cycleIndex: Long,
    @SerialName("endsAt") public val endsAt: String? = null,
    @SerialName("focusedSeconds") public val focusedSeconds: Long,
    @SerialName("intent") public val intent: String? = null,
    @SerialName("lastCompletedSessionId") public val lastCompletedSessionId: String? = null,
    @SerialName("lastFocusedAt") public val lastFocusedAt: String? = null,
    @SerialName("longBreakEvery") public val longBreakEvery: Int? = null,
    @SerialName("mode") public val mode: TimerMode,
    @SerialName("pausedRemainingMillis") public val pausedRemainingMillis: Double? = null,
    @SerialName("pausedRemainingSeconds") public val pausedRemainingSeconds: Long? = null,
    @SerialName("phase") public val phase: TimerPhase,
    @SerialName("segmentStartedAt") public val segmentStartedAt: String? = null,
    @SerialName("segments") public val segments: List<SegmentResponse>,
    @SerialName("serverTime") public val serverTime: String,
    @SerialName("sessionId") public val sessionId: String? = null,
    @SerialName("startedAt") public val startedAt: String? = null,
    @SerialName("status") public val status: TimerStatus,
    @SerialName("suggestedBreakSeconds") public val suggestedBreakSeconds: Int? = null,
    @SerialName("suggestedNextPhase") public val suggestedNextPhase: TimerPhase,
    @SerialName("taskId") public val taskId: String? = null,
    @SerialName("version") public val version: Long,
)

@Serializable
public data class TokenPairResponse(
    @SerialName("accessToken") public val accessToken: String,
    @SerialName("expiresIn") public val expiresIn: Long,
    @SerialName("refreshToken") public val refreshToken: String? = null,
    @SerialName("user") public val user: UserResponse,
)

@Serializable
public data class UpdateMilestoneRequest(
    @SerialName("done") public val done: Patch<Boolean> = Patch.Absent,
    @SerialName("dueOn") public val dueOn: Patch<String> = Patch.Absent,
    @SerialName("estimateHours") public val estimateHours: Patch<Int?> = Patch.Absent,
    @SerialName("targetWords") public val targetWords: Patch<Int?> = Patch.Absent,
    @SerialName("title") public val title: Patch<String> = Patch.Absent,
)

@Serializable
public data class UpdateProfileRequest(
    @SerialName("displayName") public val displayName: Patch<String> = Patch.Absent,
)

@Serializable
public data class UpdateProjectRequest(
    @SerialName("archived") public val archived: Patch<Boolean> = Patch.Absent,
    @SerialName("color") public val color: Patch<String> = Patch.Absent,
    @SerialName("name") public val name: Patch<String> = Patch.Absent,
)

@Serializable
public data class UpdateRunRequest(
    @SerialName("name") public val name: Patch<String> = Patch.Absent,
    @SerialName("note") public val note: Patch<String?> = Patch.Absent,
    @SerialName("projectId") public val projectId: Patch<String?> = Patch.Absent,
    @SerialName("status") public val status: Patch<RunStatus?> = Patch.Absent,
    @SerialName("taskId") public val taskId: Patch<String?> = Patch.Absent,
)

@Serializable
public data class UpdateSessionRequest(
    @SerialName("distractions") public val distractions: Patch<Int?> = Patch.Absent,
    @SerialName("intent") public val intent: Patch<String?> = Patch.Absent,
    @SerialName("rating") public val rating: Patch<Int?> = Patch.Absent,
    @SerialName("resumeNote") public val resumeNote: Patch<String?> = Patch.Absent,
    @SerialName("returnLink") public val returnLink: Patch<String?> = Patch.Absent,
)

@Serializable
public data class UpdateSettingsRequest(
    @SerialName("focusMinutes") public val focusMinutes: Int,
    @SerialName("longBreakEvery") public val longBreakEvery: Int,
    @SerialName("longBreakMinutes") public val longBreakMinutes: Int,
    @SerialName("shortBreakMinutes") public val shortBreakMinutes: Int,
    @SerialName("timeZone") public val timeZone: String,
    @SerialName("weeklyGoalHours") public val weeklyGoalHours: Int,
)

@Serializable
public data class UpdateTagRequest(
    @SerialName("color") public val color: Patch<String> = Patch.Absent,
    @SerialName("name") public val name: Patch<String> = Patch.Absent,
)

@Serializable
public data class UpdateTaskRequest(
    @SerialName("checklist") public val checklist: Patch<List<ChecklistItem>?> = Patch.Absent,
    @SerialName("dueOn") public val dueOn: Patch<String?> = Patch.Absent,
    @SerialName("estimateMinutes") public val estimateMinutes: Patch<Int?> = Patch.Absent,
    @SerialName("focusMinutes") public val focusMinutes: Patch<Int?> = Patch.Absent,
    @SerialName("followUpOn") public val followUpOn: Patch<String?> = Patch.Absent,
    @SerialName("link") public val link: Patch<String?> = Patch.Absent,
    @SerialName("milestoneId") public val milestoneId: Patch<String?> = Patch.Absent,
    @SerialName("nextStep") public val nextStep: Patch<String?> = Patch.Absent,
    @SerialName("notes") public val notes: Patch<String?> = Patch.Absent,
    @SerialName("projectId") public val projectId: Patch<String?> = Patch.Absent,
    @SerialName("resumeNote") public val resumeNote: Patch<String?> = Patch.Absent,
    @SerialName("returnLink") public val returnLink: Patch<String?> = Patch.Absent,
    @SerialName("status") public val status: Patch<TaskStatus> = Patch.Absent,
    @SerialName("tagIds") public val tagIds: Patch<List<String>?> = Patch.Absent,
    @SerialName("title") public val title: Patch<String> = Patch.Absent,
    @SerialName("waitingOn") public val waitingOn: Patch<String?> = Patch.Absent,
)

@Serializable
public data class UserResponse(
    @SerialName("displayName") public val displayName: String,
    @SerialName("email") public val email: String,
    @SerialName("id") public val id: String,
    @SerialName("role") public val role: UserRole,
)

@Serializable
public data class VersionConflictProblem(
    @SerialName("code") public val code: String,
    @SerialName("detail") public val detail: String,
    @SerialName("instance") public val instance: String,
    @SerialName("serverVersion") public val serverVersion: Long,
    @SerialName("status") public val status: Int,
    @SerialName("title") public val title: String,
    @SerialName("traceId") public val traceId: String,
    @SerialName("type") public val type: String,
)

@Serializable
public data class WaitingTask(
    @SerialName("followUpOn") public val followUpOn: String? = null,
    @SerialName("id") public val id: String? = null,
    @SerialName("title") public val title: String? = null,
    @SerialName("waitingOn") public val waitingOn: String? = null,
)

@Serializable
public data class WeekBucket(
    @SerialName("focusedSeconds") public val focusedSeconds: Long,
    @SerialName("goalSeconds") public val goalSeconds: Int,
    @SerialName("weekStart") public val weekStart: String,
)

@Serializable
public data class WeekResponse(
    @SerialName("byProject") public val byProject: List<ProjectTime>,
    @SerialName("byTag") public val byTag: List<TagTime>,
    @SerialName("days") public val days: List<Day>,
    @SerialName("focusedSeconds") public val focusedSeconds: Long,
    @SerialName("goalSeconds") public val goalSeconds: Int,
    @SerialName("markdown") public val markdown: String,
    @SerialName("resumeNotes") public val resumeNotes: List<ResumeNote>,
    @SerialName("tasksDone") public val tasksDone: List<DoneTask>,
    @SerialName("waitingOn") public val waitingOn: List<WaitingTask>,
    @SerialName("weekStart") public val weekStart: String,
    @SerialName("wordCounts") public val wordCounts: List<ProjectWords>,
)

@Serializable
public data class WordCountChange(
    @SerialName("baseline") public val baseline: Int,
    @SerialName("delta") public val delta: Int,
    @SerialName("fromFirst") public val fromFirst: Boolean,
    @SerialName("latest") public val latest: Int,
)

@Serializable
public data class WordCountResponse(
    @SerialName("countedAt") public val countedAt: String,
    @SerialName("id") public val id: String,
    @SerialName("projectId") public val projectId: String,
    @SerialName("source") public val source: String? = null,
    @SerialName("words") public val words: Int,
)
