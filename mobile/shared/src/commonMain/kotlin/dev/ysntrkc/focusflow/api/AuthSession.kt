package dev.ysntrkc.focusflow.api

import dev.ysntrkc.focusflow.api.generated.LoginRequest
import dev.ysntrkc.focusflow.api.generated.RefreshRequest
import dev.ysntrkc.focusflow.api.generated.RegisterRequest
import dev.ysntrkc.focusflow.api.generated.TokenPairResponse
import dev.ysntrkc.focusflow.api.generated.UserResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

public sealed interface AuthState {
    public data object SignedOut : AuthState

    /** A refresh token is stored but no profile is cached and the server cannot be reached yet. */
    public data object WaitingForNetwork : AuthState

    /** [offline] is true while the stored session could not be refreshed for a transient reason. */
    public data class SignedIn(val user: UserResponse, val offline: Boolean) : AuthState
}

/** The access token in use and how many refreshes produced it, for the 401-retry rule. */
public data class AccessToken(val value: String?, val refreshCount: Int, val stale: Boolean)

/**
 * The native sign-in flow of §3.5 and §3.10: auth calls send `X-Refresh-Transport: body`, the
 * refresh token goes to [TokenStore] after every login, register and refresh, the access token
 * stays in memory. One [Mutex] serialises refreshes. 401/403 on refresh signs out; network
 * errors, 5xx and 429 keep the stored token and the cached profile (signed in, offline).
 */
public class AuthSession(
    private val http: HttpClient,
    private val tokenStore: TokenStore,
    private val wallClockMs: () -> Long,
) {
    private val refreshMutex = Mutex()
    private val _state = MutableStateFlow<AuthState>(AuthState.SignedOut)
    public val state: StateFlow<AuthState> = _state.asStateFlow()

    private var accessToken: String? = null
    private var expiresAtMs: Long? = null
    private var refreshCount = 0
    private var user: UserResponse? = null

    /** Bumped on every sign-in and sign-out, so a late refresh cannot revive an ended session. */
    private var epoch = 0

    public val currentUser: UserResponse? get() = user

    public fun accessToken(): AccessToken {
        val expiresAt = expiresAtMs
        val stale = expiresAt != null && wallClockMs() >= expiresAt - STALE_SKEW_MS
        return AccessToken(accessToken, refreshCount, stale)
    }

    public suspend fun signIn(email: String, password: String): UserResponse =
        start(authCall("auth/login", LoginRequest(email = email, password = password)))

    public suspend fun register(request: RegisterRequest): UserResponse = start(authCall("auth/register", request))

    /**
     * Resumes the stored session at app start. [cachedUser] is the profile saved by the mirror, used
     * while the server cannot be reached.
     */
    public suspend fun restore(cachedUser: UserResponse?): AuthState {
        val stored = try {
            tokenStore.read()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (stored == null) {
            endLocally()
            return _state.value
        }
        user = cachedUser
        _state.value = cachedUser?.let { AuthState.SignedIn(it, offline = true) } ?: AuthState.WaitingForNetwork
        try {
            refresh(refreshCount)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // refresh() has already set the state: signed out, or still offline.
        }
        return _state.value
    }

    /**
     * Gets a new access token. [seenRefreshCount] is the count the caller's token came with: when a
     * refresh finished in the meantime its token is returned without another round trip.
     */
    public suspend fun refresh(seenRefreshCount: Int = refreshCount): String = refreshMutex.withLock {
        val current = accessToken
        if (current != null && seenRefreshCount != refreshCount) return@withLock current
        val myEpoch = epoch

        val stored = try {
            tokenStore.read()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (stored == null) {
            endLocally()
            throw ApiException(401, ApiProblem(title = "No stored session"))
        }

        val tokens = try {
            http.send {
                method = HttpMethod.Post
                url("auth/refresh")
                header(REFRESH_TRANSPORT, "body")
                contentType(ContentType.Application.Json)
                setBody(RefreshRequest(refreshToken = stored))
            }.orThrow().body<TokenPairResponse>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (myEpoch == epoch) {
                if (endsSession(e)) {
                    clearStoreQuietly()
                    endLocally()
                } else {
                    markOffline()
                }
            }
            throw e
        }

        if (myEpoch != epoch) throw ApiException(401, ApiProblem(title = "Session ended"))
        val known = user
        if (known != null && known.id != tokens.user.id) {
            clearStoreQuietly()
            endLocally()
            throw ApiException(401, ApiProblem(title = "Account mismatch"))
        }
        persist(tokens)
        if (myEpoch != epoch) throw ApiException(401, ApiProblem(title = "Session ended"))
        adopt(tokens)
        tokens.accessToken
    }

    /** Revokes the session on the server when it can, then always signs out locally. */
    public suspend fun signOut() {
        val (token, stored) = refreshMutex.withLock {
            epoch += 1
            accessToken to try {
                tokenStore.read()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        try {
            revoke(token, stored)
        } finally {
            clearStoreQuietly()
            endLocally()
        }
    }

    private suspend fun authCall(path: String, body: Any): TokenPairResponse = http.send {
        method = HttpMethod.Post
        url(path)
        header(REFRESH_TRANSPORT, "body")
        contentType(ContentType.Application.Json)
        setBody(body)
    }.orThrow().body()

    private suspend fun start(tokens: TokenPairResponse): UserResponse = refreshMutex.withLock {
        epoch += 1
        user = null
        persist(tokens)
        adopt(tokens)
        tokens.user
    }

    /** Writes the new refresh token; a missing token or a failed write ends the session cleanly. */
    private suspend fun persist(tokens: TokenPairResponse) {
        val refreshToken = tokens.refreshToken
        if (refreshToken == null) {
            revoke(tokens.accessToken, null)
            clearStoreQuietly()
            endLocally()
            throw ApiException(500, ApiProblem(title = "Missing refresh token"), fatalSession = true)
        }
        try {
            tokenStore.write(refreshToken)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            revoke(tokens.accessToken, refreshToken)
            clearStoreQuietly()
            endLocally()
            throw ApiException(500, ApiProblem(title = "Secret storage error"), fatalSession = true)
        }
    }

    private fun adopt(tokens: TokenPairResponse) {
        accessToken = tokens.accessToken
        expiresAtMs = wallClockMs() + tokens.expiresIn * 1000
        refreshCount += 1
        user = tokens.user
        _state.value = AuthState.SignedIn(tokens.user, offline = false)
    }

    private fun markOffline() {
        val known = user
        _state.value = if (known != null) AuthState.SignedIn(known, offline = true) else AuthState.WaitingForNetwork
    }

    private fun endLocally() {
        epoch += 1
        accessToken = null
        expiresAtMs = null
        user = null
        _state.value = AuthState.SignedOut
    }

    private suspend fun clearStoreQuietly() {
        try {
            tokenStore.clear()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Nothing more to do: the next launch finds a token the server no longer accepts.
        }
    }

    private suspend fun revoke(token: String?, refreshToken: String?) {
        try {
            http.send {
                method = HttpMethod.Post
                url("auth/logout")
                header(REFRESH_TRANSPORT, "body")
                token?.let { bearerAuth(it) }
                if (refreshToken != null) {
                    contentType(ContentType.Application.Json)
                    setBody(RefreshRequest(refreshToken = refreshToken))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best effort: the server expires the token on its own.
        }
    }

    private companion object {
        const val REFRESH_TRANSPORT = "X-Refresh-Transport"
        const val STALE_SKEW_MS = 5_000L
    }
}
