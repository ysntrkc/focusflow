package dev.ysntrkc.focusflow.api

import dev.ysntrkc.focusflow.api.generated.TokenPairResponse
import dev.ysntrkc.focusflow.api.generated.UserResponse
import dev.ysntrkc.focusflow.api.generated.UserRole
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf

class FakeTokenStore(var token: String? = null) : TokenStore {
    var failWrites = false
    var writes = 0

    override suspend fun read(): String? = token

    override suspend fun write(refreshToken: String) {
        if (failWrites) error("keystore unavailable")
        writes += 1
        token = refreshToken
    }

    override suspend fun clear() {
        token = null
    }
}

val alice = UserResponse(id = "019b0000-0000-7000-8000-00000000a11c", email = "alice@example.com", displayName = "Alice", role = UserRole.USER)
val bob = alice.copy(id = "019b0000-0000-7000-8000-000000000b0b", email = "bob@example.com", displayName = "Bob")

fun tokens(access: String, refresh: String?, user: UserResponse = alice, expiresIn: Long = 900) =
    TokenPairResponse(accessToken = access, refreshToken = refresh, expiresIn = expiresIn, user = user)

fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK): HttpResponseData =
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

fun MockRequestHandleScope.problem(status: Int, code: String? = null, detail: String? = null): HttpResponseData =
    respond(
        ApiJson.encodeToString(ApiProblem.serializer(), ApiProblem(status = status, code = code, detail = detail, title = "Problem")),
        HttpStatusCode.fromValue(status),
        headersOf(HttpHeaders.ContentType, "application/problem+json"),
    )

fun MockRequestHandleScope.tokenJson(pair: TokenPairResponse) = json(ApiJson.encodeToString(TokenPairResponse.serializer(), pair))

val HttpRequestData.path: String get() = url.encodedPath.removePrefix("/api/v1/")

val HttpRequestData.bodyText: String
    get() = when (val content = body) {
        is OutgoingContent.ByteArrayContent -> content.bytes().decodeToString()
        else -> ""
    }

/** A mock server whose handler is swapped per test; records every request. */
class FakeServer {
    val requests = mutableListOf<HttpRequestData>()
    var handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { error("unexpected ${it.url}") }
    var now = 1_766_000_000_000L
    val engine = MockEngine { request ->
        requests += request
        handler(request)
    }
    val http = createHttpClient(engine, "https://focusflow.test")

    fun requestsTo(path: String) = requests.filter { it.path == path }
}

class NetworkDown : RuntimeException("connection refused")
