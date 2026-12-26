package dev.ysntrkc.focusflow.timer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class TimerStateMachineTest {
  @Test
  void should_finishWithoutOverflow_when_theCycleCounterIsAtItsLimit() {
    var machine = new TimerStateMachine();
    var at = Instant.parse("2026-12-15T09:00:00Z");
    var idle =
        new TimerState(
            0,
            TimerStatus.IDLE,
            TimerPhase.FOCUS,
            TimerMode.TIMED,
            null,
            null,
            null,
            Long.MAX_VALUE,
            TimerPhase.FOCUS,
            null,
            null,
            null,
            null,
            null);
    var start =
        new TimerCommand(
            UUID.randomUUID(),
            TimerCommand.Type.START,
            0L,
            UUID.randomUUID(),
            TimerPhase.FOCUS,
            null,
            60,
            null,
            null,
            null,
            null,
            null);
    var running = machine.apply(idle, start, at, 4).state();

    var expired = machine.expire(running, at.plusSeconds(60));

    assertThat(expired.state().status()).isEqualTo(TimerStatus.IDLE);
    assertThat(expired.state().cycleIndex()).isEqualTo(Long.MAX_VALUE);
    assertThat(expired.storedSession()).isNotNull();
  }

  @Test
  void should_keepPausedTime_when_resumingAfterTheOriginalDeadline() {
    // Given
    var machine = new TimerStateMachine();
    var at = Instant.parse("2026-12-15T09:00:00Z");
    var session = UUID.fromString("019b0000-0000-7000-8000-000000000001");
    var started =
        machine.apply(
            TimerState.initial(),
            new TimerCommand(
                UUID.randomUUID(),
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
                null),
            at,
            4);
    var paused =
        machine.apply(
            started.state(),
            new TimerCommand(
                UUID.randomUUID(),
                TimerCommand.Type.PAUSE,
                1L,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null),
            at.plusSeconds(25),
            4);

    // When
    var later = at.plusSeconds(100);
    var afterExpiryCheck = machine.expire(paused.state(), later);
    var resumed =
        machine.apply(
            afterExpiryCheck.state(),
            new TimerCommand(
                UUID.randomUUID(),
                TimerCommand.Type.RESUME,
                2L,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null),
            later,
            4);

    // Then
    assertThat(afterExpiryCheck.state()).isEqualTo(paused.state());
    assertThat(resumed.state().endsAt()).isEqualTo(later.plusSeconds(35));
    assertThat(resumed.state().snapshot(later).focusedSeconds()).isEqualTo(25);
  }
}
