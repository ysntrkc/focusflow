package dev.ysntrkc.focusflow.session;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface SessionRepository extends JpaRepository<FocusSession, SessionKey> {

  @Query(
      """
      SELECT s FROM FocusSession s LEFT JOIN FETCH s.segments
      WHERE s.id.userId = :userId AND s.deletedAt IS NULL AND s.startedAt >= :from AND s.startedAt < :to
      ORDER BY s.startedAt DESC, s.id.id DESC
      """)
  List<FocusSession> history(UUID userId, Instant from, Instant to);

  @Query(
      """
      SELECT s FROM FocusSession s JOIN FETCH s.segments
      WHERE s.id.userId = :userId AND s.deletedAt IS NULL AND s.overlaps = false
        AND s.startedAt < :end AND s.endedAt > :start
      """)
  List<FocusSession> countedBetween(UUID userId, Instant start, Instant end);

  Optional<FocusSession>
      findFirstByIdUserIdAndDeletedAtIsNullAndOverlapsFalseAndSourceNotOrderByEndedAtDescIdIdDesc(
          UUID userId, SessionSource source);

  @Query(
      value =
          """
      SELECT s.id FROM focus_sessions s
      WHERE s.user_id = :userId AND s.deleted_at IS NULL
        AND (CAST(:from AS timestamptz) IS NULL OR s.started_at >= :from)
        AND (CAST(:to AS timestamptz) IS NULL OR s.started_at < :to)
        AND (CAST(:before AS timestamptz) IS NULL OR (s.started_at, s.id) < (:before, :beforeId))
        AND ((CAST(:taskId AS uuid) IS NULL AND CAST(:projectId AS uuid) IS NULL) OR EXISTS (
          SELECT 1 FROM session_segments segment
          LEFT JOIN tasks task ON task.id = segment.task_id AND task.user_id = s.user_id
          WHERE segment.user_id = s.user_id AND segment.session_id = s.id
          AND (CAST(:taskId AS uuid) IS NULL OR segment.task_id = :taskId)
          AND (CAST(:projectId AS uuid) IS NULL OR task.project_id = :projectId)
        ))
      ORDER BY s.started_at DESC, s.id DESC
      LIMIT :count
      """,
      nativeQuery = true)
  List<UUID> assistantIds(
      UUID userId,
      Instant from,
      Instant to,
      UUID taskId,
      UUID projectId,
      Instant before,
      UUID beforeId,
      int count);

  @Query(
      """
      SELECT s FROM FocusSession s LEFT JOIN FETCH s.segments
      WHERE s.id.userId = :userId AND s.deletedAt IS NULL AND s.id.id IN :ids
      ORDER BY s.startedAt DESC, s.id.id DESC
      """)
  List<FocusSession> assistantRows(UUID userId, List<UUID> ids);

  @Query(
      """
      SELECT s FROM FocusSession s LEFT JOIN FETCH s.segments
      WHERE s.id = :id AND s.deletedAt IS NULL
      """)
  Optional<FocusSession> findActive(SessionKey id);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT s FROM FocusSession s WHERE s.id = :id AND s.deletedAt IS NULL")
  Optional<FocusSession> lockActive(SessionKey id);

  @Query(
      value =
          """
      SELECT max(g.ended_at)
      FROM session_segments g
      JOIN focus_sessions s ON s.user_id = g.user_id AND s.id = g.session_id
      WHERE s.user_id = :userId AND s.source <> 'MANUAL' AND NOT s."overlaps"
        AND s.deleted_at IS NULL
      """,
      nativeQuery = true)
  Instant latestCountedTimerFocusEnd(UUID userId);
}
