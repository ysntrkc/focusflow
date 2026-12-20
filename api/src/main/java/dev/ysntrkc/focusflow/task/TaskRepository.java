package dev.ysntrkc.focusflow.task;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface TaskRepository extends JpaRepository<Task, UUID> {
  @Query(
      """
      SELECT t.id FROM Task t WHERE t.userId = :owner AND t.deletedAt IS NULL
        AND t.status IN :statuses
        AND (:project IS NULL OR t.projectId = :project)
        AND (:tag IS NULL OR :tag MEMBER OF t.tagIds)
        AND (:title = '' OR LOCATE(LOWER(:title), LOWER(t.title)) > 0)
        AND (CAST(:after AS Instant) IS NULL OR t.createdAt > :after
          OR (t.createdAt = :after AND t.id > :afterId))
      ORDER BY t.createdAt ASC, t.id ASC
      """)
  List<UUID> assistantIds(
      UUID owner,
      Collection<TaskStatus> statuses,
      UUID project,
      UUID tag,
      String title,
      Instant after,
      UUID afterId,
      Pageable page);

  @EntityGraph(attributePaths = "tagIds")
  List<Task> findByUserIdAndIdInAndDeletedAtIsNull(UUID userId, Collection<UUID> ids);

  @EntityGraph(attributePaths = "tagIds")
  List<Task> findByUserIdAndStatusInAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(
      UUID userId, Collection<TaskStatus> statuses);

  @EntityGraph(attributePaths = "tagIds")
  List<Task>
      findByUserIdAndStatusInAndCompletedAtGreaterThanEqualAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(
          UUID userId, Collection<TaskStatus> statuses, Instant since);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Task> findByUserIdAndIdAndDeletedAtIsNull(UUID userId, UUID id);

  @Query(
      value =
          """
          SELECT id FROM tasks
          WHERE user_id = :userId AND id IN (:ids) AND deleted_at IS NULL
          ORDER BY id
          FOR SHARE
          """,
      nativeQuery = true)
  List<UUID> lockActiveIds(UUID userId, Collection<UUID> ids);

  @EntityGraph(attributePaths = "tagIds")
  List<Task> findByUserIdAndIdIn(UUID userId, Collection<UUID> ids);

  List<Task> findByUserIdAndStatusAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(
      UUID userId, TaskStatus status);

  List<Task>
      findByUserIdAndStatusAndCompletedAtGreaterThanEqualAndCompletedAtLessThanAndDeletedAtIsNullOrderByCompletedAtAscIdAsc(
          UUID userId, TaskStatus status, Instant from, Instant to);
}
