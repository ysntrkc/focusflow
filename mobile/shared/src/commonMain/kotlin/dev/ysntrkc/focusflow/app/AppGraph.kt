package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.AuthSession
import dev.ysntrkc.focusflow.api.AuthState
import dev.ysntrkc.focusflow.api.FocusFlowApi
import dev.ysntrkc.focusflow.api.TokenStore
import dev.ysntrkc.focusflow.data.Mirror
import dev.ysntrkc.focusflow.data.db.FocusFlowDatabase
import dev.ysntrkc.focusflow.timer.ServerClock
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

public sealed interface AppState {
    /** The stored session is being read. */
    public data object Loading : AppState

    public data object SignedOut : AppState

    /** Signed in before, but nothing is cached and the server cannot be reached yet. */
    public data object WaitingForNetwork : AppState

    public data class SignedIn(val session: UserSession) : AppState
}

/**
 * The app's objects, wired by hand (§3.13): one per process, held by the Android application. It
 * owns the sign-in state and, while signed in, the [UserSession] every screen reads from.
 *
 * @param scope lives as long as the process and runs on one thread (the main one on Android).
 */
public class AppGraph(
    private val http: HttpClient,
    tokenStore: TokenStore,
    private val database: FocusFlowDatabase,
    private val clock: ServerClock,
    private val wallClockMs: () -> Long,
    private val scope: CoroutineScope,
    private val finishedStore: FinishedFocusStore = MemoryFinishedFocusStore(),
) {
    private val auth = AuthSession(http, tokenStore, wallClockMs)
    private val visible = MutableStateFlow(false)
    private val service = MutableStateFlow(false)
    private val restored = MutableStateFlow(false)
    private var session: UserSession? = null

    private val _state = MutableStateFlow<AppState>(AppState.Loading)
    public val state: StateFlow<AppState> = _state.asStateFlow()

    /** Reads the stored session and starts following the sign-in state; call once. */
    public fun start() {
        scope.launch {
            combine(auth.state, restored) { state, done -> if (!done && state == AuthState.SignedOut) null else state }
                .collect { it?.let { state -> onAuthState(state) } }
        }
        scope.launch {
            try {
                auth.restore(Mirror.cachedAccount(database.accountDao()))
            } finally {
                restored.value = true
            }
        }
        scope.launch {
            combine(auth.state, visible, service) { state, visible, service -> (visible || service) && state == AuthState.WaitingForNetwork }
                .collectLatest { waiting -> while (waiting) { delay(RETRY_MS); refreshQuietly() } }
        }
    }

    /** The app came to the foreground or left it. */
    public fun setForeground(visible: Boolean) {
        this.visible.value = visible
    }

    /** The timer service runs: the session then stays connected with the app out of sight (§3.13). */
    public fun setServiceRunning(running: Boolean) {
        service.value = running
    }

    /** The phone has a network again, or another one: no need to wait for the next retry. */
    public fun networkReturned() {
        session?.networkReturned()
    }

    /** Throws `ApiException` or `NetworkException`, for the sign-in form to show. */
    public suspend fun signIn(email: String, password: String) {
        auth.signIn(email.trim(), password)
    }

    /**
     * Signs out and removes everything the account left on the device. It runs in the app's scope:
     * the screen that asked for it leaves as soon as the state changes, before the rows are gone.
     */
    public suspend fun signOut() {
        scope.launch {
            val userId = auth.currentUser?.id
            val ending = session
            auth.signOut()
            ending?.closeAndJoin()
            finishedStore.write(null)
            if (userId != null) database.signOutDao().clearUser(userId)
        }.join()
    }

    private suspend fun onAuthState(state: AuthState) {
        when (state) {
            // A session the server ended keeps its rows, so time queued offline is still sent after
            // the next sign-in; only signOut() clears them.
            AuthState.SignedOut -> {
                closeSession()
                _state.value = AppState.SignedOut
            }
            AuthState.WaitingForNetwork -> {
                closeSession()
                _state.value = AppState.WaitingForNetwork
            }
            is AuthState.SignedIn -> {
                if (!state.offline) Mirror.rememberAccount(database.accountDao(), state.user)
                val current = session?.takeIf { it.user.id == state.user.id } ?: openSession(state)
                _state.value = AppState.SignedIn(current)
            }
        }
    }

    private fun openSession(state: AuthState.SignedIn): UserSession {
        closeSession()
        clock.reset()
        return UserSession(
            state.user, http, auth, FocusFlowApi(http, auth), database, clock, wallClockMs, visible, service, finishedStore, scope,
        ).also { session = it }
    }

    private fun closeSession() {
        session?.close()
        session = null
    }

    private suspend fun refreshQuietly() {
        try {
            auth.refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Still offline, or signed out: the auth state already says which.
        }
    }

    private companion object {
        const val RETRY_MS = 5_000L
    }
}
