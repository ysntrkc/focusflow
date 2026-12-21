// Generated from docs/openapi.json by `./gradlew :shared:generateApiModels`. Do not edit.

package dev.ysntrkc.focusflow.api.generated

import kotlinx.serialization.Serializable

@Serializable
public enum class ForecastBasis {
    MILESTONE,
    TASKS,
}

@Serializable
public enum class ForecastPaceSource {
    HISTORY,
    GOAL,
}

@Serializable
public enum class ForecastStatus {
    DONE,
    COMPLETE,
    NO_ESTIMATE,
    OVERDUE,
    OVER_ESTIMATE,
    BEHIND,
    AHEAD,
    ON_TRACK,
}

@Serializable
public enum class InviteStatus {
    PENDING,
    ACCEPTED,
    EXPIRED,
    REVOKED,
}

@Serializable
public enum class OfflineSyncResult {
    ADOPTED,
    STORED_SEPARATELY,
    ALREADY_APPLIED,
}

@Serializable
public enum class ResolveSessionAction {
    KEEP,
    DISCARD,
}

@Serializable
public enum class RunStatus {
    RUNNING,
    SUCCEEDED,
    FAILED,
    LOST,
}

@Serializable
public enum class SessionOutcome {
    COMPLETED,
    INTERRUPTED,
    AUTO_COMPLETED,
}

@Serializable
public enum class SessionSource {
    LIVE,
    OFFLINE,
    MANUAL,
}

@Serializable
public enum class TaskStatus {
    INBOX,
    TODO,
    DOING,
    WAITING,
    DONE,
    DROPPED,
}

@Serializable
public enum class TimerCommandType {
    START,
    PAUSE,
    RESUME,
    EXTEND,
    FINISH,
    DISCARD,
    SWITCH_TASK,
    EXCLUDE,
}

@Serializable
public enum class TimerMode {
    TIMED,
    FLOW,
}

@Serializable
public enum class TimerPhase {
    FOCUS,
    SHORT_BREAK,
    LONG_BREAK,
}

@Serializable
public enum class TimerStatus {
    IDLE,
    RUNNING,
    PAUSED,
}

@Serializable
public enum class UserRole {
    USER,
    ADMIN,
}
