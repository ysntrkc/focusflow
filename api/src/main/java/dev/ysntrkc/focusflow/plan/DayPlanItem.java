package dev.ysntrkc.focusflow.plan;

import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dev.ysntrkc.focusflow.common.VersionedEntity;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "day_plan_items")
@Getter
@Setter
class DayPlanItem extends VersionedEntity {
  private LocalDate date;
  private UUID taskId;
  private int position;

  void placeAt(int newPosition) {
    if (getDeletedAt() != null || position != newPosition) {
      setDeletedAt(null);
      position = newPosition;
      advanceVersion();
    }
  }
}
