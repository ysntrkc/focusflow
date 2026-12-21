package dev.ysntrkc.focusflow.api

import io.ktor.http.HttpMethod
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthSessionTest {
    private val server = FakeServer()
    private val store = FakeTokenStore()
    private val auth = AuthSession(server.http, store) { server.now }

    @Test
    fun should_store_the_refresh_token_when_signing_in() = runTest {
        server.handler = { tokenJson(tokens("a1", "r1")) }

        val user = auth.signIn("alice@example.com", "secret")

        assertEquals(alice, user)
        assertEquals("r1", store.token)
        assertEquals("a1", auth.accessToken().value)
        assertEquals(AuthState.SignedIn(alice, offline = false), auth.state.value)
        val request = server.requests.single()
        assertEquals("auth/login", request.path)
        assertEquals("body", request.headers["X-Refresh-Transport"])
        assertTrue(request.bodyText.contains("\"email\":\"alice@example.com\""))
    }

    @Test
    fun should_sign_out_cleanly_when_the_token_cannot_be_stored() = runTest {
        store.failWrites = true
        server.handler = { if (it.path == "auth/login") tokenJson(tokens("a1", "r1")) else json("", io.ktor.http.HttpStatusCode.NoContent) }

        val error = assertFailsWith<ApiException> { auth.signIn("alice@example.com", "secret") }

        assertTrue(error.fatalSession)
        assertEquals(AuthState.SignedOut, auth.state.value)
        assertNull(auth.accessToken().value)
        // The fresh session is revoked so it does not linger on the server.
        val logout = server.requestsTo("auth/logout").single()
        assertTrue(logout.bodyText.contains("r1"))
    }

    @Test
    fun should_end_the_session_when_no_refresh_token_comes_back() = runTest {
        server.handler = { if (it.path == "auth/login") tokenJson(tokens("a1", null)) else json("", io.ktor.http.HttpStatusCode.NoContent) }

        val error = assertFailsWith<ApiException> { auth.signIn("alice@example.com", "secret") }

        assertTrue(error.fatalSession)
        assertEquals(AuthState.SignedOut, auth.state.value)
        assertNull(store.token)
    }

    @Test
    fun should_rotate_and_store_the_token_when_refreshing() = runTest {
        store.token = "r1"
        server.handler = { tokenJson(tokens("a2", "r2")) }

        val state = auth.restore(cachedUser = alice)

        assertEquals(AuthState.SignedIn(alice, offline = false), state)
        assertEquals("r2", store.token)
        assertEquals("a2", auth.accessToken().value)
        val request = server.requests.single()
        assertEquals("auth/refresh", request.path)
        assertEquals("body", request.headers["X-Refresh-Transport"])
        assertTrue(request.bodyText.contains("\"refreshToken\":\"r1\""))
    }

    @Test
    fun should_stay_signed_in_offline_when_the_network_is_down() = runTest {
        store.token = "r1"
        server.handler = { throw NetworkDown() }

        val state = auth.restore(cachedUser = alice)

        assertEquals(AuthState.SignedIn(alice, offline = true), state)
        assertEquals("r1", store.token)
    }

    @Test
    fun should_keep_the_session_when_the_server_fails_or_throttles() = runTest {
        for (status in listOf(500, 503, 429)) {
            store.token = "r1"
            server.handler = { problem(status) }
            val state = auth.restore(cachedUser = alice)
            assertEquals(AuthState.SignedIn(alice, offline = true), state, "status $status")
            assertEquals("r1", store.token)
        }
    }

    @Test
    fun should_wait_for_the_network_when_no_profile_is_cached() = runTest {
        store.token = "r1"
        server.handler = { throw NetworkDown() }

        assertEquals(AuthState.WaitingForNetwork, auth.restore(cachedUser = null))
        assertEquals("r1", store.token)
    }

    @Test
    fun should_sign_out_when_the_refresh_token_is_refused() = runTest {
        for (status in listOf(401, 403)) {
            store.token = "r1"
            server.handler = { problem(status) }
            assertEquals(AuthState.SignedOut, auth.restore(cachedUser = alice), "status $status")
            assertNull(store.token)
        }
    }

    @Test
    fun should_sign_out_when_the_refresh_answers_for_another_account() = runTest {
        store.token = "r1"
        server.handler = { tokenJson(tokens("a2", "r2", user = bob)) }

        assertEquals(AuthState.SignedOut, auth.restore(cachedUser = alice))
        assertNull(store.token)
    }

    @Test
    fun should_be_signed_out_when_nothing_is_stored() = runTest {
        assertEquals(AuthState.SignedOut, auth.restore(cachedUser = alice))
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun should_refresh_once_when_two_callers_refresh_with_the_same_token() = runTest {
        store.token = "r1"
        server.handler = { tokenJson(tokens("a${server.requests.size + 1}", "r${server.requests.size + 1}")) }
        auth.restore(cachedUser = alice)
        val seen = auth.accessToken().refreshCount

        val first = async { auth.refresh(seen) }
        val second = async { auth.refresh(seen) }

        assertEquals(first.await(), second.await())
        assertEquals(2, server.requestsTo("auth/refresh").size)
    }

    @Test
    fun should_revoke_and_clear_when_signing_out() = runTest {
        server.handler = { if (it.path == "auth/login") tokenJson(tokens("a1", "r1")) else json("", io.ktor.http.HttpStatusCode.NoContent) }
        auth.signIn("alice@example.com", "secret")

        auth.signOut()

        val logout = server.requestsTo("auth/logout").single()
        assertEquals(HttpMethod.Post, logout.method)
        assertEquals("Bearer a1", logout.headers["Authorization"])
        assertTrue(logout.bodyText.contains("\"refreshToken\":\"r1\""))
        assertNull(store.token)
        assertEquals(AuthState.SignedOut, auth.state.value)
    }

    @Test
    fun should_sign_out_locally_when_the_server_is_unreachable() = runTest {
        server.handler = { if (it.path == "auth/login") tokenJson(tokens("a1", "r1")) else throw NetworkDown() }
        auth.signIn("alice@example.com", "secret")

        auth.signOut()

        assertNull(store.token)
        assertEquals(AuthState.SignedOut, auth.state.value)
    }

    @Test
    fun should_mark_the_access_token_stale_shortly_before_it_expires() = runTest {
        server.handler = { tokenJson(tokens("a1", "r1", expiresIn = 60)) }
        auth.signIn("alice@example.com", "secret")

        server.now += 54_000
        assertEquals(false, auth.accessToken().stale)
        server.now += 1_000
        assertEquals(true, auth.accessToken().stale)
    }
}
