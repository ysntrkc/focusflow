package dev.ysntrkc.focusflow.task;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

public record TaskResponse(
    UUID id,
    String title,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String notes,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID projectId,
    TaskStatus status,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String nextStep,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String link,
    @Schema(
            implementation = LocalDate.class,
            types = {"string", "null"})
        LocalDate dueOn,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"})
        Integer focusMinutes,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"})
        Integer estimateMinutes,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID milestoneId,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String resumeNote,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String returnLink,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String waitingOn,
    @Schema(
            implementation = LocalDate.class,
            types = {"string", "null"})
        LocalDate followUpOn,
    List<ChecklistItem> checklist,
    List<UUID> tagIds,
    long focusedSeconds,
    @Schema(
            implementation = Instant.class,
            types = {"string", "null"})
        Instant completedAt,
    long version,
    Instant createdAt,
    Instant updatedAt) {

  static TaskResponse from(Task task, long focusedSeconds) {
    return new TaskResponse(
        task.getId(),
        task.getTitle(),
        task.getNotes(),
        task.getProjectId(),
        task.getStatus(),
        task.getNextStep(),
        task.getLink(),
        task.getDueOn(),
        task.getFocusMinutes(),
        task.getEstimateMinutes(),
        task.getMilestoneId(),
        task.getResumeNote(),
        task.getReturnLink(),
        task.getWaitingOn(),
        task.getFollowUpOn(),
        task.getChecklist(),
        task.getTagIds().stream().sorted().toList(),
        focusedSeconds,
        task.getCompletedAt(),
        task.getVersion(),
        task.getCreatedAt(),
        task.getUpdatedAt());
  }
}
