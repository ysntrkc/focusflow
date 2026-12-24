package dev.ysntrkc.focusflow.timer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.session.CompletedSessions;
import dev.ysntrkc.focusflow.settings.TimerSettingsReader;
import dev.ysntrkc.focusflow.task.TaskReferences;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class TimerServiceTest {
  private static final Instant AT = Instant.parse("2026-12-15T09:00:00Z");
  private static final UUID USER = UuidV7.generate();
  private final JsonMapper mapper = new JsonMapper();

  @Mock private TimerRepository timers;
  @Mock private CompletedSessions sessions;
  @Mock private TaskReferences tasks;
  @Mock private TimerSettingsReader settings;
  @Mock private ApplicationEventPublisher events;

  @Test
  void should_returnCurrentStateWithoutReapplying_when_commandIdIsAlreadyRecorded() {
    // Given
    var row = new TimerRow();
    row.update(TimerState.initial(), AT, mapper);
    given(timers.lock(USER)).willReturn(Optional.of(row));
    var command =
        new TimerCommand(
            UuidV7.generate(),
            TimerCommand.Type.FINISH,
            99L,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    given(timers.receiptKind(USER, command.commandId()))
        .willReturn(Optional.of(TimerRepository.ReceiptKind.COMMAND));

    // When / Then
    assertThat(service(AT).command(USER, command)).isEqualTo(TimerState.initial().snapshot(AT));
    then(events).shouldHaveNoInteractions();
    then(timers).should(never()).prune(any());
  }

  @Test
  void should_publishTheExpiryBeforeRejectingTheCommand_when_aRequestArrivesAtTheDeadline() {
    // Given
    UUID session = UuidV7.generate();
    var start =
        new TimerCommand(
            UuidV7.generate(),
            TimerCommand.Type.START,
            0L,
            session,
            TimerPhase.FOCUS,
            null,
            60,
            null,
            null,
            null,
            null,
            null);
    var started = new TimerStateMachine().apply(TimerState.initial(), start, AT, 4);
    var row = new TimerRow();
    row.update(started.state(), AT, mapper);
    given(timers.lock(USER)).willReturn(Optional.of(row));
    var extend =
        new TimerCommand(
            UuidV7.generate(),
            TimerCommand.Type.EXTEND,
            1L,
            session,
            null,
            null,
            null,
            null,
            60,
            null,
            null,
            null);

    // When
    assertThatThrownBy(() -> service(AT.plusSeconds(60)).command(USER, extend))
        .isInstanceOf(ConflictException.class);

    // Then
    assertThat(row.state(mapper).status()).isEqualTo(TimerStatus.IDLE);
    then(events)
        .should()
        .publishEvent(
            argThat(
                (Object event) ->
                    event instanceof TimerChanged change
                        && change.completedSessionId().equals(session)
                        && change.snapshot().version() == 2
                        && change
                            .ended()
                            .equals(
                                new TimerChanged.PhaseEnd(
                                    session, TimerPhase.FOCUS, TimerMode.TIMED, null))));
    then(timers).should(never()).prune(any());
  }

  @Test
  void should_useWholeMilliseconds_when_theClockHasFinerPrecision() {
    // Clients keep instants in milliseconds; a finer server instant would put a client's next
    // segment start before the previous segment's end and fail the upload's ordering check.
    var service = service(Instant.parse("2026-12-15T10:01:00.123456789Z"));

    assertThat(service.now()).isEqualTo(Instant.parse("2026-12-15T10:01:00.123Z"));
  }

  private TimerService service(Instant now) {
    return new TimerService(
        timers, sessions, tasks, settings, events, mapper, Clock.fixed(now, ZoneOffset.UTC));
  }
}
