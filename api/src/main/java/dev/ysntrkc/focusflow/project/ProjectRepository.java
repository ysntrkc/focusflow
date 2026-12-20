package dev.ysntrkc.focusflow.project;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface ProjectRepository extends JpaRepository<Project, UUID> {
  List<Project> findByUserIdAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(UUID userId);

  List<Project> findByUserIdAndIdIn(UUID userId, Collection<UUID> ids);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Project> findByUserIdAndIdAndDeletedAtIsNull(UUID userId, UUID id);

  boolean existsByUserIdAndIdAndDeletedAtIsNull(UUID userId, UUID id);

  @Query(
      value =
          """
      SELECT id FROM projects
      WHERE user_id = :userId AND deleted_at IS NULL AND lower(btrim(name)) = lower(btrim(:name))
      FOR SHARE
      """,
      nativeQuery = true)
  List<UUID> findActiveIdsByNameForShare(UUID userId, String name);

  @Query(
      value =
          """
      SELECT EXISTS (
        SELECT 1 FROM tasks WHERE user_id = :userId AND project_id = :projectId AND deleted_at IS NULL
      )
      """,
      nativeQuery = true)
  boolean hasTasks(UUID userId, UUID projectId);

  @Query(
      value =
          """
      SELECT EXISTS (
        SELECT 1 FROM milestones WHERE user_id = :userId AND project_id = :projectId AND deleted_at IS NULL
      )
      """,
      nativeQuery = true)
  boolean hasMilestones(UUID userId, UUID projectId);
}
