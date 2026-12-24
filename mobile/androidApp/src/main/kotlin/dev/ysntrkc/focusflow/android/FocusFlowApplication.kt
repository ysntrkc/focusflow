package dev.ysntrkc.focusflow.android

import android.app.Application
import dev.ysntrkc.focusflow.android.push.FirebaseGateway
import dev.ysntrkc.focusflow.android.push.Messaging
import dev.ysntrkc.focusflow.android.push.Push
import dev.ysntrkc.focusflow.android.push.PushPreferences
import dev.ysntrkc.focusflow.android.sync.sendLaterWhenUnsent
import dev.ysntrkc.focusflow.android.sync.watchNetwork
import dev.ysntrkc.focusflow.android.timer.TimerSurfaces
import dev.ysntrkc.focusflow.app.AppGraph
import dev.ysntrkc.focusflow.app.UpdateCheck
import dev.ysntrkc.focusflow.platform.AndroidTokenStore
import dev.ysntrkc.focusflow.platform.androidHttpClient
import dev.ysntrkc.focusflow.platform.androidServerClock
import dev.ysntrkc.focusflow.platform.openDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** Holds the one [AppGraph] of the process, so it outlives the activity. */
open class FocusFlowApplication : Application() {
    lateinit var graph: AppGraph
        private set

    val preferences: DevicePreferences by lazy { DevicePreferences(this) }

    /** Everything the timer shows outside the app. */
    lateinit var timer: TimerSurfaces
        private set

    private val pushPreferences by lazy { PushPreferences(this) }

    val phone: AndroidPhoneAccess by lazy { AndroidPhoneAccess(this, pushPreferences) }

    /** Timer changes made on the user's other devices. */
    lateinit var push: Push
        private set

    /** Null in debug builds: a release has another signature and cannot be installed over them. */
    val updates: UpdateCheck? by lazy {
        if (BuildConfig.DEBUG) null
        else UpdateCheck(androidHttpClient(BuildConfig.API_ORIGIN), BuildConfig.VERSION_NAME, PreferencesDismissedUpdateStore(this), System::currentTimeMillis)
    }

    private val scope = MainScope()

    override fun onCreate() {
        super.onCreate()
        graph = createGraph(scope)
        timer = TimerSurfaces(this, graph, preferences, scope)
        timer.start()
        push = Push(this, graph, timer, pushPreferences, phone.notificationsAllowed, createMessaging(), scope)
        push.start()
        graph.start()
        watchNetwork(this, graph)
        scope.launch { sendLaterWhenUnsent(this@FocusFlowApplication, graph) }
    }

    /** Tests replace the network and the stores. */
    protected open fun createGraph(scope: CoroutineScope) = AppGraph(
        http = androidHttpClient(BuildConfig.API_ORIGIN),
        tokenStore = AndroidTokenStore(this),
        database = openDatabase(this),
        clock = androidServerClock(),
        wallClockMs = System::currentTimeMillis,
        scope = scope,
        finishedStore = PreferencesFinishedFocusStore(this),
    )

    protected open fun createMessaging(): Messaging = FirebaseGateway(this)

    /** Work that a closing dialog must not cancel. */
    fun launch(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(block = block)

    fun setVisible(visible: Boolean) {
        graph.setForeground(visible)
        timer.setVisible(visible)
        if (!visible) return
        phone.refresh()
        updates?.let { scope.launch { it.check() } }
    }
}
