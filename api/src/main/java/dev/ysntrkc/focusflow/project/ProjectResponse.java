package dev.ysntrkc.focusflow.project;

import java.time.Instant;
import java.util.UUID;

public record ProjectResponse(
    UUID id,
    String name,
    String color,
    boolean archived,
    long version,
    Instant createdAt,
    Instant updatedAt) {

  static ProjectResponse from(Project project) {
    return new ProjectResponse(
        project.getId(),
        project.getName(),
        project.getColor(),
        project.isArchived(),
        project.getVersion(),
        project.getCreatedAt(),
        project.getUpdatedAt());
  }
}
