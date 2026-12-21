package dev.ysntrkc.focusflow.timer

import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import dev.ysntrkc.focusflow.api.generated.TimerStatus
import kotlin.jvm.Synchronized
import kotlin.math.roundToLong

/**
 * Server time for the timer (design §3.3 rule 1), as web/src/timer/clock.ts does it.
 *
 * `serverNow()` is monotonic elapsed time plus the median offset of the last five `serverTime`
 * samples, so a wall-clock change on the device does not move the countdown. On Android the
 * monotonic source must be `SystemClock.elapsedRealtime()`, which keeps counting in deep sleep.
 *
 * @param monotonicMs a clock that only moves forward, in milliseconds from any origin.
 * @param wallClockMs the device's wall clock in epoch milliseconds; used only before the first
 *   sample and to convert server instants for the system (notification chronometer, alarms).
 */
public class ServerClock(
    private val monotonicMs: () -> Long,
    private val wallClockMs: () -> Long,
) {
    private var samples: List<Long> = emptyList()
    private var medianOffsetMs: Long = 0
    private var resyncPending = false

    /** Current server time in epoch milliseconds. */
    @Synchronized
    public fun serverNow(): Long =
        if (samples.isEmpty()) wallClockMs() else monotonicMs() + medianOffsetMs

    public val hasSample: Boolean
        @Synchronized get() = samples.isNotEmpty()

    public val offsetMs: Long
        @Synchronized get() = medianOffsetMs

    /** The next sample replaces the history, e.g. after the device wakes or the network changes. */
    @Synchronized
    public fun markResyncPending() {
        resyncPending = true
    }

    /** Records the `serverTime` of a response read at [monotonicAtMs]; returns the new offset. */
    @Synchronized
    public fun recordSample(serverTime: String, monotonicAtMs: Long = monotonicMs(), replace: Boolean = false): Long {
        val serverMs = parseInstantOrNull(serverTime) ?: return medianOffsetMs
        val sample = serverMs - monotonicAtMs
        samples = if (replace || resyncPending) {
            resyncPending = false
            listOf(sample)
        } else {
            samples.takeLast(MAX_SAMPLES - 1) + sample
        }
        medianOffsetMs = median(samples)
        return medianOffsetMs
    }

    @Synchronized
    public fun reset() {
        samples = emptyList()
        medianOffsetMs = 0
        resyncPending = false
    }

    /** Converts a server instant to the device's wall clock, for APIs that take wall-clock time. */
    public fun toDeviceEpochMs(serverInstant: String): Long? {
        val serverMs = parseInstantOrNull(serverInstant) ?: return null
        return wallClockMs() + (serverMs - serverNow())
    }

    /** Milliseconds left on [snapshot]: until `endsAt` while running, the frozen remainder while paused. */
    public fun remainingMs(snapshot: TimerSnapshot): Long = when (snapshot.status) {
        TimerStatus.RUNNING -> parseInstantOrNull(snapshot.endsAt)?.let { maxOf(0L, it - serverNow()) } ?: 0L
        TimerStatus.PAUSED -> snapshot.pausedRemainingMillis?.roundToLong()?.coerceAtLeast(0L)
            ?: snapshot.pausedRemainingSeconds?.let { maxOf(0L, it * 1000) }
            ?: 0L
        TimerStatus.IDLE -> 0L
    }

    private companion object {
        const val MAX_SAMPLES = 5

        fun median(values: List<Long>): Long {
            val sorted = values.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) {
                sorted[mid]
            } else {
                ((sorted[mid - 1] + sorted[mid]) / 2.0).roundToLong()
            }
        }
    }
}
