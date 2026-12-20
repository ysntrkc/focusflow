package dev.ysntrkc.focusflow.insights;

import static java.sql.Timestamp.from;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

@Repository
@RequiredArgsConstructor
class InsightsRepository {
  private final JdbcClient db;

  // Keep eligible focus rules identical to FocusedTimeRepository.ELIGIBLE_SEGMENTS.
  static final String HEATMAP_SQL =
      """
      WITH clipped AS (
        SELECT GREATEST(segment.started_at, :from) AS seg_start,
               LEAST(segment.ended_at, :to) AS seg_end,
               session.rating AS rating
        FROM focus_sessions session
        JOIN session_segments segment
          ON segment.user_id = session.user_id AND segment.session_id = session.id
        WHERE session.user_id = :userId
          AND session.deleted_at IS NULL
          AND session.phase = 'FOCUS'
          AND NOT session."overlaps"
          AND session.started_at >= :scanFrom
          AND session.started_at < :to
          AND segment.ended_at > :from
          AND segment.started_at < :to
      ),
      bounds AS (
        SELECT seg_start,
               seg_end,
               rating,
               seg_start
                 - (EXTRACT(MINUTE FROM (seg_start AT TIME ZONE :zone)) * interval '1 minute'
                    + EXTRACT(SECOND FROM (seg_start AT TIME ZONE :zone)) * interval '1 second') AS first_hour,
               (seg_end - interval '1 microsecond')
                 - (EXTRACT(MINUTE FROM ((seg_end - interval '1 microsecond') AT TIME ZONE :zone)) * interval '1 minute'
                    + EXTRACT(SECOND FROM ((seg_end - interval '1 microsecond') AT TIME ZONE :zone)) * interval '1 second') AS last_hour
        FROM clipped
        WHERE seg_end > seg_start
      ),
      slices AS (
        SELECT EXTRACT(ISODOW FROM (h AT TIME ZONE :zone))::int AS weekday,
               EXTRACT(HOUR FROM (h AT TIME ZONE :zone))::int AS hour,
               EXTRACT(EPOCH FROM (LEAST(b.seg_end, h + interval '1 hour') - GREATEST(b.seg_start, h))) AS slice_seconds,
               b.rating AS rating
        FROM bounds b
        CROSS JOIN LATERAL generate_series(b.first_hour, b.last_hour, interval '1 hour') AS h
      )
      SELECT weekday,
             hour,
             FLOOR(SUM(slice_seconds))::bigint AS focused_seconds,
             CASE
               WHEN SUM(CASE WHEN rating IS NOT NULL THEN slice_seconds ELSE 0 END) > 0
               THEN SUM(CASE WHEN rating IS NOT NULL THEN slice_seconds * rating ELSE 0 END)
                    / SUM(CASE WHEN rating IS NOT NULL THEN slice_seconds ELSE 0 END)
               ELSE NULL
             END AS avg_rating
      FROM slices
      GROUP BY weekday, hour
      HAVING FLOOR(SUM(slice_seconds)) > 0
      ORDER BY weekday, hour
      """;

  static final String WEEKS_SQL =
      """
      SELECT width_bucket(session.started_at, CAST(:weekStarts AS timestamptz[])) AS week_idx,
             COALESCE(SUM(TRUNC(EXTRACT(EPOCH FROM segment.ended_at - segment.started_at) * 1000)), 0)::bigint AS milliseconds
      FROM focus_sessions session
      JOIN session_segments segment
        ON segment.user_id = session.user_id AND segment.session_id = session.id
      WHERE session.user_id = :userId
        AND session.deleted_at IS NULL
        AND session.phase = 'FOCUS'
        AND NOT session."overlaps"
        AND session.started_at >= :from
        AND session.started_at < :to
      GROUP BY 1
      """;

  static final String BY_PROJECT_SQL =
      """
      SELECT task.project_id AS project_id,
             project.name AS project_name,
             width_bucket(session.started_at, CAST(:weekStarts AS timestamptz[])) AS week_idx,
             COALESCE(SUM(TRUNC(EXTRACT(EPOCH FROM segment.ended_at - segment.started_at) * 1000)), 0)::bigint AS milliseconds
      FROM focus_sessions session
      JOIN session_segments segment
        ON segment.user_id = session.user_id AND segment.session_id = session.id
      LEFT JOIN tasks task
        ON task.id = segment.task_id AND task.user_id = :userId
      LEFT JOIN projects project
        ON project.id = task.project_id AND project.user_id = :userId
      WHERE session.user_id = :userId
        AND session.deleted_at IS NULL
        AND session.phase = 'FOCUS'
        AND NOT session."overlaps"
        AND session.started_at >= :from
        AND session.started_at < :to
      GROUP BY 1, 2, 3
      """;

