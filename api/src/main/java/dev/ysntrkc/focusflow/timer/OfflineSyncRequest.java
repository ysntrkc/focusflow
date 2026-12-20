package dev.ysntrkc.focusflow.timer;

import static dev.ysntrkc.focusflow.timer.TimerMode.FLOW;
import static dev.ysntrkc.focusflow.timer.TimerMode.TIMED;
import static dev.ysntrkc.focusflow.timer.TimerPhase.FOCUS;
import static dev.ysntrkc.focusflow.timer.TimerState.ActiveSession.MAX_SEGMENTS;
import static dev.ysntrkc.focusflow.timer.TimerStateMachine.FLOW_CAP_SECONDS;
import static dev.ysntrkc.focusflow.timer.TimerStateMachine.MAX_SUGGESTED_BREAK_SECONDS;
import static dev.ysntrkc.focusflow.timer.TimerStateMachine.MIN_SUGGESTED_BREAK_SECONDS;
import static dev.ysntrkc.focusflow.timer.TimerStatus.IDLE;
import static dev.ysntrkc.focusflow.timer.TimerStatus.PAUSED;
import static dev.ysntrkc.focusflow.timer.TimerStatus.RUNNING;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;

import dev.ysntrkc.focusflow.exception.OfflineSyncRejectedException;
import dev.ysntrkc.focusflow.session.SegmentResponse;
import dev.ysntrkc.focusflow.session.SessionOutcome;
import io.swagger.v3.oas.annotations.media.Schema;

