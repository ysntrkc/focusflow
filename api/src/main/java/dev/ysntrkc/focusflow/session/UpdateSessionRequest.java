package dev.ysntrkc.focusflow.session;

import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import io.swagger.v3.oas.annotations.media.Schema;

record UpdateSessionRequest(
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        PatchValue<String> resumeNote,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        PatchValue<String> returnLink,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        PatchValue<String> intent,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"},
            minimum = "1",
            maximum = "5")
        PatchValue<Integer> rating,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"},
            minimum = "0",
            maximum = "99")
        PatchValue<Integer> distractions) {

  void validatePatchValues() {
    PatchValue.apply(
        rating,
        value -> {
          if (value != null && (value < 1 || value > 5)) {
            throw new FieldViolationException("rating", "must be between 1 and 5");
          }
        });
    PatchValue.apply(
        distractions,
        value -> {
          if (value != null && (value < 0 || value > 99)) {
            throw new FieldViolationException("distractions", "must be between 0 and 99");
          }
        });
  }
}
