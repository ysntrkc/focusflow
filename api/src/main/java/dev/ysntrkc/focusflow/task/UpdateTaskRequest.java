package dev.ysntrkc.focusflow.task;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

public record UpdateTaskRequest(
    @Size(max = 200) @Pattern(regexp = "[\\s\\S]*\\S[\\s\\S]*", message = "must not be blank")
        String title,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        PatchValue<String> notes,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        PatchValue<UUID> projectId,
    TaskStatus status,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        PatchValue<String> nextStep,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        PatchValue<String> link,
    @Schema(
            implementation = LocalDate.class,
            types = {"string", "null"})
        PatchValue<LocalDate> dueOn,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"},
            minimum = "1",
            maximum = "180")
        PatchValue<Integer> focusMinutes,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"},
            minimum = "1",
            maximum = "10000")
        PatchValue<Integer> estimateMinutes,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        PatchValue<UUID> milestoneId,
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
            types = {"string", "null"},
            maxLength = 200)
        PatchValue<String> waitingOn,
    @Schema(
            implementation = LocalDate.class,
            types = {"string", "null"})
        PatchValue<LocalDate> followUpOn,
    @ArraySchema(maxItems = 50) @Size(max = 50) List<@NotNull @Valid ChecklistItem> checklist,
    @ArraySchema(uniqueItems = true) List<@NotNull UUID> tagIds) {

  void validatePatchValues() {
    PatchValue.apply(
        focusMinutes,
        value -> {
          if (value != null && (value < 1 || value > 180)) {
            throw new FieldViolationException("focusMinutes", "must be between 1 and 180");
          }
        });
    PatchValue.apply(
        estimateMinutes,
        value -> {
          if (value != null && (value < 1 || value > 10000)) {
            throw new FieldViolationException("estimateMinutes", "must be between 1 and 10000");
          }
        });
    PatchValue.apply(
        waitingOn,
        value -> {
          if (value != null && value.length() > 200) {
            throw new FieldViolationException("waitingOn", "must be at most 200 characters");
          }
        });
  }
}
