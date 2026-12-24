package dev.ysntrkc.focusflow.task;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import dev.ysntrkc.focusflow.common.ClientId;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

public record CreateTaskRequest(
    @NotNull @ClientId UUID id,
    @NotBlank @Size(max = 200) String title,
    String notes,
    UUID projectId,
    @Schema(defaultValue = "INBOX") TaskStatus status,
    String nextStep,
    String link,
    LocalDate dueOn,
    @Min(1) @Max(180) Integer focusMinutes,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"},
            minimum = "1",
            maximum = "10000")
        @Min(1)
        @Max(10000)
        Integer estimateMinutes,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID milestoneId,
    String resumeNote,
    String returnLink,
    @Schema(
            implementation = String.class,
            types = {"string", "null"},
            maxLength = 200)
        @Size(max = 200)
        String waitingOn,
    @Schema(
            implementation = LocalDate.class,
            types = {"string", "null"})
        LocalDate followUpOn,
    @ArraySchema(maxItems = 50) @Size(max = 50) List<@NotNull @Valid ChecklistItem> checklist,
    @ArraySchema(uniqueItems = true) List<@NotNull UUID> tagIds) {}
