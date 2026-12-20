package dev.ysntrkc.focusflow.wordcount;

import static java.sql.Timestamp.from;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.project.ProjectReferences;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class WordCountService {
  private static final Duration MAX_WINDOW = Duration.ofDays(366);

  private final JdbcClient db;
  private final ProjectReferences projects;
  private final Clock clock;

  @Transactional
  public WordCountResponse ingest(UUID userId, IngestWordCountRequest request) {
    UUID projectId = resolveRequiredProject(userId, request.projectId(), request.project());
    Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    Instant countedAt =
        request.countedAt() == null ? now : request.countedAt().truncatedTo(ChronoUnit.MICROS);
    Instant minuteBucket = countedAt.truncatedTo(ChronoUnit.MINUTES);
    String source = request.source() == null ? null : request.source().strip();
    if (source != null && source.isEmpty()) {
      source = null;
    }
    Optional<WordCountResponse> upserted =
        db.sql(
                """
                INSERT INTO word_counts (
                    id, user_id, project_id, counted_at, minute_bucket, words, source,
                    created_at, updated_at
                )
                VALUES (
                    :id, :userId, :projectId, :countedAt, :minuteBucket, :words, :source,
                    :now, :now
                )
                ON CONFLICT (project_id, minute_bucket) DO UPDATE
                SET counted_at = EXCLUDED.counted_at,
                    words = EXCLUDED.words,
                    source = EXCLUDED.source,
                    updated_at = EXCLUDED.updated_at
                WHERE EXCLUDED.counted_at >= word_counts.counted_at
                RETURNING id, project_id, counted_at, words, source
                """)
            .param("id", UuidV7.generate())
            .param("userId", userId)
            .param("projectId", projectId)
            .param("countedAt", from(countedAt))
            .param("minuteBucket", from(minuteBucket))
            .param("words", request.words())
            .param("source", source, Types.VARCHAR)
            .param("now", from(now))
            .query(this::mapRow)
            .optional();
    if (upserted.isPresent()) {
      return upserted.get();
    }
    return db.sql(
            """
            SELECT id, project_id, counted_at, words, source
            FROM word_counts
            WHERE project_id = :projectId AND minute_bucket = :minuteBucket
            """)
        .param("projectId", projectId)
        .param("minuteBucket", from(minuteBucket))
        .query(this::mapRow)
        .single();
  }

  @Transactional(readOnly = true)
  public ProjectWordCountsResponse listForProject(
      UUID userId, UUID projectId, Instant from, Instant to) {
    if (from == null || to == null) {
      throw new FieldViolationException("from", "both from and to are required");
    }
    if (!to.isAfter(from) || Duration.between(from, to).compareTo(MAX_WINDOW) > 0) {
      throw new FieldViolationException("to", "must be after from and at most 366 days later");
    }
    if (!projects.existsActive(userId, projectId)) {
      throw new ResourceNotFoundException("No such project");
    }
    List<WordCountResponse> points =
        db.sql(
                """
                SELECT id, project_id, counted_at, words, source
                FROM word_counts
                WHERE user_id = :userId AND project_id = :projectId
                  AND counted_at >= :from AND counted_at < :to
                ORDER BY counted_at ASC, id ASC
                """)
            .param("userId", userId)
            .param("projectId", projectId)
            .param("from", from(from))
            .param("to", from(to))
            .query(this::mapRow)
            .list();
    WordCountResponse baselineBeforeFrom =
        db.sql(
                """
                SELECT id, project_id, counted_at, words, source
                FROM word_counts
                WHERE user_id = :userId AND project_id = :projectId
                  AND counted_at < :from
                ORDER BY counted_at DESC, id DESC
                LIMIT 1
                """)
            .param("userId", userId)
            .param("projectId", projectId)
            .param("from", from(from))
            .query(this::mapRow)
            .optional()
            .orElse(null);
    WordCountChange change = null;
    if (!points.isEmpty()) {
      int latest = points.getLast().words();
      if (baselineBeforeFrom != null) {
        change =
            new WordCountChange(
                latest, baselineBeforeFrom.words(), latest - baselineBeforeFrom.words(), false);
      } else {
        int first = points.getFirst().words();
        change = new WordCountChange(latest, first, latest - first, true);
      }
    }
    return new ProjectWordCountsResponse(projectId, points, baselineBeforeFrom, change);
  }

  @Transactional(readOnly = true)
  public Map<UUID, Integer> latestByProject(UUID userId, Collection<UUID> projectIds) {
    if (projectIds == null || projectIds.isEmpty()) {
      return Map.of();
    }
    UUID[] ids = projectIds.stream().distinct().toArray(UUID[]::new);
    var result = new LinkedHashMap<UUID, Integer>();
    db.sql(
            """
            SELECT DISTINCT ON (project_id) project_id, words
            FROM word_counts
            WHERE user_id = :userId AND project_id = ANY(:projectIds)
            ORDER BY project_id, counted_at DESC, id DESC
            """)
        .param("userId", userId)
        .param("projectIds", ids)
        .query(
            (rs, row) -> {
              result.put(rs.getObject("project_id", UUID.class), rs.getInt("words"));
              return null;
            })
        .list();
    return result;
  }

  @Transactional(readOnly = true)
  public List<PeriodProjectWords> forPeriod(UUID userId, Instant from, Instant to) {
    return db.sql(
            """
            WITH in_period AS (
                SELECT project_id, words, counted_at, id
                FROM word_counts
                WHERE user_id = :userId AND counted_at >= :from AND counted_at < :to
            ),
            latest_in_period AS (
                SELECT DISTINCT ON (project_id) project_id, words AS latest_words
                FROM in_period
                ORDER BY project_id, counted_at DESC, id DESC
            ),
            first_in_period AS (
                SELECT DISTINCT ON (project_id) project_id, words AS first_words
                FROM in_period
                ORDER BY project_id, counted_at ASC, id ASC
            ),
            before_period AS (
                SELECT DISTINCT ON (w.project_id) w.project_id, w.words AS before_words
                FROM word_counts w
                JOIN latest_in_period lp ON lp.project_id = w.project_id
                WHERE w.user_id = :userId AND w.counted_at < :from
                ORDER BY w.project_id, w.counted_at DESC, w.id DESC
            )
            SELECT lp.project_id, lp.latest_words, fp.first_words, bp.before_words
            FROM latest_in_period lp
            JOIN first_in_period fp ON fp.project_id = lp.project_id
            LEFT JOIN before_period bp ON bp.project_id = lp.project_id
            """)
        .param("userId", userId)
        .param("from", from(from))
        .param("to", from(to))
        .query(
            (rs, row) -> {
              UUID projectId = rs.getObject("project_id", UUID.class);
              int latest = rs.getInt("latest_words");
              int first = rs.getInt("first_words");
              Integer before = (Integer) rs.getObject("before_words");
              if (before != null) {
                return new PeriodProjectWords(projectId, latest, latest - before, false);
              }
              return new PeriodProjectWords(projectId, latest, latest - first, true);
            })
        .list();
  }

  private UUID resolveRequiredProject(UUID userId, UUID projectId, String projectName) {
    boolean hasName = projectName != null && !projectName.isBlank();
    if (projectId != null && hasName) {
      throw new BusinessRuleException("Provide either projectId or project, not both");
    }
    if (projectId != null) {
      projects.requireActive(userId, projectId);
      return projectId;
    }
    if (projectName != null) {
      return projects.resolveActiveByName(userId, projectName);
    }
    throw new BusinessRuleException("Provide projectId or project");
  }

  private WordCountResponse mapRow(ResultSet rs, int rowNum) throws SQLException {
    return new WordCountResponse(
        rs.getObject("id", UUID.class),
        rs.getObject("project_id", UUID.class),
        rs.getTimestamp("counted_at").toInstant(),
        rs.getInt("words"),
        rs.getString("source"));
  }

  public record PeriodProjectWords(UUID projectId, int latestWords, int delta, boolean fromFirst) {}
}
