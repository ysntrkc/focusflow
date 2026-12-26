package dev.ysntrkc.focusflow.timer;

import static dev.ysntrkc.focusflow.timer.TimerMode.FLOW;
import static dev.ysntrkc.focusflow.timer.TimerMode.TIMED;
import static dev.ysntrkc.focusflow.timer.TimerPhase.FOCUS;
import static dev.ysntrkc.focusflow.timer.TimerPhase.LONG_BREAK;
import static dev.ysntrkc.focusflow.timer.TimerPhase.SHORT_BREAK;
import static dev.ysntrkc.focusflow.timer.TimerStatus.IDLE;
import static dev.ysntrkc.focusflow.timer.TimerStatus.PAUSED;
import static dev.ysntrkc.focusflow.timer.TimerStatus.RUNNING;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.DurationRequiredException;
import dev.ysntrkc.focusflow.exception.FlowDurationException;
import dev.ysntrkc.focusflow.exception.FlowExtendException;
import dev.ysntrkc.focusflow.exception.InvalidExcludeException;
import dev.ysntrkc.focusflow.session.SegmentResponse;
import dev.ysntrkc.focusflow.session.SessionOutcome;
import dev.ysntrkc.focusflow.timer.TimerState.ActiveSession;

final class TimerStateMachine {
  static final int FLOW_CAP_SECONDS = 10_800;
  static final int MIN_SUGGESTED_BREAK_SECONDS = 300;
  static final int MAX_SUGGESTED_BREAK_SECONDS = 1_800;

  /** A focus that starts this long after the last one begins a new long-break cycle. */
  static final Duration CYCLE_IDLE_LIMIT = Duration.ofHours(2);

  private static final Duration MINIMUM_FOCUS = Duration.ofMinutes(1);

  record StoredSession(
      UUID id,
      Instant startedAt,
      Instant endedAt,
      SessionOutcome outcome,
      TimerMode mode,
      String intent,
      List<SegmentResponse> segments,
      Instant attendedUntil) {}

  enum Decision {
    UNCHANGED,
    APPLIED,
    CONFLICT
  }

  record Result(TimerState state, Decision decision, StoredSession storedSession) {
    static Result applied(TimerState state) {
      return new Result(state, Decision.APPLIED, null);
    }
  }

  Result expire(TimerState state, Instant now) {
    if (state.status() == RUNNING && !state.endsAt().isAfter(now)) {
      if (state.mode() == FLOW) {
        Instant cutoff =
            state.lastCommandAt() != null
                ? state.lastCommandAt()
                : (state.active().segmentStartedAt() != null
                    ? state.active().segmentStartedAt()
                    : state.active().startedAt());
        return finish(state, state.endsAt(), SessionOutcome.AUTO_COMPLETED, cutoff);
      }
      Instant attendedUntil =
          state.lastSeenAt().isBefore(state.endsAt().minusSeconds(120)) ? state.lastSeenAt() : null;
      var outcome =
          attendedUntil == null ? SessionOutcome.COMPLETED : SessionOutcome.AUTO_COMPLETED;
      return finish(state, state.endsAt(), outcome, attendedUntil);
    }
    return new Result(state, Decision.UNCHANGED, null);
  }

  Result apply(TimerState state, TimerCommand command, Instant now, int longBreakEvery) {
    if (command.expectedVersion() != state.version() || !canApply(state, command)) {
      return new Result(state, Decision.CONFLICT, null);
    }
    state = state.seenAt(now);
    return switch (command.type()) {
      case START -> start(state, command, now, longBreakEvery);
      case PAUSE -> pause(state, now);
      case RESUME -> resume(state, now);
      case EXTEND -> extend(state, command.extendSeconds());
      case FINISH ->
          finish(
              state,
              now,
              state.mode() == FLOW ? SessionOutcome.COMPLETED : SessionOutcome.INTERRUPTED,
              null);
      case DISCARD -> discard(state);
      case EXCLUDE -> exclude(state, command.from(), command.to(), now);
      case SWITCH_TASK -> switchTask(state, command.taskId(), now);
    };
  }

  private static boolean canApply(TimerState state, TimerCommand command) {
    if (command.type() == TimerCommand.Type.START) {
      return state.status() == IDLE;
    }
    if (state.status() == IDLE
        || (command.sessionId() != null && !command.sessionId().equals(state.active().id()))) {
      return false;
    }
    return switch (command.type()) {
      case PAUSE -> state.status() == RUNNING;
      case RESUME -> state.status() == PAUSED;
      case SWITCH_TASK, EXCLUDE -> state.phase() == FOCUS;
      default -> true;
    };
  }

  private static Result start(
      TimerState state, TimerCommand command, Instant now, int longBreakEvery) {
    TimerMode mode = command.mode() == null ? TIMED : command.mode();
    int durationSeconds;
    if (mode == FLOW) {
      if (command.phase() != FOCUS) {
        throw new BusinessRuleException("Flow mode is only valid for focus sessions");
      }
      if (command.durationSeconds() != null) {
        throw new FlowDurationException("Flow mode does not accept a duration");
      }
      durationSeconds = FLOW_CAP_SECONDS;
    } else {
      if (command.durationSeconds() == null) {
        throw new DurationRequiredException("Duration is required for timed mode");
      }
      durationSeconds = command.durationSeconds();
    }
    if (command.phase() == FOCUS
        && state.lastFocusedAt() != null
        && !now.isBefore(state.lastFocusedAt().plus(CYCLE_IDLE_LIMIT))) {
      state = state.restartCycle();
    }
    var active =
        new ActiveSession(
            command.sessionId(),
            now,
            command.taskId(),
            command.phase() == FOCUS ? now : null,
            List.of(),
            command.intent(),
            longBreakEvery);
    return Result.applied(
        state
            .transition(
                RUNNING, command.phase(), mode, active, now.plusSeconds(durationSeconds), null, now)
            .seenAt(now));
  }

