package dev.ysntrkc.focusflow.timer;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import dev.ysntrkc.focusflow.common.ClientId;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import io.swagger.v3.oas.annotations.media.Schema;

record TimerCommand(
    @NotNull @ClientId UUID commandId,
    @NotNull Type type,
    @NotNull @PositiveOrZero Long expectedVersion,
    @ClientId UUID sessionId,
    TimerPhase phase,
    TimerMode mode,
    @Min(60) @Max(10800) Integer durationSeconds,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID taskId,
    @Min(60) @Max(3600) Integer extendSeconds,
    String intent,
    Instant from,
    Instant to) {

  enum Type {
    START,
    PAUSE,
    RESUME,
    EXTEND,
    FINISH,
    DISCARD,
    SWITCH_TASK,
    EXCLUDE
  }

  void validateArguments() {
    switch (type) {
      case START -> {
        require(sessionId, "sessionId");
        require(phase, "phase");
      }
      case EXCLUDE -> {
        require(sessionId, "sessionId");
        require(from, "from");
        require(to, "to");
      }
      case EXTEND -> require(extendSeconds, "extendSeconds");
      default -> {}
    }
  }

  private static void require(Object value, String field) {
    if (value == null) {
      throw new FieldViolationException(field, "is required for this command");
    }
  }
}
