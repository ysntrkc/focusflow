package dev.ysntrkc.focusflow.session;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.timer.TimerMode;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class CompletedSessions {
  private final SessionRepository sessions;

  public boolean exists(UUID userId, UUID sessionId) {
    return sessions.existsById(new SessionKey(userId, sessionId));
  }

  public boolean isFlow(UUID userId, UUID sessionId) {
    return sessions
        .findById(new SessionKey(userId, sessionId))
        .filter(session -> session.getMode() == TimerMode.FLOW)
        .isPresent();
  }

  public boolean isUnedited(UUID userId, UUID sessionId) {
    return sessions
        .findById(new SessionKey(userId, sessionId))
        .filter(session -> session.getDeletedAt() == null && session.getEditedAt() == null)
        .isPresent();
  }

  public long removeExpiry(UUID userId, UUID sessionId) {
    var session = sessions.findById(new SessionKey(userId, sessionId)).orElseThrow();
    long replacementVersion = Math.incrementExact(session.getVersion());
    sessions.delete(session);
    sessions.flush();
    return replacementVersion;
  }

  public UUID latestCountedTimerSessionId(UUID userId) {
    return sessions
        .findFirstByIdUserIdAndDeletedAtIsNullAndOverlapsFalseAndSourceNotOrderByEndedAtDescIdIdDesc(
            userId, SessionSource.MANUAL)
        .map(session -> session.getId().id())
        .orElse(null);
  }

  public Instant latestCountedTimerFocusEnd(UUID userId) {
    return sessions.latestCountedTimerFocusEnd(userId);
  }

  public boolean overlapsCounted(
      UUID userId, Instant start, Instant end, List<SegmentResponse> segments) {
    return sessions.countedBetween(userId, start, end).stream()
        .flatMap(session -> session.segmentResponses().stream())
        .anyMatch(covered -> segments.stream().anyMatch(covered::intersects));
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void store(
      UUID userId,
      UUID sessionId,
      Instant startedAt,
      Instant endedAt,
      SessionOutcome outcome,
      TimerMode mode,
      String intent,
      List<SegmentResponse> segments,
      Instant at,
      SessionSource source,
      Instant attendedUntil,
      boolean overlaps,
      long version) {
    sessions.saveAndFlush(
        new FocusSession(
            new SessionKey(userId, sessionId),
            startedAt,
            endedAt,
            outcome,
            mode,
            intent,
            segments,
            at,
            source,
            attendedUntil,
            overlaps,
            version));
  }
}
