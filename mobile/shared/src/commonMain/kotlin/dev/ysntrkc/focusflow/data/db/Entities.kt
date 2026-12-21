package dev.ysntrkc.focusflow.data.db

import androidx.room3.Entity
import androidx.room3.Index

/*
 * The local mirror of design §3.13. The api has no "changed since" endpoint and one user's data is
 * small, so each list is replaced by a full fetch. Rows keep the API's JSON in `json` and copy
 * out only the columns that queries need (instants as epoch milliseconds, which sort correctly); every row is keyed by user and removed at sign-out.
 */

/** The profile of the last signed-in account, for starting offline (one row). */
@Entity(tableName = "account", primaryKeys = ["slot"])
public data class AccountEntity(val slot: Int = 0, val userId: String, val json: String)

/** The latest server timer snapshot. */
@Entity(tableName = "timer_snapshot", primaryKeys = ["userId"])
public data class TimerSnapshotEntity(val userId: String, val version: Long, val json: String)

/** The offline timer: outbox, frozen sync payload and failed slot, written as one row so a write is atomic. */
@Entity(tableName = "offline_timer", primaryKeys = ["userId"])
public data class OfflineTimerEntity(val userId: String, val json: String)

@Entity(tableName = "tasks", primaryKeys = ["userId", "id"], indices = [Index("userId", "status")])
public data class TaskEntity(val userId: String, val id: String, val status: String, val json: String)

@Entity(tableName = "projects", primaryKeys = ["userId", "id"])
public data class ProjectEntity(val userId: String, val id: String, val json: String)

@Entity(tableName = "tags", primaryKeys = ["userId", "id"])
public data class TagEntity(val userId: String, val id: String, val json: String)

/** A day's ordered task ids (`DayPlanResponse`). */
@Entity(tableName = "day_plan", primaryKeys = ["userId", "date"])
public data class DayPlanEntity(val userId: String, val date: String, val json: String)

/** Sessions of the last 62 days, with segments. */
@Entity(tableName = "sessions", primaryKeys = ["userId", "id"], indices = [Index("userId", "startedAtMs")])
public data class SessionEntity(val userId: String, val id: String, val startedAtMs: Long, val json: String)

@Entity(tableName = "settings", primaryKeys = ["userId"])
public data class SettingsEntity(val userId: String, val json: String)

/** Quick captures waiting for `POST /tasks`; `id` is the client UUIDv7 the task is created with. */
@Entity(tableName = "capture_queue", primaryKeys = ["userId", "id"])
public data class CaptureEntity(val userId: String, val id: String, val title: String, val createdAtMs: Long)