  static final String ESTIMATE_ACCURACY_SQL =
      """
      WITH completed AS (
        SELECT id, estimate_minutes
        FROM tasks
        WHERE user_id = :userId
          AND deleted_at IS NULL
          AND status = 'DONE'
          AND completed_at >= :from
          AND completed_at < :to
          AND estimate_minutes IS NOT NULL
          AND estimate_minutes > 0
      ),
      per_task AS (
        SELECT completed.id,
               completed.estimate_minutes,
               FLOOR(SUM(EXTRACT(EPOCH FROM segment.ended_at - segment.started_at)))::bigint AS focused_seconds
        FROM completed
        JOIN session_segments segment ON segment.task_id = completed.id
        JOIN focus_sessions session
          ON session.user_id = segment.user_id AND session.id = segment.session_id
        WHERE session.user_id = :userId
          AND session.deleted_at IS NULL
          AND session.phase = 'FOCUS'
          AND NOT session."overlaps"
        GROUP BY completed.id, completed.estimate_minutes
        HAVING FLOOR(SUM(EXTRACT(EPOCH FROM segment.ended_at - segment.started_at))) > 0
      )
      SELECT COUNT(*)::int AS tasks,
             COALESCE(SUM(focused_seconds), 0)::bigint AS focused_seconds,
             COALESCE(SUM(estimate_minutes::bigint * 60), 0)::bigint AS estimate_seconds
      FROM per_task
      """;

  List<HeatmapRow> heatmap(UUID userId, Instant scanFrom, Instant from, Instant to, String zone) {
    return db.sql(HEATMAP_SQL)
        .param("userId", userId)
        .param("scanFrom", from(scanFrom))
        .param("from", from(from))
        .param("to", from(to))
        .param("zone", zone)
        .query(
            (rs, rowNum) -> {
              BigDecimal avg = rs.getBigDecimal("avg_rating");
              return new HeatmapRow(
                  rs.getInt("weekday"),
                  rs.getInt("hour"),
                  rs.getLong("focused_seconds"),
                  avg == null ? null : Math.round(avg.doubleValue() * 100.0) / 100.0);
            })
        .list();
  }

  List<WeekRow> weeks(UUID userId, List<Instant> weekStarts, Instant from, Instant to) {
    return db.sql(WEEKS_SQL)
        .param("userId", userId)
        .param("weekStarts", toTimestamps(weekStarts))
        .param("from", from(from))
        .param("to", from(to))
        .query((rs, rowNum) -> new WeekRow(rs.getInt("week_idx"), rs.getLong("milliseconds")))
        .list();
  }

  List<ProjectWeekRow> byProject(UUID userId, List<Instant> weekStarts, Instant from, Instant to) {
    return db.sql(BY_PROJECT_SQL)
        .param("userId", userId)
        .param("weekStarts", toTimestamps(weekStarts))
        .param("from", from(from))
        .param("to", from(to))
        .query(
            (rs, rowNum) ->
                new ProjectWeekRow(
                    rs.getObject("project_id", UUID.class),
                    rs.getString("project_name"),
                    rs.getInt("week_idx"),
                    rs.getLong("milliseconds")))
        .list();
  }

  EstimateAccuracyRow estimateAccuracy(UUID userId, Instant from, Instant to) {
    return db.sql(ESTIMATE_ACCURACY_SQL)
        .param("userId", userId)
        .param("from", from(from))
        .param("to", from(to))
        .query(
            (rs, rowNum) ->
                new EstimateAccuracyRow(
                    rs.getInt("tasks"),
                    rs.getLong("focused_seconds"),
                    rs.getLong("estimate_seconds")))
        .single();
  }

  private static Timestamp[] toTimestamps(List<Instant> instants) {
    return instants.stream().map(Timestamp::from).toArray(Timestamp[]::new);
  }

  record HeatmapRow(int weekday, int hour, long focusedSeconds, Double avgRating) {}

  record WeekRow(int weekIdx, long milliseconds) {}

  record ProjectWeekRow(UUID projectId, String projectName, int weekIdx, long milliseconds) {}

  record EstimateAccuracyRow(int tasks, long focusedSeconds, long estimateSeconds) {}
}
