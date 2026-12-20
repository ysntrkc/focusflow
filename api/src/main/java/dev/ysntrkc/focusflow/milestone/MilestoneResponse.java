package dev.ysntrkc.focusflow.milestone;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

public record MilestoneResponse(
    UUID id,
    UUID projectId,
    String title,
    LocalDate dueOn,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"})
        Integer estimateHours,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"})
        Integer targetWords,
    @Schema(
            implementation = Instant.class,
            types = {"string", "null"})
        Instant doneAt,
    long version,
    Instant createdAt,
    Instant updatedAt,
    MilestoneForecast forecast) {

  static MilestoneResponse from(Milestone milestone, MilestoneForecast forecast) {
    return new MilestoneResponse(
        milestone.getId(),
        milestone.getProjectId(),
        milestone.getTitle(),
        milestone.getDueOn(),
        milestone.getEstimateHours(),
        milestone.getTargetWords(),
        milestone.getDoneAt(),
        milestone.getVersion(),
        milestone.getCreatedAt(),
        milestone.getUpdatedAt(),
        forecast);
  }
}
