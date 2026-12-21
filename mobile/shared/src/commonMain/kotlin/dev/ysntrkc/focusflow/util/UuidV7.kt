package dev.ysntrkc.focusflow.util

import kotlin.jvm.Synchronized
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Client-generated UUIDv7 ids (RFC 9562), as web/src/lib/uuidv7.ts: a 48-bit millisecond
 * timestamp, a 12-bit counter seeded at random each millisecond so ids made in the same
 * millisecond still sort in creation order, and 62 random bits.
 */
@OptIn(ExperimentalUuidApi::class)
public class UuidV7(private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() }) {
    private var lastTimestamp = -1L
    private var sequence = 0

    @Synchronized
    public fun next(): String {
        val random = Uuid.random().toByteArray()
        var timestamp = nowMs()
        if (timestamp > lastTimestamp) {
            lastTimestamp = timestamp
            // Top bit cleared: at least 2048 increments before the counter has to bump the timestamp.
            sequence = ((random[0].toInt() and 0x07) shl 8) or (random[1].toInt() and 0xff)
        } else {
            sequence += 1
            if (sequence > 0x0fff) {
                lastTimestamp += 1
                sequence = 0
            }
            timestamp = lastTimestamp
        }

        val bytes = ByteArray(16)
        for (i in 0 until 6) bytes[i] = (timestamp ushr (8 * (5 - i))).toByte()
        bytes[6] = (0x70 or ((sequence ushr 8) and 0x0f)).toByte()
        bytes[7] = sequence.toByte()
        bytes[8] = ((random[2].toInt() and 0x3f) or 0x80).toByte()
        for (i in 9 until 16) bytes[i] = random[i - 6]
        return Uuid.fromByteArray(bytes).toString()
    }

    public companion object {
        private val default = UuidV7()

        /** A new id from the shared generator. */
        public fun generate(): String = default.next()
    }
}
