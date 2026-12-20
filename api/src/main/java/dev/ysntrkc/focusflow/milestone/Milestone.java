package dev.ysntrkc.focusflow.milestone;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dev.ysntrkc.focusflow.common.VersionedEntity;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "milestones")
@Getter
@Setter
class Milestone extends VersionedEntity {
  private UUID projectId;
  private String title;
  private LocalDate dueOn;
  private Integer estimateHours;
  private Integer targetWords;
  private Instant doneAt;

  void markDone(boolean done, Instant at) {
    if (done) {
      if (doneAt == null) {
        doneAt = at;
      }
    } else {
      doneAt = null;
    }
  }
}