  private static Result pause(TimerState state, Instant now) {
    var active = state.active().switchSegment(state.active().taskId(), now, null);
    return Result.applied(
        state.transition(
            PAUSED,
            state.phase(),
            state.mode(),
            active,
            null,
            Duration.between(now, state.endsAt()),
            state.lastCommandAt()));
  }

  private static Result resume(TimerState state, Instant now) {
    var active =
        state
            .active()
            .switchSegment(state.active().taskId(), now, state.phase() == FOCUS ? now : null);
    Instant resumedAt = active.segmentStartedAt() == null ? now : active.segmentStartedAt();
    return Result.applied(
        state
            .transition(
                RUNNING,
                state.phase(),
                state.mode(),
                active,
                resumedAt.plus(state.pausedRemaining()),
                null,
                now)
            .seenAt(now));
  }

  private static Result extend(TimerState state, int seconds) {
    if (state.mode() == FLOW) {
      throw new FlowExtendException("Flow sessions cannot be extended");
    }
    if (state.status() == PAUSED) {
      return Result.applied(
          state.transition(
              PAUSED,
              state.phase(),
              state.mode(),
              state.active(),
              null,
              state.pausedRemaining().plusSeconds(seconds),
              state.lastCommandAt()));
    }
    return Result.applied(
        state.transition(
            RUNNING,
            state.phase(),
            state.mode(),
            state.active(),
            state.endsAt().plusSeconds(seconds),
            null,
            state.lastCommandAt()));
  }

  private static Result exclude(TimerState state, Instant from, Instant to, Instant now) {
    if (!from.isBefore(to) || to.isAfter(now)) {
      throw new InvalidExcludeException("The exclusion must have positive duration and end by now");
    }

    var active = state.active();
    var closedResult = SegmentResponse.subtract(active.closedSegments(), from, to);
    var nextClosed = new ArrayList<>(closedResult.segments());
    Duration removed = closedResult.removed();

    if (state.status() == RUNNING) {
      Instant segmentStart = active.segmentStartedAt();
      Instant nextSegmentStart = segmentStart;
      if (segmentStart != null && segmentStart.isBefore(now) && to.isAfter(segmentStart)) {
        Instant overlapStart = segmentStart.isAfter(from) ? segmentStart : from;
        removed = removed.plus(Duration.between(overlapStart, to));
        if (segmentStart.isBefore(from)) {
          nextClosed.add(new SegmentResponse(active.taskId(), segmentStart, from));
        }
        nextSegmentStart = to;
      }
      if (removed.isZero()) {
        throw new InvalidExcludeException("The exclusion must overlap a focus segment");
      }
      ActiveSession.requireSegmentLimit(nextClosed.size() + 1);
      var next =
          new ActiveSession(
              active.id(),
              active.startedAt(),
              active.taskId(),
              nextSegmentStart,
              List.copyOf(nextClosed),
              active.intent(),
              active.longBreakEvery());
      return Result.applied(
          state.transition(
              RUNNING, FOCUS, state.mode(), next, state.endsAt().plus(removed), null, now));
    }

    if (removed.isZero()) {
      throw new InvalidExcludeException("The exclusion must overlap a focus segment");
    }
    ActiveSession.requireSegmentLimit(nextClosed.size() + 1);
    var next =
        new ActiveSession(
            active.id(),
            active.startedAt(),
            active.taskId(),
            null,
            List.copyOf(nextClosed),
            active.intent(),
            active.longBreakEvery());
    return Result.applied(
        state.transition(
            PAUSED, FOCUS, state.mode(), next, null, state.pausedRemaining().plus(removed), now));
  }

  private static Result switchTask(TimerState state, UUID taskId, Instant now) {
    var active = state.active().switchSegment(taskId, now, state.status() == RUNNING ? now : null);
    return Result.applied(
        state.transition(
            state.status(),
            state.phase(),
            state.mode(),
            active,
            state.endsAt(),
            state.pausedRemaining(),
            now));
  }

  private static Result discard(TimerState state) {
    return Result.applied(
        state.end(
            state.cycleIndex(),
            FOCUS,
            null,
            state.lastCompletedSessionId(),
            state.lastFocusedAt()));
  }

  private static Result finish(
      TimerState state, Instant endedAt, SessionOutcome outcome, Instant attendedUntil) {
    List<SegmentResponse> segments = state.active().segmentsAt(endedAt);
    Duration total = SegmentResponse.totalDuration(segments);
    if (state.phase() != FOCUS || total.compareTo(MINIMUM_FOCUS) < 0) {
      return discard(state);
    }
    long cycle = state.cycleIndex() == Long.MAX_VALUE ? Long.MAX_VALUE : state.cycleIndex() + 1;
    var active = state.active();
    TimerPhase suggestion = cycle % active.longBreakEvery() == 0 ? LONG_BREAK : SHORT_BREAK;
    Integer suggestedBreakSeconds =
        state.mode() == FLOW
            ? (int)
                Math.clamp(
                    (total.toSeconds() + 2) / 5,
                    MIN_SUGGESTED_BREAK_SECONDS,
                    MAX_SUGGESTED_BREAK_SECONDS)
            : null;
    return new Result(
        state.end(
            cycle, suggestion, suggestedBreakSeconds, active.id(), segments.getLast().endedAt()),
        Decision.APPLIED,
        new StoredSession(
            active.id(),
            active.startedAt(),
            endedAt,
            outcome,
            state.mode(),
            active.intent(),
            segments,
            attendedUntil));
  }
}
