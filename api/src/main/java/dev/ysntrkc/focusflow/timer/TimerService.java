package dev.ysntrkc.focusflow.timer;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.OfflineSyncRejectedException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.session.CompletedSessions;
import dev.ysntrkc.focusflow.session.SegmentResponse;
import dev.ysntrkc.focusflow.session.SessionSource;
import dev.ysntrkc.focusflow.settings.TimerSettingsReader;
import dev.ysntrkc.focusflow.task.TaskReferences;
import dev.ysntrkc.focusflow.timer.TimerRepository.ReceiptKind;
import dev.ysntrkc.focusflow.timer.TimerStateMachine.Decision;
import dev.ysntrkc.focusflow.timer.TimerStateMachine.Result;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class TimerService {
  private final TimerRepository timers;
  private final CompletedSessions sessions;
  private final TaskReferences tasks;
  private final TimerSettingsReader settings;
  private final ApplicationEventPublisher events;
  private final ObjectMapper mapper;
  private final Clock clock;
  private final TimerStateMachine machine = new TimerStateMachine();

  @Transactional
  public TimerSnapshot read(UUID userId) {
    TimerRow row = lockOrCreate(userId);
    Instant now = now();
    return observe(userId, row, now).snapshot(now);
  }

  @Transactional
  public TimerSnapshot readForStream(UUID userId) {
    TimerRow row = lockOrCreate(userId);
    Instant now = now();
    return expire(userId, row, now).snapshot(now);
  }

  @Transactional
  public void presence(UUID userId) {
    TimerRow row = lockOrCreate(userId);
    observe(userId, row, now());
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void lockForSessionEdit(UUID userId) {
    lockOrCreate(userId);
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public LiveFocus lockFocus(UUID userId) {
    TimerRow row = lockOrCreate(userId);
    Instant now = now();
    TimerState state = expire(userId, row, now);
    return state.active() == null
        ? new LiveFocus(null, List.of(), now)
        : new LiveFocus(state.active().id(), state.active().segmentsAt(now), now);
  }

  public record LiveFocus(UUID sessionId, List<SegmentResponse> segments, Instant at) {}

  // Rejecting a command leaves any expiry observed by this request committed.
  @Transactional(
      noRollbackFor = {
        ConflictException.class,
        ResourceNotFoundException.class,
        BusinessRuleException.class,
        OfflineSyncRejectedException.class
      })
  public TimerSnapshot command(UUID userId, TimerCommand command) {
    TimerRow row = lockOrCreate(userId);
    Instant now = now();
    TimerState state = observe(userId, row, now);
    var receipt = timers.receiptKind(userId, command.commandId());
    if (receipt.isPresent()) {
      if (receipt.get() == ReceiptKind.OFFLINE_SYNC) {
        throw new OfflineSyncRejectedException("The command id belongs to an offline sync");
      }
      return state.snapshot(now);
    }
    Result result = machine.apply(state, command, now, settings.longBreakEvery(userId));
    if (result.decision() == Decision.CONFLICT
        || (command.type() == TimerCommand.Type.START
            && sessions.exists(userId, command.sessionId()))) {
      throw new ConflictException(
          "The command conflicts with the current timer", Map.of("snapshot", state.snapshot(now)));
    }
    if (command.taskId() != null
        && (command.type() == TimerCommand.Type.START
            || command.type() == TimerCommand.Type.SWITCH_TASK)) {
      tasks.requireActiveForShare(userId, command.taskId());
    }
    long previousChange = row.getUserChangedVersion();
    persist(userId, row, result, now, SessionSource.LIVE);
    row.userChanged(result.state().version());
    row.expired(null, null);
    timers.record(
        userId,
        command.commandId(),
        now,
        result.state().version(),
        previousChange,
        result.storedSession() == null ? null : result.storedSession().id());
    publish(userId, result, now);
    timers.prune(userId);
    return result.state().snapshot(now);
  }

  @Transactional
  public void sweep(UUID userId) {
    timers.lock(userId).ifPresent(row -> expire(userId, row, now()));
  }

  TimerRow lockOrCreate(UUID userId) {
    return timers
        .lock(userId)
        .orElseGet(
            () -> {
              timers.initialize(userId, now());
              return timers.lock(userId).orElseThrow();
            });
  }

  private TimerState observe(UUID userId, TimerRow row, Instant now) {
    TimerState state = expire(userId, row, now);
    TimerState seen = state.seenAt(now);
    if (seen != state) {
      row.seenAt(seen.lastSeenAt());
    }
    return seen;
  }

  private TimerState expire(UUID userId, TimerRow row, Instant now) {
    Result expiry = expireLocked(userId, row, now);
    if (expiry.decision() == Decision.APPLIED) {
      publish(userId, expiry, now);
    }
    return expiry.state();
  }

  Result expireLocked(UUID userId, TimerRow row, Instant now) {
    return expireState(userId, row, row.state(mapper), now, SessionSource.LIVE);
  }

  Result expireState(
      UUID userId, TimerRow row, TimerState state, Instant now, SessionSource source) {
    Result expiry = machine.expire(state, now);
    if (expiry.decision() == Decision.APPLIED) {
      row.expired(
          expiry.storedSession() == null ? null : expiry.storedSession().id(), state.lastSeenAt());
      persist(userId, row, expiry, now, source);
    }
    return expiry;
  }

  private void persist(
      UUID userId, TimerRow row, Result result, Instant now, SessionSource source) {
    var session = result.storedSession();
    if (session != null) {
      sessions.store(
          userId,
          session.id(),
          session.startedAt(),
          session.endedAt(),
          session.outcome(),
          session.mode(),
          session.intent(),
          session.segments(),
          now,
          source,
          session.attendedUntil(),
          sessions.overlapsCounted(
              userId, session.startedAt(), session.endedAt(), session.segments()),
          row.getActiveSessionVersion());
    }
    row.update(result.state(), now, mapper);
  }

  void publish(UUID userId, Result result, Instant now) {
    var session = result.storedSession();
    events.publishEvent(
        new TimerChanged(
            userId, result.state().snapshot(now), session == null ? null : session.id()));
  }

  Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }
}
