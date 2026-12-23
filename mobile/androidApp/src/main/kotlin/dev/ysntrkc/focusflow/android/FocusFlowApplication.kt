package dev.ysntrkc.focusflow.android

import android.app.Application
import dev.ysntrkc.focusflow.app.AppGraph
import dev.ysntrkc.focusflow.platform.AndroidTokenStore
import dev.ysntrkc.focusflow.platform.androidHttpClient
import dev.ysntrkc.focusflow.platform.androidServerClock
import dev.ysntrkc.focusflow.platform.openDatabase
import kotlinx.coroutines.MainScope

/** Holds the one [AppGraph] of the process, so it outlives the activity. */
class FocusFlowApplication : Application() {
    lateinit var graph: AppGraph
        private set

    val preferences: DevicePreferences by lazy { DevicePreferences(this) }

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(
            http = androidHttpClient(BuildConfig.API_ORIGIN),
            tokenStore = AndroidTokenStore(this),
            database = openDatabase(this),
            clock = androidServerClock(),
            wallClockMs = System::currentTimeMillis,
            scope = MainScope(),
        )
        graph.start()
    }
}
