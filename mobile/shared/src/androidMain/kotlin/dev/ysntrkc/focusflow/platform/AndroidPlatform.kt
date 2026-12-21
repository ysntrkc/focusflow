package dev.ysntrkc.focusflow.platform

import android.content.Context
import android.os.SystemClock
import androidx.room3.Room
import dev.ysntrkc.focusflow.data.db.FocusFlowDatabase
import dev.ysntrkc.focusflow.data.db.buildFocusFlow
import dev.ysntrkc.focusflow.timer.ServerClock
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import dev.ysntrkc.focusflow.api.createHttpClient

/** Opens the app database in the app's private storage. */
public fun openDatabase(context: Context): FocusFlowDatabase =
    Room.databaseBuilder<FocusFlowDatabase>(
        context = context.applicationContext,
        name = context.applicationContext.getDatabasePath(FocusFlowDatabase.FILE_NAME).absolutePath,
    ).buildFocusFlow()

/**
 * Server time on the phone: `elapsedRealtime()` keeps counting in deep sleep, unlike
 * `System.nanoTime()` and `TimeSource.Monotonic` (§3.13).
 */
public fun androidServerClock(): ServerClock =
    ServerClock(monotonicMs = SystemClock::elapsedRealtime, wallClockMs = System::currentTimeMillis)

public fun androidHttpClient(baseUrl: String): HttpClient = createHttpClient(OkHttp.create(), baseUrl)
