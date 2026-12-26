package dev.ysntrkc.focusflow.timer;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import dev.ysntrkc.focusflow.session.SegmentResponse;
import dev.ysntrkc.focusflow.timer.TimerState.ActiveSession;
import lombok.Getter;
import lombok.Setter;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Entity
@Table(name = "timer_states")
class TimerRow {
  private static final TypeReference<List<SegmentResponse>> SEGMENTS = new TypeReference<>() {};

  @Id private UUID userId;

  @Enumerated(EnumType.STRING)
  private TimerStatus status;

  @Enumerated(EnumType.STRING)
  private TimerPhase phase;

  @Enumerated(EnumType.STRING)
  private TimerMode mode = TimerMode.TIMED;

  private UUID sessionId;
  private UUID taskId;
  private Instant startedAt;
  private Instant segmentStartedAt;

  @JdbcTypeCode(SqlTypes.JSON)
  private String closedSegments;

  private Instant endsAt;
  private Long pausedRemainingMicros;
  private String intent;
  private Integer longBreakEvery;
  private long cycleIndex;

  @Enumerated(EnumType.STRING)
  private TimerPhase suggestedNextPhase;

  private Integer suggestedBreakSeconds;
  private UUID lastCompletedSessionId;
  private Instant lastFocusedAt;
  @Getter private long version;
  @Getter private long userChangedVersion;
  @Getter private UUID expiredSessionId;
  @Getter private Instant expiredLastSeenAt;
  @Getter @Setter private long activeSessionVersion;
  private Instant lastSeenAt;
  private Instant lastCommandAt;
  private Instant updatedAt;

  TimerState state(ObjectMapper mapper) {
    ActiveSession active =
        sessionId == null
            ? null
            : new ActiveSession(
                sessionId,
                startedAt,
                taskId,
                segmentStartedAt,
                List.copyOf(mapper.readValue(closedSegments, SEGMENTS)),
                intent,
                longBreakEvery);
    return new TimerState(
        version,
        status,
        phase,
        mode == null ? TimerMode.TIMED : mode,
        active,
        endsAt,
        pausedRemainingMicros == null
            ? null
            : Duration.of(pausedRemainingMicros, ChronoUnit.MICROS),
        cycleIndex,
        suggestedNextPhase,
        suggestedBreakSeconds,
        lastCompletedSessionId,
        lastFocusedAt,
        lastSeenAt,
        lastCommandAt);
  }

  void userChanged(long version) {
    userChangedVersion = version;
  }

  void clearLastCompletedSession() {
    lastCompletedSessionId = null;
  }

  void expired(UUID id, Instant observedAt) {
    expiredSessionId = id;
    expiredLastSeenAt = id == null ? null : observedAt;
  }

  void seenAt(Instant at) {
    lastSeenAt = at;
  }

  void update(TimerState state, Instant now, ObjectMapper mapper) {
    var active = state.active();
    status = state.status();
    phase = state.phase();
    mode = state.mode();
    UUID nextSessionId = active == null ? null : active.id();
    if (!Objects.equals(sessionId, nextSessionId)) {
      activeSessionVersion = 0;
    }
    sessionId = nextSessionId;
    taskId = active == null ? null : active.taskId();
    startedAt = active == null ? null : active.startedAt();
    segmentStartedAt = active == null ? null : active.segmentStartedAt();
    closedSegments = active == null ? "[]" : mapper.writeValueAsString(active.closedSegments());
    endsAt = state.endsAt();
    pausedRemainingMicros =
        state.pausedRemaining() == null
            ? null
            : state.pausedRemaining().dividedBy(Duration.of(1, ChronoUnit.MICROS));
    intent = active == null ? null : active.intent();
    longBreakEvery = active == null ? null : active.longBreakEvery();
    cycleIndex = state.cycleIndex();
    suggestedNextPhase = state.suggestedNextPhase();
    suggestedBreakSeconds = state.suggestedBreakSeconds();
    lastCompletedSessionId = state.lastCompletedSessionId();
    lastFocusedAt = state.lastFocusedAt();
    version = state.version();
    lastSeenAt = state.lastSeenAt();
    lastCommandAt = state.lastCommandAt();
    updatedAt = now;
  }
}