record OfflineSyncRequest(
    @NotNull UUID syncId,
    @NotNull Long baseVersion,
    @NotNull List<UUID> appliedCommandIds,
    @NotNull Instant deviceNow,
    @NotNull List<OfflineSession> sessions,
    @NotNull LiveState live) {

  private static final Duration FLOW_CAP = Duration.ofSeconds(FLOW_CAP_SECONDS);

  enum OfflineOutcome {
    COMPLETED,
    INTERRUPTED,
    AUTO_COMPLETED;

    SessionOutcome storedOutcome() {
      return SessionOutcome.valueOf(name());
    }
  }

  record OfflineSession(
      @NotNull UUID id,
      @NotNull Instant startedAt,
      @NotNull Instant endedAt,
      @NotNull OfflineOutcome outcome,
      @Schema(
              implementation = TimerMode.class,
              types = {"string", "null"})
          TimerMode mode,
      @Schema(
              implementation = Instant.class,
              types = {"string", "null"})
          Instant attendedUntil,
      @Schema(
              implementation = String.class,
              types = {"string", "null"})
          String intent,
      @NotNull List<SegmentResponse> segments) {
    TimerMode effectiveMode() {
      return mode == null ? TIMED : mode;
    }
  }

  record LiveState(
      @NotNull TimerStatus status,
      @NotNull TimerPhase phase,
      @Schema(
              implementation = TimerMode.class,
              types = {"string", "null"})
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
              description =
                  "Exact paused remainder in milliseconds, with up to three decimal places",
              types = {"number", "null"})
          BigDecimal pausedRemainingMillis,
      @NotNull List<SegmentResponse> segments,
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
      @NotNull @Schema(minimum = "0", maximum = "10000") Long cycleIndex,
      @NotNull TimerPhase suggestedNextPhase,
      @Schema(
              implementation = Integer.class,
              types = {"integer", "null"},
              minimum = "300",
              maximum = "1800")
          Integer suggestedBreakSeconds) {

    private static final BigDecimal MAX_PAUSED_MILLIS = BigDecimal.valueOf(Long.MAX_VALUE, 3);

    TimerMode effectiveMode() {
      return mode == null ? TIMED : mode;
    }

    Duration pausedRemaining() {
      return pausedRemainingMillis == null
          ? null
          : Duration.of(
              pausedRemainingMillis.movePointRight(3).longValueExact(), ChronoUnit.MICROS);
    }

    void validate(Instant deviceNow) {
      require(
          status != null
              && phase != null
              && suggestedNextPhase != null
              && cycleIndex != null
              && cycleIndex >= 0
              && cycleIndex <= 10_000
              && segments != null,
          "Invalid live state");
      if (status == IDLE) {
        require(
            effectiveMode() == TIMED
                && sessionId == null
                && taskId == null
                && startedAt == null
                && endsAt == null
                && pausedRemainingSeconds == null
                && pausedRemainingMillis == null
                && segments.isEmpty()
                && segmentStartedAt == null
                && intent == null
                && longBreakEvery == null
                && (suggestedBreakSeconds == null
                    || (suggestedBreakSeconds >= MIN_SUGGESTED_BREAK_SECONDS
                        && suggestedBreakSeconds <= MAX_SUGGESTED_BREAK_SECONDS)),
            "Idle live state contains an active session");
        return;
      }
      require(suggestedBreakSeconds == null, "Active live state cannot carry suggested break");
      require(
          isClientId(sessionId)
              && validTime(startedAt)
              && !startedAt.isAfter(deviceNow)
              && longBreakEvery != null
              && longBreakEvery >= 1
              && longBreakEvery <= 12,
          "Invalid active session");
      require(
          (status == RUNNING
                  && validTime(endsAt)
                  && endsAt.isAfter(startedAt)
                  && pausedRemainingSeconds == null
                  && pausedRemainingMillis == null)
              || (status == PAUSED
                  && endsAt == null
                  && pausedRemainingMillis != null
                  && pausedRemainingMillis.signum() > 0
                  && pausedRemainingMillis.compareTo(MAX_PAUSED_MILLIS) <= 0
                  && pausedRemainingMillis.stripTrailingZeros().scale() <= 3),
          "Invalid running or paused deadline");
      if (phase != FOCUS) {
        require(effectiveMode() == TIMED, "Breaks cannot use flow mode");
        require(
            segments.isEmpty() && segmentStartedAt == null, "Breaks cannot contain focus segments");
        return;
      }
      Instant limit = deviceNow;
      if (status == RUNNING) {
        require(
            validTime(segmentStartedAt)
                && !segmentStartedAt.isAfter(deviceNow)
                && segmentStartedAt.isBefore(endsAt),
            "Invalid open segment");
        limit = segmentStartedAt;
      } else {
        require(segmentStartedAt == null, "A paused session cannot have an open segment");
      }
      int open = status == RUNNING ? 1 : 0;
      require(
          segments.size() + open <= MAX_SEGMENTS
              && SegmentResponse.orderedWithin(segments, startedAt, limit),
          "Invalid live segments");
      if (effectiveMode() == FLOW) {
        Duration closed = SegmentResponse.totalDuration(segments);
        Duration remaining =
            status == RUNNING ? Duration.between(segmentStartedAt, endsAt) : pausedRemaining();
        require(closed.plus(remaining).compareTo(FLOW_CAP) <= 0, "Flow budget exceeded");
      }
    }
  }

  void validateEnvelope(long currentVersion) {
    require(
        isClientId(syncId)
            && baseVersion != null
            && baseVersion >= 0
            && baseVersion <= currentVersion
            && appliedCommandIds != null
            && appliedCommandIds.stream().allMatch(OfflineSyncRequest::isClientId)
            && !appliedCommandIds.contains(syncId)
            && new HashSet<>(appliedCommandIds).size() == appliedCommandIds.size()
            && validTime(deviceNow)
            && sessions != null
            && live != null,
        "Invalid offline sync payload");
  }

  void validatePayload(Instant now, Instant lastCommandAt) {
    require(
        !deviceNow.isAfter(now.plusSeconds(5))
            && (lastCommandAt == null || !deviceNow.isBefore(lastCommandAt)),
        "Device time is outside the allowed range");
    live.validate(deviceNow);
    var ids = new HashSet<UUID>();
    if (live.sessionId() != null) {
      ids.add(live.sessionId());
    }
    for (var session : sessions) {
      require(
          session != null
              && isClientId(session.id())
              && ids.add(session.id())
              && session.outcome() != null
              && validTime(session.startedAt())
              && validTime(session.endedAt())
              && !session.endedAt().isAfter(deviceNow)
              && session.segments() != null
              && session.segments().size() <= MAX_SEGMENTS
              && SegmentResponse.orderedWithin(
                  session.segments(), session.startedAt(), session.endedAt()),
          "Invalid offline session");
      Duration total = SegmentResponse.totalDuration(session.segments());
      require(total.compareTo(Duration.ofMinutes(1)) >= 0, "Invalid offline session");
      if (session.effectiveMode() == FLOW) {
        require(total.compareTo(FLOW_CAP) <= 0, "Flow budget exceeded");
      }
      if (session.outcome() == OfflineOutcome.AUTO_COMPLETED) {
        require(
            session.effectiveMode() == FLOW
                && validTime(session.attendedUntil())
                && !session.attendedUntil().isBefore(session.startedAt())
                && !session.attendedUntil().isAfter(session.endedAt()),
            "AUTO_COMPLETED requires a flow session with attendedUntil within the session");
      } else {
        require(
            session.attendedUntil() == null,
            "attendedUntil is only valid for AUTO_COMPLETED offline sessions");
      }
    }
  }

  static boolean isClientId(UUID id) {
    return id != null && id.version() == 7 && id.variant() == 2;
  }

  // Use the four-digit year range of the API's date-time format.
  private static final Instant FIRST_INSTANT = Instant.parse("0001-01-01T00:00:00Z");
  private static final Instant LAST_INSTANT = Instant.parse("+10000-01-01T00:00:00Z");

  private static boolean validTime(Instant at) {
    return at != null && !at.isBefore(FIRST_INSTANT) && at.isBefore(LAST_INSTANT);
  }

  private static void require(boolean valid, String detail) {
    if (!valid) {
      throw new OfflineSyncRejectedException(detail);
    }
  }
}
