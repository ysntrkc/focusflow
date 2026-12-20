package dev.ysntrkc.focusflow.timer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.OfflineSyncRejectedException;
import dev.ysntrkc.focusflow.session.SegmentResponse;
import dev.ysntrkc.focusflow.timer.OfflineSyncRequest.LiveState;
import dev.ysntrkc.focusflow.timer.OfflineSyncRequest.OfflineOutcome;
import dev.ysntrkc.focusflow.timer.OfflineSyncRequest.OfflineSession;

class OfflineSyncRequestTest {
  private static final Instant NOW = Instant.parse("2026-12-15T09:12:00Z");
  private static final Instant START = NOW.minusSeconds(120);
  private static final UUID SESSION = UuidV7.generate();
  private static final UUID SYNC = UuidV7.generate();
  private static final LiveState IDLE =
      new LiveState(
          TimerStatus.IDLE,
          TimerPhase.FOCUS,
          TimerMode.TIMED,
          null,
          null,
          null,
          null,
          null,
          null,
          List.of(),
          null,
          null,
          null,
          1L,
          TimerPhase.SHORT_BREAK,
          null);

  @Test
  void should_adopt_when_allUserChangesAreAcknowledgedAcrossAnExpiryVersion() {
    UUID command = UuidV7.generate();
    List<TimerRepository.AppliedCommand> applied = List.of(new Accepted(command, 4, 2L));
    assertThat(OfflineSyncService.canAdopt(3, 4, applied, Set.of(command))).isTrue();
    assertThat(OfflineSyncService.canAdopt(3, 4, applied, Set.of())).isFalse();
  }

  @Test
  void should_storeSeparately_when_theReplayWindowDoesNotProveEveryChange() {
    UUID command = UuidV7.generate();
    List<TimerRepository.AppliedCommand> applied = List.of(new Accepted(command, 4, 2L));
    assertThat(OfflineSyncService.canAdopt(1, 4, applied, Set.of(command))).isFalse();
    assertThat(OfflineSyncService.canAdopt(4, 4, List.of(), Set.of())).isTrue();
  }

  @Test
  void should_acceptFiveSecondsOfSkewAndAClockAtTheLastKnownCommand() {
    var valid = request(NOW.plusSeconds(5), List.of(session(List.of(segment(START, NOW)))), IDLE);
    assertThatCode(() -> valid.validatePayload(NOW, NOW.plusSeconds(5))).doesNotThrowAnyException();
  }

  @Test
  void should_rejectABaseVersionTheServerHasNeverPublished() {
    var request = new OfflineSyncRequest(SYNC, 2L, List.of(), NOW, List.of(), IDLE);
    assertThatThrownBy(() -> request.validateEnvelope(1))
        .isInstanceOf(OfflineSyncRejectedException.class);
  }

  @ParameterizedTest
  @MethodSource("invalid")
  void should_rejectAnImpossibleDeviceSnapshot_when_validatingAnOfflineSync(
      OfflineSyncRequest request) {
    assertThatThrownBy(() -> request.validatePayload(NOW, START))
        .isInstanceOf(OfflineSyncRejectedException.class);
  }

