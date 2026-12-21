package dev.ysntrkc.focusflow.timer

import kotlin.time.Instant

/** Formats epoch milliseconds as the API does: UTC ISO-8601 with milliseconds only when non-zero. */
public fun formatInstant(epochMs: Long): String = Instant.fromEpochMilliseconds(epochMs).toString()

/** Parses an ISO-8601 instant into epoch milliseconds. */
public fun parseInstant(iso: String): Long = Instant.parse(iso).toEpochMilliseconds()

/** Like [parseInstant] but returns null for a missing or malformed value. */
public fun parseInstantOrNull(iso: String?): Long? =
    iso?.let { runCatching { parseInstant(it) }.getOrNull() }
