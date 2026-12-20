package dev.ysntrkc.focusflow.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import dev.ysntrkc.focusflow.exception.InvalidExcludeException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.exception.SegmentLimitException;
import dev.ysntrkc.focusflow.task.TaskReferences;
import dev.ysntrkc.focusflow.timer.TimerService;

@ExtendWith(MockitoExtension.class)
class SessionServiceTest {
  private static final Instant AT = Instant.parse("2026-12-15T09:00:00Z");
  @Mock private SessionRepository sessions;
  @Mock private TaskReferences tasks;
  @Mock private TimerService timers;
  @Mock private CompletedSessions completed;
  @Mock private ApplicationEventPublisher events;

  @Test
  void should_copyOnlyEditedNotesToTheLastTask_when_historyIsPatched() {
    // Given
    var user = UuidV7.generate();
    var id = UuidV7.generate();
    var task = UuidV7.generate();
    var key = new SessionKey(user, id);
    var end = AT.plusSeconds(75);
    var segments =
        List.of(
            new SegmentResponse(UuidV7.generate(), AT, AT.plusSeconds(20)),
            new SegmentResponse(task, AT.plusSeconds(25), end));
    var session =
        new FocusSession(
            key,
            AT,
            end,
            SessionOutcome.INTERRUPTED,
            null,
            segments,
            end,
            SessionSource.LIVE,
            null,
            false);
    session.setResumeNote("Previous note");
    session.setReturnLink("file:///tmp/draft");
    given(sessions.lockActive(key)).willReturn(Optional.of(session));
    PatchValue<String> clearNote = new PatchValue<>(null);

    // When
    var response =
        service()
            .update(user, id, "0", new UpdateSessionRequest(clearNote, null, null, null, null));

    // Then
    assertThat(response.resumeNote()).isNull();
    assertThat(response.returnLink()).isEqualTo("file:///tmp/draft");
    assertThat(response.focusedSeconds()).isEqualTo(70);
    then(tasks).should().copySessionNotes(user, task, clearNote, null);
  }

  @Test
  void should_rejectAnOversizedWindow_when_listingSessions() {
    // Given / When / Then
    assertThatThrownBy(() -> service().list(UuidV7.generate(), AT, AT.plus(Duration.ofDays(63))))
        .isInstanceOf(FieldViolationException.class);
    then(sessions).shouldHaveNoInteractions();
  }

  @ParameterizedTest
  @CsvSource({"OFFLINE,false", "MANUAL,false", "LIVE,true"})
  void should_rejectAnIneligibleSession_when_excluding(SessionSource source, boolean flagged) {
    var session = session(source, flagged);
    var key = session.getId();
    assertThatThrownBy(
            () ->
                service()
                    .exclude(
                        key.userId(),
                        key.id(),
                        "0",
                        new ExcludeSessionRequest(AT, AT.plusSeconds(15))))
        .isInstanceOf(ConflictException.class);
    assertThat(session.getVersion()).isZero();
    then(events).shouldHaveNoInteractions();
  }

  @ParameterizedTest
  @ValueSource(longs = {25, 120})
  void should_rejectRangesInGapsOrPastTheEnd_when_excluding(long from) {
    var session = session(SessionSource.LIVE, false);
    var key = session.getId();
    assertThatThrownBy(
            () ->
                service()
                    .exclude(
                        key.userId(),
                        key.id(),
                        "0",
                        new ExcludeSessionRequest(AT.plusSeconds(from), AT.plusSeconds(from + 10))))
        .isInstanceOf(InvalidExcludeException.class);
    assertThat(session.getVersion()).isZero();
    then(events).shouldHaveNoInteractions();
  }