  static Stream<OfflineSyncRequest> invalid() {
    var valid = session(List.of(segment(START, NOW)));
    var tooMany =
        IntStream.range(0, 101)
            .mapToObj(i -> segment(START.plusSeconds(i), START.plusSeconds(i + 1)))
            .toList();
    Instant flowStart = NOW.minusSeconds(10_801);
    return Stream.of(
        request(NOW.plusSeconds(6), List.of(), IDLE),
        request(START.minusSeconds(1), List.of(), IDLE),
        request(NOW, List.of(valid, valid), IDLE),
        request(NOW.minusSeconds(1), List.of(valid), IDLE),
        request(NOW, List.of(session(List.of(segment(START.minusSeconds(1), NOW)))), IDLE),
        request(NOW, List.of(session(List.of(segment(NOW, START)))), IDLE),
        request(NOW, List.of(session(List.of(segment(START, NOW), segment(START, NOW)))), IDLE),
        request(NOW, List.of(session(tooMany)), IDLE),
        request(NOW, List.of(session(List.of(segment(START, START.plusSeconds(59))))), IDLE),
        request(NOW, List.of(valid), running(SESSION, START, List.of(), 4)),
        request(NOW, List.of(), running(SESSION, null, List.of(), 4)),
        request(NOW, List.of(), running(SESSION, NOW, tooMany.subList(0, 100), 4)),
        request(NOW, List.of(), running(SESSION, START, List.of(), 0)),
        // AUTO_COMPLETED refused for TIMED session
        request(
            NOW,
            List.of(
                new OfflineSession(
                    SESSION,
                    START,
                    NOW,
                    OfflineOutcome.AUTO_COMPLETED,
                    TimerMode.TIMED,
                    START,
                    null,
                    List.of(segment(START, NOW)))),
            IDLE),
        // AUTO_COMPLETED refused for FLOW without attendedUntil
        request(
            NOW,
            List.of(
                new OfflineSession(
                    SESSION,
                    START,
                    NOW,
                    OfflineOutcome.AUTO_COMPLETED,
                    TimerMode.FLOW,
                    null,
                    null,
                    List.of(segment(START, NOW)))),
            IDLE),
        // AUTO_COMPLETED refused when attendedUntil is outside session
        request(
            NOW,
            List.of(
                new OfflineSession(
                    SESSION,
                    START,
                    NOW,
                    OfflineOutcome.AUTO_COMPLETED,
                    TimerMode.FLOW,
                    START.minusSeconds(1),
                    null,
                    List.of(segment(START, NOW)))),
            IDLE),
        // Finished FLOW exceeding 10 800 s budget
        request(
            NOW,
            List.of(
                new OfflineSession(
                    SESSION,
                    flowStart,
                    NOW,
                    OfflineOutcome.COMPLETED,
                    TimerMode.FLOW,
                    null,
                    null,
                    List.of(segment(flowStart, NOW)))),
            IDLE),
        // Running FLOW exceeding 10 800 s budget
        request(
            NOW,
            List.of(),
            new LiveState(
                TimerStatus.RUNNING,
                TimerPhase.FOCUS,
                TimerMode.FLOW,
                SESSION,
                null,
                START,
                START.plusSeconds(10_801),
                null,
                null,
                List.of(),
                START,
                null,
                4,
                1L,
                TimerPhase.SHORT_BREAK,
                null)));
  }

  @Test
  void should_acceptValidFlowAutoCompletedSessionWithinBudget() {
    Instant flowStart = NOW.minusSeconds(10_800);
    var flowSession =
        new OfflineSession(
            SESSION,
            flowStart,
            NOW,
            OfflineOutcome.AUTO_COMPLETED,
            TimerMode.FLOW,
            flowStart.plusSeconds(600),
            null,
            List.of(segment(flowStart, NOW)));
    var idleWithBreak =
        new LiveState(
            TimerStatus.IDLE,
            TimerPhase.FOCUS,
            TimerMode.TIMED,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(),
            null,
            null,
            null,
            1L,
            TimerPhase.SHORT_BREAK,
            1800);
    assertThatCode(
            () -> request(NOW, List.of(flowSession), idleWithBreak).validatePayload(NOW, flowStart))
        .doesNotThrowAnyException();
  }

  private static SegmentResponse segment(Instant start, Instant end) {
    return new SegmentResponse(null, start, end);
  }

  private static OfflineSession session(List<SegmentResponse> segments) {
    return new OfflineSession(
        SESSION, START, NOW, OfflineOutcome.INTERRUPTED, TimerMode.TIMED, null, null, segments);
  }

  private static LiveState running(
      UUID id, Instant open, List<SegmentResponse> segments, int interval) {
    return new LiveState(
        TimerStatus.RUNNING,
        TimerPhase.FOCUS,
        TimerMode.TIMED,
        id,
        null,
        START,
        NOW.plusSeconds(60),
        null,
        null,
        segments,
        open,
        null,
        interval,
        1L,
        TimerPhase.SHORT_BREAK,
        null);
  }

  private static OfflineSyncRequest request(
      Instant deviceNow, List<OfflineSession> sessions, LiveState live) {
    return new OfflineSyncRequest(SYNC, 1L, List.of(), deviceNow, sessions, live);
  }

  private record Accepted(UUID id, long version, Long previousChange)
      implements TimerRepository.AppliedCommand {
    @Override
    public UUID getId() {
      return id;
    }

    @Override
    public long getVersion() {
      return version;
    }

    @Override
    public Long getPreviousChange() {
      return previousChange;
    }

    @Override
    public Instant getAppliedAt() {
      return NOW;
    }

    @Override
    public UUID getStoredSessionId() {
      return null;
    }
  }
}
