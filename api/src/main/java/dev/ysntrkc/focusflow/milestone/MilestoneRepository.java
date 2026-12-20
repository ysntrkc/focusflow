package dev.ysntrkc.focusflow.milestone;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface MilestoneRepository extends JpaRepository<Milestone, UUID> {
  @Query(
      value =
          """
          SELECT m.* FROM milestones m
          JOIN projects p ON p.id = m.project_id AND p.user_id = :userId
          WHERE m.user_id = :userId AND m.deleted_at IS NULL AND m.done_at IS NULL
            AND p.deleted_at IS NULL AND NOT p.archived
          ORDER BY m.due_on ASC, m.id ASC
          """,
      nativeQuery = true)
  List<Milestone> findOpenForUnarchivedProjects(UUID userId);

  @Query(
      value =
          """
          SELECT m.* FROM milestones m
          JOIN projects p ON p.id = m.project_id AND p.user_id = :userId
          WHERE m.user_id = :userId AND m.deleted_at IS NULL
            AND p.deleted_at IS NULL AND NOT p.archived
          ORDER BY m.due_on ASC, m.id ASC
          """,
      nativeQuery = true)
  List<Milestone> findAllForUnarchivedProjects(UUID userId);

  List<Milestone> findByUserIdAndProjectIdAndDeletedAtIsNullAndDoneAtIsNullOrderByDueOnAscIdAsc(
      UUID userId, UUID projectId);

  List<Milestone> findByUserIdAndProjectIdAndDeletedAtIsNullOrderByDueOnAscIdAsc(
      UUID userId, UUID projectId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Milestone> findByUserIdAndIdAndDeletedAtIsNull(UUID userId, UUID id);

  @Query(
      value =
          """
          SELECT project_id FROM milestones
          WHERE user_id = :userId AND id = :id AND deleted_at IS NULL
          FOR SHARE
          """,
      nativeQuery = true)
  Optional<UUID> lockActiveProjectId(UUID userId, UUID id);

  @Query(
      value =
          """
          SELECT id FROM tasks
          WHERE user_id = :userId AND milestone_id = :milestoneId
          ORDER BY id
          FOR UPDATE
          """,
      nativeQuery = true)
  List<UUID> lockLinkedTasks(UUID userId, UUID milestoneId);

  @Modifying
  @Query(
      value =
          """
          UPDATE tasks
          SET milestone_id = NULL,
              version = CASE WHEN deleted_at IS NULL THEN version + 1 ELSE version END,
              updated_at = CASE WHEN deleted_at IS NULL THEN :at ELSE updated_at END
          WHERE user_id = :userId AND milestone_id = :milestoneId
          """,
      nativeQuery = true)
  void clearTaskLinksAndAdvanceLiveVersions(UUID userId, UUID milestoneId, Instant at);
}
