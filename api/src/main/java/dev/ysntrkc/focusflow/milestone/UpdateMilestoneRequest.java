package dev.ysntrkc.focusflow.milestone;

import java.time.LocalDate;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import io.swagger.v3.oas.annotations.media.Schema;

record UpdateMilestoneRequest(
    @Size(max = 120) @Pattern(regexp = "[\\s\\S]*\\S[\\s\\S]*", message = "must not be blank")
        String title,
    LocalDate dueOn,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"},
            minimum = "1",
            maximum = "2000")
        PatchValue<Integer> estimateHours,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"},
            minimum = "1",
            maximum = "1000000")
        PatchValue<Integer> targetWords,
    Boolean done) {

  void validatePatchValues() {
    PatchValue.apply(
        estimateHours,
        value -> {
          if (value != null && (value < 1 || value > 2000)) {
            throw new FieldViolationException("estimateHours", "must be between 1 and 2000");
          }
        });
    PatchValue.apply(
        targetWords,
        value -> {
          if (value != null && (value < 1 || value > 1_000_000)) {
            throw new FieldViolationException("targetWords", "must be between 1 and 1000000");
          }
        });
  }
}
