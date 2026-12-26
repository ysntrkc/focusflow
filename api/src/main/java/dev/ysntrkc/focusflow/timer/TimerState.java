package dev.ysntrkc.focusflow.timer;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import dev.ysntrkc.focusflow.exception.SegmentLimitException;
import dev.ysntrkc.focusflow.session.SegmentResponse;

record TimerState(
    long version,
    TimerStatus status,
    TimerPhase phase,
    TimerMode mode,
    ActiveSession active,
    Instant endsAt,
    Duration pausedRemaining,
    long cycleIndex,
    TimerPhase suggestedNextPhase,
    Integer suggestedBreakSeconds,
    UUID lastCompletedSessionId,
    Instant lastFocusedAt,
    Instant lastSeenAt,
    Instant lastCommandAt) {

  static TimerState initial() {
    return new TimerState(
        0,
        TimerStatus.IDLE,
        TimerPhase.FOCUS,
        TimerMode.TIMED,
        null,
        null,
        null,
        0,
        TimerPhase.FOCUS,
        null,
        null,
        null,
        null,
        null);
  }

  TimerState transition(
      TimerStatus nextStatus,
      TimerPhase nextPhase,
      TimerMode nextMode,
      ActiveSession nextActive,
      Instant nextEnd,
      Duration nextRemaining,
      Instant nextCommandAt) {
    return new TimerState(
        version + 1,
        nextStatus,
        nextPhase,
        nextMode,
        nextActive,
        nextEnd,
        nextRemaining,
        cycleIndex,
        suggestedNextPhase,
        null,
        lastCompletedSessionId,
        lastFocusedAt,
        lastSeenAt,
        nextCommandAt);
  }

  TimerState end(
      long nextCycleIndex,
      TimerPhase suggestion,
      Integer nextSuggestedBreakSeconds,
      UUID lastCompleted,
      Instant nextLastFocusedAt) {
    return new TimerState(
        version + 1,
        TimerStatus.IDLE,
        phase,
        TimerMode.TIMED,
        null,
        null,
        null,
        nextCycleIndex,
        suggestion,
        nextSuggestedBreakSeconds,
        lastCompleted,
        nextLastFocusedAt,
        null,
        null);
  }

  TimerState restartCycle() {
    return new TimerState(
        version,
        status,
        phase,
        mode,
        active,
        endsAt,
        pausedRemaining,
        0,
        suggestedNextPhase,
        suggestedBreakSeconds,
        lastCompletedSessionId,
        lastFocusedAt,
        lastSeenAt,
        lastCommandAt);
  }

  TimerState seenAt(Instant now) {
    if (status != TimerStatus.RUNNING || (lastSeenAt != null && !now.isAfter(lastSeenAt))) {
      return this;
    }
    return new TimerState(
        version,
        status,
        phase,
        mode,
        active,
        endsAt,
        pausedRemaining,
        cycleIndex,
        suggestedNextPhase,
        suggestedBreakSeconds,
        lastCompletedSessionId,
        lastFocusedAt,
        now,
        lastCommandAt);
  }

  TimerSnapshot snapshot(Instant now) {
    Instant segmentEnd = endsAt != null && endsAt.isBefore(now) ? endsAt : now;
    long seconds =
        active == null
            ? 0
            : SegmentResponse.totalDuration(active.segmentsAt(segmentEnd)).toSeconds();
    return new TimerSnapshot(
        version,
        status,
        phase,
        mode,
        active == null ? null : active.id(),
        active == null ? null : active.taskId(),
        active == null ? null : active.startedAt(),
        endsAt,
        pausedRemaining == null
            ? null
            : pausedRemaining.toSeconds() + (pausedRemaining.getNano() == 0 ? 0 : 1),
        pausedRemaining == null
            ? null
            : BigDecimal.valueOf(pausedRemaining.dividedBy(Duration.of(1, ChronoUnit.MICROS)), 3),
        seconds,
        cycleIndex,
        suggestedNextPhase,
        suggestedBreakSeconds,
        lastCompletedSessionId,
        now,
        active == null ? List.of() : active.closedSegments(),
        active == null ? null : active.segmentStartedAt(),
        active == null ? null : active.intent(),
        active == null ? null : active.longBreakEvery(),
        lastFocusedAt);
  }

  record ActiveSession(
      UUID id,
      Instant startedAt,
      UUID taskId,
      Instant segmentStartedAt,
      List<SegmentResponse> closedSegments,
      String intent,
      int longBreakEvery) {
    static final int MAX_SEGMENTS = 100;

    static void requireSegmentLimit(int count) {
      if (count > MAX_SEGMENTS) {
        throw new SegmentLimitException(
            "A focus session can contain at most " + MAX_SEGMENTS + " segments");
      }
    }

    List<SegmentResponse> segmentsAt(Instant at) {
      if (segmentStartedAt == null || !at.isAfter(segmentStartedAt)) {
        return closedSegments;
      }
      var segments = new ArrayList<>(closedSegments);
      segments.add(new SegmentResponse(taskId, segmentStartedAt, at));
      return List.copyOf(segments);
    }

    ActiveSession switchSegment(UUID nextTask, Instant at, Instant nextStart) {
      var segments = segmentsAt(at);
      if (nextStart != null) {
        requireSegmentLimit(segments.size() + 1);
        if (!segments.isEmpty() && segments.getLast().endedAt().isAfter(nextStart)) {
          nextStart = segments.getLast().endedAt();
        }
        if (segmentStartedAt != null && segmentStartedAt.isAfter(nextStart)) {
          nextStart = segmentStartedAt;
        }
      }
      return new ActiveSession(
          id, startedAt, nextTask, nextStart, segments, intent, longBreakEvery);
    }
  }
}
