package dev.ysntrkc.focusflow.data.db

import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/** Schemas are committed under `shared/schemas/`; later versions use auto-migrations. */
@Database(
    entities = [
        AccountEntity::class,
        TimerSnapshotEntity::class,
        OfflineTimerEntity::class,
        TaskEntity::class,
        ProjectEntity::class,
        TagEntity::class,
        DayPlanEntity::class,
        SessionEntity::class,
        SettingsEntity::class,
        CaptureEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@ConstructedBy(FocusFlowDatabaseConstructor::class)
public abstract class FocusFlowDatabase : RoomDatabase() {
    public abstract fun accountDao(): AccountDao

    public abstract fun timerDao(): TimerDao

    public abstract fun mirrorDao(): MirrorDao

    public abstract fun captureDao(): CaptureDao

    public abstract fun signOutDao(): SignOutDao

    public companion object {
        public const val FILE_NAME: String = "focusflow.db"
    }
}

@Suppress("KotlinNoActualForExpect")
public expect object FocusFlowDatabaseConstructor : RoomDatabaseConstructor<FocusFlowDatabase> {
    override fun initialize(): FocusFlowDatabase
}

/** Finishes a platform builder with the bundled SQLite driver and the IO dispatcher. */
public fun RoomDatabase.Builder<FocusFlowDatabase>.buildFocusFlow(): FocusFlowDatabase =
    setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()