  @Test
  void should_preserveSessionBoundsAndAttendance_when_excludingTheTail() {
    var cutoff = AT.plusSeconds(100);
    var session = session(SessionSource.LIVE, false, cutoff);
    var key = session.getId();
    var newEnd = AT.plusSeconds(80);
    service()
        .exclude(
            key.userId(), key.id(), "0", new ExcludeSessionRequest(newEnd, AT.plusSeconds(150)));

    assertThat(session.getStartedAt()).isEqualTo(AT);
    assertThat(session.getEndedAt()).isEqualTo(AT.plusSeconds(120));
    assertThat(session.getOutcome()).isEqualTo(SessionOutcome.INTERRUPTED);
    assertThat(session.getAttendedUntil()).isEqualTo(cutoff);
    assertThat(session.isConfirmed()).isFalse();
    assertThat(session.getEditedAt()).isEqualTo(AT.plusSeconds(120));
    assertThat(session.getVersion()).isEqualTo(1);
    assertThat(SegmentResponse.totalDuration(session.segmentResponses()))
        .isEqualTo(Duration.ofSeconds(60));
    then(timers).should().lockForSessionEdit(key.userId());
    then(events).should().publishEvent(new SessionChanged(key.userId(), key.id()));
  }

  @Test
  void should_rejectA101stSegment_when_excludingFromAFinishedSession() {
    var key = new SessionKey(UuidV7.generate(), UuidV7.generate());
    var segments =
        java.util.stream.IntStream.range(0, 100)
            .mapToObj(
                i -> new SegmentResponse(null, AT.plusSeconds(i * 3L), AT.plusSeconds(i * 3L + 3)))
            .toList();
    var end = AT.plusSeconds(300);
    var session =
        new FocusSession(
            key,
            AT,
            end,
            SessionOutcome.INTERRUPTED,
            null,
            segments,
            end,
            SessionSource.LIVE,
            null,
            false);
    given(sessions.lockActive(key)).willReturn(Optional.of(session));

    assertThatThrownBy(
            () ->
                service()
                    .exclude(
                        key.userId(),
                        key.id(),
                        "0",
                        new ExcludeSessionRequest(AT.plusSeconds(1), AT.plusSeconds(2))))
        .isInstanceOf(SegmentLimitException.class);
    assertThat(session.getVersion()).isZero();
    assertThat(session.segmentResponses()).isEqualTo(segments);
    then(events).shouldHaveNoInteractions();
  }

  @Test
  void should_returnActiveSessionOrThrowNotFound_when_gettingById() {
    var key = new SessionKey(UuidV7.generate(), UuidV7.generate());
    var end = AT.plusSeconds(120);
    var session =
        new FocusSession(
            key,
            AT,
            end,
            SessionOutcome.COMPLETED,
            null,
            List.of(new SegmentResponse(null, AT, end)),
            end,
            SessionSource.LIVE,
            null,
            false);
    given(sessions.findActive(key)).willReturn(Optional.of(session));
    var missing = new SessionKey(key.userId(), UuidV7.generate());
    given(sessions.findActive(missing)).willReturn(Optional.empty());

    var response = service().get(key.userId(), key.id());
    assertThat(response.id()).isEqualTo(key.id());
    assertThat(response.version()).isZero();
    assertThat(response.source()).isEqualTo(SessionSource.LIVE);
    assertThatThrownBy(() -> service().get(missing.userId(), missing.id()))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  private FocusSession session(SessionSource source, boolean flagged) {
    return session(source, flagged, null);
  }

  private FocusSession session(SessionSource source, boolean flagged, Instant attendedUntil) {
    var key = new SessionKey(UuidV7.generate(), UuidV7.generate());
    var end = AT.plusSeconds(120);
    var session =
        new FocusSession(
            key,
            AT,
            end,
            SessionOutcome.INTERRUPTED,
            null,
            List.of(
                new SegmentResponse(null, AT, AT.plusSeconds(25)),
                new SegmentResponse(null, AT.plusSeconds(45), end)),
            end,
            source,
            attendedUntil,
            flagged);
    given(sessions.lockActive(key)).willReturn(Optional.of(session));
    return session;
  }

  private SessionService service() {
    return new SessionService(
        sessions,
        completed,
        tasks,
        timers,
        events,
        Clock.fixed(AT.plusSeconds(120), ZoneOffset.UTC));
  }
}
