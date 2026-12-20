package dev.ysntrkc.focusflow.tag;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface TagRepository extends JpaRepository<Tag, UUID> {
  List<Tag> findByUserIdAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(UUID userId);

  List<Tag> findByUserIdAndIdInAndDeletedAtIsNull(UUID userId, Collection<UUID> ids);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Tag> findByUserIdAndIdAndDeletedAtIsNull(UUID userId, UUID id);

  @Query(
      value =
          """
          SELECT id FROM tags
          WHERE user_id = :userId AND id IN (:ids) AND deleted_at IS NULL
          ORDER BY id
          FOR SHARE
          """,
      nativeQuery = true)
  List<UUID> lockActiveIds(UUID userId, Collection<UUID> ids);

  @Query(
      value =
          """
          SELECT task.id FROM tasks task JOIN task_tags link ON link.task_id = task.id
          WHERE task.user_id = :userId AND link.tag_id = :tagId
          ORDER BY task.id
          FOR UPDATE OF task
          """,
      nativeQuery = true)
  List<UUID> lockLinkedTasks(UUID userId, UUID tagId);

  @Modifying
  @Query(
      value =
          """
          UPDATE tasks SET version = version + 1, updated_at = :at
          WHERE user_id = :userId AND id IN (SELECT task_id FROM task_tags WHERE tag_id = :tagId)
          """,
      nativeQuery = true)
  void advanceLinkedTasks(UUID userId, UUID tagId, Instant at);

  @Modifying
  @Query(value = "DELETE FROM task_tags WHERE tag_id = :tagId", nativeQuery = true)
  void removeLinks(UUID tagId);
}
