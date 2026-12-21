package dev.ysntrkc.focusflow.data.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
public interface AccountDao {
    @Query("SELECT * FROM account WHERE slot = 0")
    public suspend fun get(): AccountEntity?

    @Upsert
    public suspend fun put(account: AccountEntity)

    @Query("DELETE FROM account")
    public suspend fun clear()
}

@Dao
public interface TimerDao {
    @Query("SELECT * FROM timer_snapshot WHERE userId = :userId")
    public suspend fun snapshot(userId: String): TimerSnapshotEntity?

    @Query("SELECT * FROM timer_snapshot WHERE userId = :userId")
    public fun observeSnapshot(userId: String): Flow<TimerSnapshotEntity?>

    @Upsert
    public suspend fun putSnapshot(snapshot: TimerSnapshotEntity)

    @Query("SELECT * FROM offline_timer WHERE userId = :userId")
    public suspend fun offline(userId: String): OfflineTimerEntity?

    @Query("SELECT * FROM offline_timer WHERE userId = :userId")
    public fun observeOffline(userId: String): Flow<OfflineTimerEntity?>

    @Upsert
    public suspend fun putOffline(entity: OfflineTimerEntity)

    @Query("DELETE FROM offline_timer WHERE userId = :userId")
    public suspend fun deleteOffline(userId: String)
}

@Dao
public interface MirrorDao {
    @Query("SELECT * FROM tasks WHERE userId = :userId")
    public fun observeTasks(userId: String): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE userId = :userId AND id = :id")
    public suspend fun task(userId: String, id: String): TaskEntity?

    @Upsert
    public suspend fun putTask(task: TaskEntity)

    @Query("SELECT * FROM projects WHERE userId = :userId")
    public fun observeProjects(userId: String): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM tags WHERE userId = :userId")
    public fun observeTags(userId: String): Flow<List<TagEntity>>

    @Query("SELECT * FROM day_plan WHERE userId = :userId AND date = :date")
    public fun observeDayPlan(userId: String, date: String): Flow<DayPlanEntity?>

    @Upsert
    public suspend fun putDayPlan(plan: DayPlanEntity)

    @Query("SELECT * FROM sessions WHERE userId = :userId ORDER BY startedAtMs DESC")
    public fun observeSessions(userId: String): Flow<List<SessionEntity>>

    @Upsert
    public suspend fun putSession(session: SessionEntity)

    @Query("DELETE FROM sessions WHERE userId = :userId AND id = :id")
    public suspend fun deleteSession(userId: String, id: String)

    @Query("SELECT * FROM settings WHERE userId = :userId")
    public fun observeSettings(userId: String): Flow<SettingsEntity?>

    @Query("SELECT * FROM settings WHERE userId = :userId")
    public suspend fun settings(userId: String): SettingsEntity?

    @Upsert
    public suspend fun putSettings(settings: SettingsEntity)

    @Transaction
    public suspend fun replaceTasks(userId: String, tasks: List<TaskEntity>) {
        deleteTasks(userId)
        insertTasks(tasks)
    }

    @Transaction
    public suspend fun replaceProjects(userId: String, projects: List<ProjectEntity>) {
        deleteProjects(userId)
        insertProjects(projects)
    }

    @Transaction
    public suspend fun replaceTags(userId: String, tags: List<TagEntity>) {
        deleteTags(userId)
        insertTags(tags)
    }

    /** Replaces the sessions that started at or after [from]; older rows age out. */
    @Transaction
    public suspend fun replaceSessions(userId: String, fromMs: Long, sessions: List<SessionEntity>) {
        deleteSessionsBefore(userId, fromMs)
        deleteSessionsFrom(userId, fromMs)
        insertSessions(sessions)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    public suspend fun insertTasks(tasks: List<TaskEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    public suspend fun insertProjects(projects: List<ProjectEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    public suspend fun insertTags(tags: List<TagEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    public suspend fun insertSessions(sessions: List<SessionEntity>)

    @Query("DELETE FROM tasks WHERE userId = :userId")
    public suspend fun deleteTasks(userId: String)

    @Query("DELETE FROM projects WHERE userId = :userId")
    public suspend fun deleteProjects(userId: String)

    @Query("DELETE FROM tags WHERE userId = :userId")
    public suspend fun deleteTags(userId: String)

    @Query("DELETE FROM sessions WHERE userId = :userId AND startedAtMs < :fromMs")
    public suspend fun deleteSessionsBefore(userId: String, fromMs: Long)

    @Query("DELETE FROM sessions WHERE userId = :userId AND startedAtMs >= :fromMs")
    public suspend fun deleteSessionsFrom(userId: String, fromMs: Long)
}

@Dao
public interface CaptureDao {
    @Query("SELECT * FROM capture_queue WHERE userId = :userId ORDER BY createdAtMs, id")
    public suspend fun pending(userId: String): List<CaptureEntity>

    @Query("SELECT * FROM capture_queue WHERE userId = :userId ORDER BY createdAtMs, id")
    public fun observe(userId: String): Flow<List<CaptureEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    public suspend fun insert(capture: CaptureEntity)

    @Query("DELETE FROM capture_queue WHERE userId = :userId AND id = :id")
    public suspend fun delete(userId: String, id: String)
}

/** Removes everything one user left on the device, at sign-out. */
@Dao
public interface SignOutDao {
    @Transaction
    public suspend fun clearUser(userId: String) {
        deleteSnapshot(userId)
        deleteOffline(userId)
        deleteTasks(userId)
        deleteProjects(userId)
        deleteTags(userId)
        deleteDayPlans(userId)
        deleteSessions(userId)
        deleteSettings(userId)
        deleteCaptures(userId)
        deleteAccount(userId)
    }

    @Query("DELETE FROM timer_snapshot WHERE userId = :userId") public suspend fun deleteSnapshot(userId: String)
    @Query("DELETE FROM offline_timer WHERE userId = :userId") public suspend fun deleteOffline(userId: String)
    @Query("DELETE FROM tasks WHERE userId = :userId") public suspend fun deleteTasks(userId: String)
    @Query("DELETE FROM projects WHERE userId = :userId") public suspend fun deleteProjects(userId: String)
    @Query("DELETE FROM tags WHERE userId = :userId") public suspend fun deleteTags(userId: String)
    @Query("DELETE FROM day_plan WHERE userId = :userId") public suspend fun deleteDayPlans(userId: String)
    @Query("DELETE FROM sessions WHERE userId = :userId") public suspend fun deleteSessions(userId: String)
    @Query("DELETE FROM settings WHERE userId = :userId") public suspend fun deleteSettings(userId: String)
    @Query("DELETE FROM capture_queue WHERE userId = :userId") public suspend fun deleteCaptures(userId: String)
    @Query("DELETE FROM account WHERE userId = :userId") public suspend fun deleteAccount(userId: String)
}
