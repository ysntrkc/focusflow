package dev.ysntrkc.focusflow.run;

import java.util.UUID;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import io.swagger.v3.oas.annotations.media.Schema;

public record UpdateRunRequest(
    @Size(max = 120) @Pattern(regexp = "[\\s\\S]*\\S[\\s\\S]*", message = "must not be blank")
        String name,
    @Schema(
            implementation = String.class,
            types = {"string", "null"},
            maxLength = 500)
        PatchValue<String> note,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        PatchValue<UUID> projectId,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        PatchValue<UUID> taskId,
    @Schema(
            implementation = RunStatus.class,
            types = {"string", "null"})
        RunStatus status) {

  void validatePatchValues() {
    PatchValue.apply(
        note,
        value -> {
          if (value != null && value.length() > 500) {
            throw new FieldViolationException("note", "must be at most 500 characters");
          }
        });
  }
}
