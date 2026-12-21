package dev.ysntrkc.focusflow.api

import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import kotlinx.serialization.Serializable

/**
 * An RFC 9457 problem as the api sends it. Every field is optional so a proxy's error page or a
 * partial body still maps; [snapshot] is present on timer conflicts (`TimerConflictProblem`).
 */
@Serializable
public data class ApiProblem(
    val type: String? = null,
    val title: String? = null,
    val status: Int? = null,
    val detail: String? = null,
    val instance: String? = null,
    val code: String? = null,
    val traceId: String? = null,
    val snapshot: TimerSnapshot? = null,
)

/** The server answered with an error status. */
public class ApiException(
    public val status: Int,
    public val problem: ApiProblem,
    public val retryAfter: String? = null,
    /** The session cannot continue (no refresh token came back, or it could not be stored). */
    public val fatalSession: Boolean = false,
) : Exception(problem.detail ?: problem.title ?: "HTTP $status") {
    public val isTransient: Boolean get() = !fatalSession && (status == 429 || status >= 500)
}

/** The request did not get an answer: no network, DNS, TLS, timeout or a broken response. */
public class NetworkException(cause: Throwable) : Exception(cause.message ?: "Network request failed", cause)

/** True when [error] is a refresh failure that must sign the user out (§3.10). */
public fun endsSession(error: Throwable): Boolean =
    error is ApiException && (error.fatalSession || error.status == 401 || error.status == 403)
