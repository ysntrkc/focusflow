package dev.ysntrkc.focusflow.timer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import dev.ysntrkc.focusflow.session.SegmentResponse;
import io.swagger.v3.oas.annotations.media.Schema;

public record TimerSnapshot(
    long version,
    TimerStatus status,
    TimerPhase phase,
    TimerMode mode,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID sessionId,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID taskId,
    @Schema(
            implementation = Instant.class,
            types = {"string", "null"})
        Instant startedAt,
    @Schema(
            implementation = Instant.class,
            types = {"string", "null"})
        Instant endsAt,
    @Schema(
            implementation = Long.class,
            types = {"integer", "null"})
        Long pausedRemainingSeconds,
    @Schema(
            description = "Exact paused remainder in milliseconds, with up to three decimal places",
            types = {"number", "null"})
        BigDecimal pausedRemainingMillis,
    long focusedSeconds,
    long cycleIndex,
    TimerPhase suggestedNextPhase,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"})
        Integer suggestedBreakSeconds,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID lastCompletedSessionId,
    Instant serverTime,
    List<SegmentResponse> segments,
    @Schema(
            implementation = Instant.class,
            types = {"string", "null"})
        Instant segmentStartedAt,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String intent,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"})
        Integer longBreakEvery,
    @Schema(
            description = "End of the last focused segment that advanced the cycle",
            implementation = Instant.class,
            types = {"string", "null"})
        Instant lastFocusedAt) {}
