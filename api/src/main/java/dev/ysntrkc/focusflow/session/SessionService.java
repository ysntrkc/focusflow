package dev.ysntrkc.focusflow.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.common.VersionMatch;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import dev.ysntrkc.focusflow.exception.InvalidExcludeException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.exception.SegmentLimitException;
import dev.ysntrkc.focusflow.task.TaskReferences;
import dev.ysntrkc.focusflow.timer.TimerPhase;
import dev.ysntrkc.focusflow.timer.TimerService;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class SessionService {
  private static final Duration MAX_WINDOW = Duration.ofDays(62);
  private static final int MAX_SEGMENTS = 100;
  private final SessionRepository sessions;
  private final CompletedSessions completed;
  private final TaskReferences tasks;
  private final TimerService timers;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  @Transactional(readOnly = true)
  public List<SessionResponse> list(UUID userId, Instant from, Instant to) {
    if (!to.isAfter(from) || Duration.between(from, to).compareTo(MAX_WINDOW) > 0) {
      throw new FieldViolationException("to", "must be after from and at most 62 days later");
    }
    return sessions.history(userId, from, to).stream().map(SessionResponse::from).toList();
  }

  @Transactional(readOnly = true)
  public SessionResponse get(UUID userId, UUID id) {
    return sessions
        .findActive(new SessionKey(userId, id))
        .map(SessionResponse::from)
        .orElseThrow(() -> new ResourceNotFoundException("No such session"));
  }

  @Transactional(readOnly = true)
  public List<AssistantSession> pageForAssistant(
      UUID user,
      Instant from,
      Instant to,
      UUID taskId,
      UUID projectId,
      Instant before,
      UUID beforeId,
      int count) {
    var ids = sessions.assistantIds(user, from, to, taskId, projectId, before, beforeId, count);
    if (ids.isEmpty()) {
      return List.of();
    }
    return sessions.assistantRows(user, ids).stream()
        .map(
            session ->
                new AssistantSession(
                    session.getId().id(),
                    session.getStartedAt(),
                    session.getEndedAt(),
                    session.getPhase(),
                    session.getOutcome(),
                    session.getResumeNote() == null ? session.getIntent() : session.getResumeNote(),
                    session.getSource(),
                    session.isOverlaps(),
                    session.getAttendedUntil(),
                    session.segmentResponses()))
        .toList();
  }

  public record AssistantSession(
      UUID id,
      Instant startedAt,
      Instant endedAt,
      TimerPhase phase,
      SessionOutcome outcome,
      String note,
      SessionSource source,
      boolean overlaps,
      Instant attendedUntil,
      List<SegmentResponse> segments) {}

  @Transactional
  public SessionResponse create(UUID userId, CreateSessionRequest request) {
    var live = timers.lockFocus(userId);
    if (request.endedAt().isAfter(live.at())
        || !SegmentResponse.orderedWithin(
            request.segments(), request.startedAt(), request.endedAt())
        || SegmentResponse.totalDuration(request.segments()).isZero()) {
      throw new BusinessRuleException(
          "Session segments must be ordered within a past session and contain focus time");
    }
    var key = new SessionKey(userId, request.id());
    if (request.id().equals(live.sessionId()) || sessions.existsById(key)) {
      throw new ConflictException("The id is already in use");
    }
    var taskIds =
        request.segments().stream()
            .map(SegmentResponse::taskId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    if (!tasks.lockAllActiveForShare(userId, taskIds)) {
      throw new ResourceNotFoundException("No such task");
    }
    boolean overlaps =
        intersects(request.segments(), live.segments())
            || completed.overlapsCounted(
                userId, request.startedAt(), request.endedAt(), request.segments());
    var session =
        new FocusSession(
            key,
            request.startedAt(),
            request.endedAt(),
            SessionOutcome.COMPLETED,
            request.intent(),
            request.segments(),
            live.at(),
            SessionSource.MANUAL,
            null,
            overlaps);
    session.setResumeNote(request.resumeNote());
    session.setReturnLink(request.returnLink());
    sessions.saveAndFlush(session);
    changed(userId, request.id());
    return SessionResponse.from(session);
  }

  @Transactional
  public SessionResponse update(
      UUID userId, UUID id, String version, UpdateSessionRequest request) {
    request.validatePatchValues();
    timers.lockForSessionEdit(userId);
    FocusSession session = require(userId, id, version);
    PatchValue.apply(request.resumeNote(), session::setResumeNote);
    PatchValue.apply(request.returnLink(), session::setReturnLink);
    PatchValue.apply(request.intent(), session::setIntent);
    PatchValue.apply(request.rating(), session::setRating);
    PatchValue.apply(request.distractions(), session::setDistractions);
    if ((request.resumeNote() != null || request.returnLink() != null)
        && !session.getSegments().isEmpty()) {
      UUID lastTaskId = session.getSegments().getLast().response().taskId();
      if (lastTaskId != null) {
        tasks.copySessionNotes(userId, lastTaskId, request.resumeNote(), request.returnLink());
      }
    }
    session.edited(clock.instant());
    changed(userId, id);
    return SessionResponse.from(session);
  }

  @Transactional
  public void delete(UUID userId, UUID id, String version) {
    timers.lockForSessionEdit(userId);
    require(userId, id, version).delete(clock.instant());
    changed(userId, id);
  }

  @Transactional
  public void trim(UUID userId, UUID id, String version) {
    timers.lockForSessionEdit(userId);
    FocusSession session = require(userId, id, version);
    Instant cutoff = session.getAttendedUntil();
    if (cutoff == null) {
      throw new ConflictException("The session has no attendance cutoff");
    }
    var kept =
        session.segmentResponses().stream()
            .filter(segment -> segment.startedAt().isBefore(cutoff))
            .map(
                segment ->
                    new SegmentResponse(
                        segment.taskId(), segment.startedAt(), earlier(segment.endedAt(), cutoff)))
            .toList();
    Instant now = clock.instant();
    if (SegmentResponse.totalDuration(kept).compareTo(Duration.ofMinutes(1)) < 0) {
      session.markEditedAndDelete(now);
    } else {
      session.trim(kept, cutoff);
      session.clearAttendanceCutoff();
      session.edited(now);
    }
    changed(userId, id);
  }

  @Transactional
  public void exclude(UUID userId, UUID id, String version, ExcludeSessionRequest request) {
    timers.lockForSessionEdit(userId);
    FocusSession session = require(userId, id, version);
    if (session.getSource() != SessionSource.LIVE || session.isOverlaps()) {
      throw new ConflictException("Only counted live sessions can be edited by exclusion");
    }
    var result = SegmentResponse.subtract(session.segmentResponses(), request.from(), request.to());
    if (result.removed().isZero()) {
      throw new InvalidExcludeException("The exclusion must overlap a session segment");
    }
    if (result.segments().size() > MAX_SEGMENTS) {
      throw new SegmentLimitException(
          "A focus session can contain at most " + MAX_SEGMENTS + " segments");
    }
    Instant now = clock.instant();
    if (SegmentResponse.totalDuration(result.segments()).compareTo(Duration.ofMinutes(1)) < 0) {
      session.markEditedAndDelete(now);
    } else {
      session.exclude(result.segments());
      session.edited(now);
    }
    changed(userId, id);
  }

  @Transactional
  public void resolve(
      UUID userId, UUID id, String version, ResolveSessionRequest request, Language language) {
    if (request.action() == ResolveSessionRequest.Action.KEEP) {
      // Expire before loading the target and any sessions that could cover it.
      var live = timers.lockFocus(userId);
      FocusSession session = requireOverlap(userId, id, version);
      keep(userId, session, live, language);
    } else {
      timers.lockForSessionEdit(userId);
      requireOverlap(userId, id, version).markEditedAndDelete(clock.instant());
    }
    changed(userId, id);
  }

  private void keep(
      UUID userId, FocusSession session, TimerService.LiveFocus live, Language language) {
    var original = session.segmentResponses();
    if (intersects(original, live.segments())) {
      throw new ConflictException(
          language.pick(
              "Zamanlayıcı bitince tekrar dene", "Try again when the timer has finished"));
    }
    var coverage = new ArrayList<SegmentResponse>();
    for (var counted :
        sessions.countedBetween(userId, session.getStartedAt(), session.getEndedAt())) {
      var covering =
          counted.segmentResponses().stream()
              .filter(segment -> original.stream().anyMatch(segment::intersects))
              .toList();
      if (!covering.isEmpty()) {
        counted.edited(live.at());
        coverage.addAll(covering);
      }
    }
    coverage.sort(Comparator.comparing(SegmentResponse::startedAt));
    var kept = new ArrayList<SegmentResponse>();
    for (var segment :
        original.stream().filter(part -> part.startedAt().isBefore(part.endedAt())).toList()) {
      Instant cursor = segment.startedAt();
      for (var covered : coverage) {
        if (!covered.endedAt().isAfter(cursor)) {
          continue;
        }
        if (!covered.startedAt().isBefore(segment.endedAt())) {
          break;
        }
        if (cursor.isBefore(covered.startedAt())) {
          kept.add(new SegmentResponse(segment.taskId(), cursor, covered.startedAt()));
        }
        cursor = covered.endedAt();
      }
      if (cursor.isBefore(segment.endedAt())) {
        kept.add(new SegmentResponse(segment.taskId(), cursor, segment.endedAt()));
      }
    }
    if (kept.isEmpty()) {
      session.markEditedAndDelete(live.at());
    } else {
      session.keep(kept);
      session.edited(live.at());
    }
  }

  private static Instant earlier(Instant first, Instant second) {
    return first.isBefore(second) ? first : second;
  }

  private static boolean intersects(List<SegmentResponse> first, List<SegmentResponse> second) {
    return first.stream().anyMatch(segment -> second.stream().anyMatch(segment::intersects));
  }

  private FocusSession require(UUID userId, UUID id, String version) {
    FocusSession session =
        sessions
            .lockActive(new SessionKey(userId, id))
            .orElseThrow(() -> new ResourceNotFoundException("No such session"));
    VersionMatch.require(version, session.getVersion());
    return session;
  }

  private FocusSession requireOverlap(UUID userId, UUID id, String version) {
    FocusSession session = require(userId, id, version);
    if (!session.isOverlaps()) {
      throw new ConflictException("The session has no overlap to resolve");
    }
    return session;
  }

  private void changed(UUID userId, UUID id) {
    events.publishEvent(new SessionChanged(userId, id));
  }
}
