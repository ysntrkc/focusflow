package dev.ysntrkc.focusflow.timer;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.session.SegmentResponse;
import dev.ysntrkc.focusflow.session.SessionOutcome;
import dev.ysntrkc.focusflow.timer.TimerStateMachine.Decision;
import dev.ysntrkc.focusflow.timer.TimerStateMachine.StoredSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

class TimerContractTest {
  private static final Path CASES = Path.of("..", "contract", "timer");
  private static final JsonMapper JSON =
      JsonMapper.builder().disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
  private final TimerStateMachine machine = new TimerStateMachine();

  static Stream<Path> cases() throws Exception {
    try (var files = Files.list(CASES)) {
      return files.filter(path -> path.toString().endsWith(".json")).sorted().toList().stream();
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  void should_matchSnapshotsAndEffects_when_runningACrossClientCase(Path path) throws Exception {
    // Given
    var state = TimerState.initial();
    var applied = new LinkedHashSet<UUID>();
    int stepNumber = 0;

    for (var step : JSON.readTree(Files.readString(path))) {
      // When
      var now = Instant.parse(step.required("at").asString());
      var stored = new ArrayList<StoredSession>();
      var expiry = machine.expire(state, now);
      state = expiry.state();
      if (expiry.storedSession() != null) {
        stored.add(expiry.storedSession());
      }
      int statusCode = step.has("presence") ? 204 : 200;
      String code = null;
      if (step.has("command") || step.has("presence")) {
        state = state.seenAt(now);
      }
      if (step.has("command")) {
        var command = JSON.treeToValue(step.required("command"), TimerCommand.class);
        if (!applied.contains(command.commandId())) {
          try {
            var result = machine.apply(state, command, now, 4);
            state = result.state();
            if (result.decision() == Decision.CONFLICT) {
              statusCode = 409;
            } else {
              applied.add(command.commandId());
              if (applied.size() > 200) {
                applied.removeFirst();
              }
            }
            if (result.storedSession() != null) {
              stored.add(result.storedSession());
            }
          } catch (BusinessRuleException e) {
            statusCode = 422;
            code = e.code();
          }
        }
      }

      // Then
      var actual = JSON.readTree(JSON.writeValueAsBytes(state.snapshot(now))).asObject();
      actual.put("statusCode", statusCode);
      if (code != null) {
        actual.put("code", code);
      }
      actual.set(
          "storedSessions",
          JSON.readTree(JSON.writeValueAsBytes(stored.stream().map(Stored::from).toList())));
      assertExpected(
          actual, step.required("expect"), path.getFileName() + ", step " + ++stepNumber);
    }
  }

  private static void assertExpected(JsonNode actual, JsonNode expected, String path) {
    assertThat(actual).as(path).isNotNull();
    if (expected.isObject()) {
      expected
          .properties()
          .forEach(
              field ->
                  assertExpected(
                      actual.get(field.getKey()), field.getValue(), path + "." + field.getKey()));
    } else if (expected.isArray()) {
      assertThat(actual.isArray()).as(path).isTrue();
      assertThat(actual.size()).as(path).isEqualTo(expected.size());
      for (int index = 0; index < expected.size(); index++) {
        assertExpected(actual.get(index), expected.get(index), path + "[" + index + "]");
      }
    } else {
      assertThat(actual).as(path).isEqualTo(expected);
    }
  }

  private record Stored(
      UUID id,
      Instant startedAt,
      Instant endedAt,
      SessionOutcome outcome,
      TimerMode mode,
      String intent,
      long focusedSeconds,
      List<SegmentResponse> segments,
      Instant attendedUntil) {
    static Stored from(StoredSession session) {
      return new Stored(
          session.id(),
          session.startedAt(),
          session.endedAt(),
          session.outcome(),
          session.mode(),
          session.intent(),
          SegmentResponse.totalDuration(session.segments()).toSeconds(),
          session.segments(),
          session.attendedUntil());
    }
  }
}
