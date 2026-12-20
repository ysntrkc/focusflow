package dev.ysntrkc.focusflow.task;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import dev.ysntrkc.focusflow.common.VersionedEntity;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "tasks")
@Getter
@Setter
class Task extends VersionedEntity {
  private String title;
  private String notes;
  private UUID projectId;

  @Enumerated(EnumType.STRING)
  private TaskStatus status;

  private String nextStep;
  private String link;
  private LocalDate dueOn;
  private Integer focusMinutes;
  private Integer estimateMinutes;
  private UUID milestoneId;
  private String resumeNote;
  private String returnLink;
  private Instant completedAt;
  private String waitingOn;
  private LocalDate followUpOn;

  @JdbcTypeCode(SqlTypes.JSON)
  private List<ChecklistItem> checklist = List.of();

  @ElementCollection
  @CollectionTable(name = "task_tags", joinColumns = @JoinColumn(name = "task_id"))
  @Column(name = "tag_id")
  @Setter(AccessLevel.NONE)
  private Set<UUID> tagIds = new HashSet<>();

  void replaceTags(List<UUID> ids) {
    tagIds.retainAll(new HashSet<>(ids));
    tagIds.addAll(ids);
  }

  void changeStatus(TaskStatus next, Instant at) {
    if (next != status) {
      completedAt = next == TaskStatus.DONE ? at : null;
      status = next;
    }
  }
}
