package dev.ysntrkc.focusflow.api

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.request
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/** JSON settings shared by the client and local storage. */
public val ApiJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = false
}

/** Builds the HTTP client for [baseUrl] (for example `https://focusflow.ysntrkc.dev`). */
public fun createHttpClient(engine: HttpClientEngine, baseUrl: String): HttpClient = HttpClient(engine) {
    expectSuccess = false
    install(ContentNegotiation) { json(ApiJson) }
    defaultRequest { url(baseUrl.trimEnd('/') + "/api/v1/") }
}

/** Sends a request, turning transport failures into [NetworkException]. */
internal suspend fun HttpClient.send(block: HttpRequestBuilder.() -> Unit): HttpResponse = try {
    request(block)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    throw NetworkException(e)
}

/** Throws [ApiException] for an error status; otherwise returns the response. */
internal suspend fun HttpResponse.orThrow(): HttpResponse {
    if (status.value < 400) return this
    val text = try {
        bodyAsText()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ""
    }
    val problem = runCatching { ApiJson.decodeFromString(ApiProblem.serializer(), text) }.getOrNull()
        ?: ApiProblem(status = status.value, title = status.description)
    throw ApiException(status.value, problem, headers[HttpHeaders.RetryAfter])
}

internal val HttpResponse.isUnauthorized: Boolean get() = status == HttpStatusCode.Unauthorized
