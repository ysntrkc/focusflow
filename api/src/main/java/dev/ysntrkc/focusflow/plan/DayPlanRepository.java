package dev.ysntrkc.focusflow.plan;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface DayPlanRepository extends JpaRepository<DayPlanItem, UUID> {

  @Query(value = "SELECT id FROM users WHERE id = :userId FOR NO KEY UPDATE", nativeQuery = true)
  UUID lockOwner(UUID userId);

  List<DayPlanItem> findByUserIdAndDate(UUID userId, LocalDate date);

  @Query(
      value =
          """
      SELECT item.task_id FROM day_plan_items item
      JOIN tasks task ON task.id = item.task_id AND task.user_id = item.user_id
      WHERE item.user_id = :userId AND item.date = :date
        AND item.deleted_at IS NULL AND task.deleted_at IS NULL
      ORDER BY item.position
      """,
      nativeQuery = true)
  List<UUID> findActiveTaskIds(UUID userId, LocalDate date);
}
