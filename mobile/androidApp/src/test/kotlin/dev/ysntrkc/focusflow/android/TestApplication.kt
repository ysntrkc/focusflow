package dev.ysntrkc.focusflow.android

import android.os.Looper
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import dev.ysntrkc.focusflow.android.push.Messaging
import dev.ysntrkc.focusflow.api.generated.PushConfigResponse
import dev.ysntrkc.focusflow.app.AppGraph
import dev.ysntrkc.focusflow.app.AppState
import dev.ysntrkc.focusflow.app.UserSession
import dev.ysntrkc.focusflow.data.db.FocusFlowDatabase
import dev.ysntrkc.focusflow.ui.Backend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.robolectric.Shadows.shadowOf
import kotlin.test.fail

/** The real application on Robolectric, with [backend] as its server. */
class TestApplication : FocusFlowApplication(), Configuration.Provider {
    /** Robolectric does not run the initializer that does this on a phone. */
    override val workManagerConfiguration: Configuration get() = Configuration.Builder().build()

    lateinit var backend: Backend
        private set
    private lateinit var scope: CoroutineScope

    override fun createGraph(scope: CoroutineScope): AppGraph {
        this.scope = scope
        val database = Room.inMemoryDatabaseBuilder<FocusFlowDatabase>(this)
            .setDriver(AndroidSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        return Backend(database, scope).also { backend = it }.graph
    }

    val messaging = FakeMessaging()

    override fun createMessaging() = messaging

    fun signIn(): UserSession {
        scope.launch { graph.signIn("deniz@example.com", "secret") }
        waitUntil("signed in") { graph.state.value is AppState.SignedIn }
        val session = (graph.state.value as AppState.SignedIn).session
        waitUntil("the timer is read") { session.timer.snapshot.value != null || !backend.online }
        return session
    }
}

/** Play services, without the phone. */
class FakeMessaging : Messaging {
    var project: String? = null
    var registered = false

    override fun prepare(config: PushConfigResponse) {
        project = config.projectId
    }

    override suspend fun register(): String {
        registered = true
        return "installation-1"
    }

    override suspend fun unregister() {
        registered = false
    }
}

val app: TestApplication get() = ApplicationProvider.getApplicationContext()

/** Runs the main looper while the database and the mock server work on their own threads. */
fun waitUntil(what: String, condition: () -> Boolean) {
    val deadline = System.nanoTime() + 5_000_000_000
    while (true) {
        shadowOf(Looper.getMainLooper()).idle()
        if (condition()) return
        if (System.nanoTime() > deadline) fail("Timed out: $what")
        Thread.sleep(5)
    }
}
