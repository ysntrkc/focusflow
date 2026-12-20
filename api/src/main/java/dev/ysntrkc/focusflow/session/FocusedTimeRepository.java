package dev.ysntrkc.focusflow.session;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface FocusedTimeRepository extends Repository<FocusSession, SessionKey> {
  // The one place that decides which sessions count, for task and week totals alike: an
  // unresolved overlapping session stays out until the user keeps it (design §3.3 rule 10).
  String ELIGIBLE_SEGMENTS =
      """
      FROM session_segments segment
      JOIN focus_sessions session ON session.user_id = segment.user_id AND session.id = segment.session_id
      WHERE session.user_id = :userId AND session.deleted_at IS NULL AND session.phase = 'FOCUS'
        AND NOT session."overlaps"
      """;

  @Query(
      value =
          """
          SELECT segment.task_id AS "taskId",
                 SUM(EXTRACT(EPOCH FROM segment.ended_at - segment.started_at)) AS seconds,
                 MAX(segment.ended_at) AS "lastFocusedAt"
          """
              + ELIGIBLE_SEGMENTS
              + """
                AND segment.task_id = ANY(CAST(:taskIds AS uuid[]))
              GROUP BY 1
              """,
      nativeQuery = true)
  List<TaskTime> byTask(UUID userId, UUID[] taskIds);

  @Query(
      value =
          """
          SELECT segment.task_id AS "taskId",
                 width_bucket(session.started_at, CAST(:midnights AS timestamptz[])) AS day,
                 SUM(TRUNC(EXTRACT(EPOCH FROM segment.ended_at - segment.started_at) * 1000)) AS milliseconds
          """
              + ELIGIBLE_SEGMENTS
              + """
                AND session.started_at >= :from AND session.started_at < :to
              GROUP BY 1, 2
              """,
      nativeQuery = true)
  List<DailyTaskTime> byDayAndTask(UUID userId, Instant[] midnights, Instant from, Instant to);

  @Query(
      value =
          """
      SELECT COALESCE(SUM(EXTRACT(EPOCH FROM segment.ended_at - segment.started_at)), 0)
      """
              + ELIGIBLE_SEGMENTS
              + """
        AND session.started_at >= :from AND session.started_at < :to
        AND (CAST(:taskId AS uuid) IS NULL OR segment.task_id = :taskId)
        AND (CAST(:projectId AS uuid) IS NULL OR EXISTS (
          SELECT 1 FROM tasks task WHERE task.id = segment.task_id
            AND task.user_id = :userId AND task.project_id = :projectId))
      """,
      nativeQuery = true)
  BigDecimal assistantTotal(UUID userId, Instant from, Instant to, UUID taskId, UUID projectId);

  interface TaskTime {
    UUID getTaskId();

    BigDecimal getSeconds();

    Instant getLastFocusedAt();
  }

  @Query(
      value =
          """
          SELECT task.project_id AS "projectId",
                 MIN(eligible.session_started_at) AS "firstFocusedAt",
                 COALESCE(SUM(CASE
                   WHEN width_bucket(eligible.session_started_at, CAST(:midnights AS timestamptz[])) BETWEEN 1 AND 4
                   THEN eligible.milliseconds
                   ELSE 0
                 END), 0) AS "fourWeekMilliseconds"
          FROM (
            SELECT segment.task_id,
                   session.started_at AS session_started_at,
                   TRUNC(EXTRACT(EPOCH FROM segment.ended_at - segment.started_at) * 1000) AS milliseconds
          """
              + ELIGIBLE_SEGMENTS
              + """
          ) eligible
          JOIN tasks task ON task.id = eligible.task_id AND task.user_id = :userId
          WHERE task.project_id IS NOT NULL
          GROUP BY 1
          """,
      nativeQuery = true)
  List<ProjectPace> projectPace(UUID userId, Instant[] midnights);

  @Query(
      value =
          """
          SELECT task.milestone_id AS "milestoneId",
                 COALESCE(SUM(eligible.milliseconds), 0) AS milliseconds
          FROM (
            SELECT segment.task_id,
                   TRUNC(EXTRACT(EPOCH FROM segment.ended_at - segment.started_at) * 1000) AS milliseconds
          """
              + ELIGIBLE_SEGMENTS
              + """
          ) eligible
          JOIN tasks task ON task.id = eligible.task_id AND task.user_id = :userId
          WHERE task.milestone_id = ANY(CAST(:milestoneIds AS uuid[]))
          GROUP BY 1
          """,
      nativeQuery = true)
  List<MilestoneTime> byMilestone(UUID userId, UUID[] milestoneIds);

  @Query(
      value =
          """
          SELECT task.milestone_id AS "milestoneId",
                 task.id AS "taskId",
                 task.status AS status,
                 task.estimate_minutes AS "estimateMinutes",
                 COALESCE(SUM(eligible.milliseconds), 0) AS milliseconds
          FROM tasks task
          LEFT JOIN (
            SELECT segment.task_id,
                   TRUNC(EXTRACT(EPOCH FROM segment.ended_at - segment.started_at) * 1000) AS milliseconds
          """
              + ELIGIBLE_SEGMENTS
              + """
          ) eligible ON eligible.task_id = task.id
          WHERE task.user_id = :userId
            AND task.deleted_at IS NULL
            AND task.milestone_id = ANY(CAST(:milestoneIds AS uuid[]))
          GROUP BY task.milestone_id, task.id, task.status, task.estimate_minutes
          """,
      nativeQuery = true)
  List<MilestoneLinkedTask> linkedTasksByMilestone(UUID userId, UUID[] milestoneIds);

  interface DailyTaskTime {
    UUID getTaskId();

    int getDay();

    long getMilliseconds();
  }

  interface ProjectPace {
    UUID getProjectId();

    Instant getFirstFocusedAt();

    long getFourWeekMilliseconds();
  }

  interface MilestoneTime {
    UUID getMilestoneId();

    long getMilliseconds();
  }

  interface MilestoneLinkedTask {
    UUID getMilestoneId();

    UUID getTaskId();

    String getStatus();

    Integer getEstimateMinutes();

    long getMilliseconds();
  }
}
