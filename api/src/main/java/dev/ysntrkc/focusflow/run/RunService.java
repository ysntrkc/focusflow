package dev.ysntrkc.focusflow.run;

import static java.sql.Timestamp.from;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.VersionMatch;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.project.ProjectReferences;
import dev.ysntrkc.focusflow.task.TaskReferences;
import lombok.RequiredArgsConstructor;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class RunService {
  private static final Duration MAX_WINDOW = Duration.ofDays(62);
  private static final Duration FINISHED_SINCE_CAP = Duration.ofHours(24);
  private static final Duration HEARTBEAT_LOST_AFTER = Duration.ofMinutes(30);
  private static final Duration NO_HEARTBEAT_LOST_AFTER = Duration.ofHours(72);
  private static final int MAX_METRICS = 50;
  private static final int MAX_METRIC_KEY = 40;
  private static final int MAX_METRIC_STRING = 200;
  private static final int MAX_EVENT_METRICS = 3;
  private static final TypeReference<LinkedHashMap<String, Object>> METRICS_TYPE =
      new TypeReference<>() {};
  private static final String COLUMNS =
      "id, name, status, started_at, finished_at, last_heartbeat_at, project_id, task_id, "
          + "host, note, metrics, version, created_at, updated_at";

  private final JdbcClient db;
  private final ProjectReferences projects;
  private final TaskReferences tasks;
  private final ApplicationEventPublisher events;
  private final ObjectMapper json;
  private final Clock clock;

  @Transactional
  public RunResponse ingestUpsert(UUID userId, UUID id, IngestRunRequest request) {
    if (id.version() != 7 || id.variant() != 2) {
      throw new FieldViolationException("id", "must be a UUIDv7");
    }
    if (request.status() == RunStatus.LOST) {
      throw new BusinessRuleException("Status LOST is set only by the server sweep");
    }
    Map<String, Object> incomingMetrics = validateMetrics(request.metrics());
    String metricsJson = json.writeValueAsString(incomingMetrics);
    UUID resolvedProjectId = resolveProject(userId, request.projectId(), request.project());
    if (request.taskId() != null) {
      tasks.requireActiveForShare(userId, request.taskId());
    }
    Instant now = truncateMicros(clock.instant());
    Instant requestedStart = truncateMicros(request.startedAt());
    Instant requestedFinish = truncateMicros(request.finishedAt());
    String trimmedName = request.name() == null ? null : request.name().strip();
    if (trimmedName != null && trimmedName.isEmpty()) {
      throw new FieldViolationException("name", "must not be blank");
    }
    String trimmedHost = request.host() == null ? null : request.host().strip();

    if (request.status() == RunStatus.RUNNING && requestedFinish != null) {
      throw new BusinessRuleException("RUNNING runs cannot have finishedAt");
    }

    // Attempt atomic creation when required create fields are present.
    if (trimmedName != null && request.status() != null) {
      Instant createStart = requestedStart != null ? requestedStart : now;
      Instant createFinish = null;
      if (request.status() == RunStatus.SUCCEEDED || request.status() == RunStatus.FAILED) {
        createFinish =
            requestedFinish != null
                ? requestedFinish
                : (now.isBefore(createStart) ? createStart : now);
        if (createFinish.isBefore(createStart)) {
          throw new BusinessRuleException("finishedAt cannot be before startedAt");
        }
      }
      Optional<RunResponse> inserted =
          db.sql(
                  """
                  INSERT INTO experiment_runs (
                      id, user_id, project_id, task_id, name, status, started_at, finished_at,
                      host, note, metrics, created_at, updated_at
                  )
                  VALUES (
                      :id, :userId, :projectId, :taskId, :name, :status, :startedAt, :finishedAt,
                      :host, :note, CAST(:metrics AS jsonb), :now, :now
                  )
                  ON CONFLICT (id) DO NOTHING
                  RETURNING\s
                  """
                      + COLUMNS)
              .param("id", id)
              .param("userId", userId)
              .param("projectId", resolvedProjectId, Types.OTHER)
              .param("taskId", request.taskId(), Types.OTHER)
              .param("name", trimmedName)
              .param("status", request.status().name())
              .param("startedAt", from(createStart))
              .param(
                  "finishedAt", createFinish == null ? null : from(createFinish), Types.TIMESTAMP)
              .param("host", trimmedHost, Types.VARCHAR)
              .param("note", request.note(), Types.VARCHAR)
              .param("metrics", metricsJson)
              .param("now", from(now))
              .query(this::mapRun)
              .optional();
      if (inserted.isPresent()) {
        RunResponse created = inserted.get();
        if (created.status() == RunStatus.SUCCEEDED || created.status() == RunStatus.FAILED) {
          publishFinished(userId, created);
        }
        return created;
      }
    }

    // Conditional atomic update for existing runs.
    if (request.status() == RunStatus.RUNNING) {
      Optional<RunResponse> updated =
          conditionalUpdateRunning(
              userId,
              id,
              resolvedProjectId,
              request.taskId(),
              trimmedName,
              requestedStart,
              trimmedHost,
              request.note(),
              metricsJson,
              now);
      if (updated.isPresent()) {
        return updated.get();
      }
    } else if (request.status() == RunStatus.SUCCEEDED || request.status() == RunStatus.FAILED) {
      Optional<RunResponse> transitioned =
          conditionalTransitionToFinished(
              userId,
              id,
              request.status(),
              resolvedProjectId,
              request.taskId(),
              trimmedName,
              requestedStart,
              requestedFinish,
              trimmedHost,
              request.note(),
              metricsJson,
              now);
      if (transitioned.isPresent()) {
        RunResponse finished = transitioned.get();
        publishFinished(userId, finished);
        return finished;
      }
      Optional<RunResponse> repeated =
          conditionalRepeatFinished(
              userId,
              id,
              request.status(),
              resolvedProjectId,
              request.taskId(),
              trimmedName,
              requestedStart,
              trimmedHost,
              request.note(),
              metricsJson,
              now);
      if (repeated.isPresent()) {
        return repeated.get();
      }
    } else {
      // Status omitted: merge metrics/note/metadata onto an existing run without transitioning.
      Optional<RunResponse> merged =
          conditionalMergeMetadata(
              userId,
              id,
              resolvedProjectId,
              request.taskId(),
              trimmedName,
              requestedStart,
              trimmedHost,
              request.note(),
              metricsJson,
              now);
      if (merged.isPresent()) {
        return merged.get();
      }
    }

    throw diagnoseUpsertFailure(
        userId, id, request.status(), trimmedName, requestedStart, requestedFinish);
  }

  @Transactional
  public void heartbeat(UUID userId, UUID id) {
    Instant now = truncateMicros(clock.instant());
    int updated =
        db.sql(
                """
                UPDATE experiment_runs
                SET status = 'RUNNING',
                    finished_at = NULL,
                    last_heartbeat_at = :now,
                    version = version + 1,
                    updated_at = :now
                WHERE id = :id
                  AND user_id = :userId
                  AND deleted_at IS NULL
                  AND status IN ('RUNNING', 'LOST')
                """)
            .param("id", id)
            .param("userId", userId)
            .param("now", from(now))
            .update();
    if (updated == 1) {
      return;
    }
    Optional<String> status =
        db.sql(
                "SELECT status FROM experiment_runs WHERE id = ? AND user_id = ? AND deleted_at IS NULL")
            .params(id, userId)
            .query(String.class)
            .optional();
    if (status.isPresent()) {
      throw new ConflictException("Cannot heartbeat a finished run");
    }
    throw new ResourceNotFoundException("No such run");
  }

  @Transactional
  public int sweepLostRuns() {
    Instant now = truncateMicros(clock.instant());
    Instant heartbeatCutoff = now.minus(HEARTBEAT_LOST_AFTER);
    Instant startedCutoff = now.minus(NO_HEARTBEAT_LOST_AFTER);
    List<SweptRun> lost =
        db.sql(
                """
                UPDATE experiment_runs
                SET status = 'LOST',
                    finished_at = GREATEST(started_at, COALESCE(last_heartbeat_at, started_at)),
                    version = version + 1,
                    updated_at = :now
                WHERE deleted_at IS NULL
                  AND status = 'RUNNING'
                  AND (
                    (last_heartbeat_at IS NOT NULL AND last_heartbeat_at < :heartbeatCutoff)
                    OR (last_heartbeat_at IS NULL AND started_at < :startedCutoff)
                  )
                RETURNING id, user_id, name, status, started_at, finished_at, metrics
                """)
            .param("now", from(now))
            .param("heartbeatCutoff", from(heartbeatCutoff))
            .param("startedCutoff", from(startedCutoff))
            .query(
                (rs, row) ->
                    new SweptRun(
                        rs.getObject("id", UUID.class),
                        rs.getObject("user_id", UUID.class),
                        rs.getString("name"),
                        RunStatus.valueOf(rs.getString("status")),
                        rs.getTimestamp("started_at").toInstant(),
                        rs.getTimestamp("finished_at").toInstant(),
                        parseMetrics(rs.getString("metrics"))))
            .list();
    for (SweptRun run : lost) {
      events.publishEvent(
          new RunFinished(
              run.userId(),
              run.id(),
              run.name(),
              run.status(),
              durationSeconds(run.startedAt(), run.finishedAt()),
              topNumericMetrics(run.metrics())));
    }
    return lost.size();
  }

  @Transactional(readOnly = true)
  public List<RunResponse> list(
      UUID userId, Instant from, Instant to, Instant finishedSince, RunStatus status) {
    if (finishedSince != null) {
      if (from != null || to != null || status != null) {
        throw new FieldViolationException(
            "finishedSince", "cannot be combined with from, to, or status");
      }
      Instant floor = clock.instant().minus(FINISHED_SINCE_CAP);
      Instant effective = finishedSince.isBefore(floor) ? floor : finishedSince;
      return db.sql(
              "SELECT "
                  + COLUMNS
                  + " FROM experiment_runs"
                  + " WHERE user_id = :userId AND deleted_at IS NULL"
                  + " AND finished_at IS NOT NULL AND finished_at >= :since"
                  + " ORDER BY finished_at ASC, id ASC")
          .param("userId", userId)
          .param("since", from(effective))
          .query(this::mapRun)
          .list();
    }
    if (from != null || to != null) {
      if (from == null || to == null) {
        throw new FieldViolationException("from", "both from and to are required");
      }
      if (!to.isAfter(from) || Duration.between(from, to).compareTo(MAX_WINDOW) > 0) {
        throw new FieldViolationException("to", "must be after from and at most 62 days later");
      }
      return db.sql(
              "SELECT "
                  + COLUMNS
                  + " FROM experiment_runs"
                  + " WHERE user_id = :userId AND deleted_at IS NULL"
                  + " AND started_at < :to AND (finished_at IS NULL OR finished_at >= :from)"
                  + " AND (CAST(:status AS varchar) IS NULL OR status = CAST(:status AS varchar))"
                  + " ORDER BY started_at DESC, id DESC")
          .param("userId", userId)
          .param("from", from(from))
          .param("to", from(to))
          .param("status", status == null ? null : status.name(), Types.VARCHAR)
          .query(this::mapRun)
          .list();
    }
    if (status == RunStatus.RUNNING) {
      return db.sql(
              "SELECT "
                  + COLUMNS
                  + " FROM experiment_runs"
                  + " WHERE user_id = :userId AND deleted_at IS NULL AND status = 'RUNNING'"
                  + " ORDER BY started_at DESC, id DESC")
          .param("userId", userId)
          .query(this::mapRun)
          .list();
    }
    throw new FieldViolationException(
        "from", "provide from and to, finishedSince, or status=RUNNING");
  }

  @Transactional(readOnly = true)
  public RunResponse get(UUID userId, UUID id) {
    return db.sql(
            "SELECT "
                + COLUMNS
                + " FROM experiment_runs WHERE user_id = ? AND id = ? AND deleted_at IS NULL")
        .params(userId, id)
        .query(this::mapRun)
        .optional()
        .orElseThrow(() -> new ResourceNotFoundException("No such run"));
  }

  @Transactional
  public RunResponse update(UUID userId, UUID id, String version, UpdateRunRequest request) {
    request.validatePatchValues();
    RunResponse current =
        db.sql(
                "SELECT "
                    + COLUMNS
                    + " FROM experiment_runs WHERE user_id = ? AND id = ? AND deleted_at IS NULL FOR UPDATE")
            .params(userId, id)
            .query(this::mapRun)
            .optional()
            .orElseThrow(() -> new ResourceNotFoundException("No such run"));
    VersionMatch.require(version, current.version());

    String nextName = request.name() != null ? request.name().strip() : current.name();
    String nextNote = current.note();
    if (request.note() != null) {
      nextNote = request.note().value();
    }
    UUID nextProjectId = current.projectId();
    if (request.projectId() != null) {
      UUID candidate = request.projectId().value();
      if (candidate != null) {
        projects.requireActive(userId, candidate);
      }
      nextProjectId = candidate;
    }
    UUID nextTaskId = current.taskId();
    if (request.taskId() != null) {
      UUID candidate = request.taskId().value();
      if (candidate != null) {
        tasks.requireActiveForShare(userId, candidate);
      }
      nextTaskId = candidate;
    }

    RunStatus nextStatus = current.status();
    Instant nextFinishedAt = current.finishedAt();
    Instant now = truncateMicros(clock.instant());
    boolean transitionedToFailed = false;
    if (request.status() != null) {
      if (request.status() != RunStatus.FAILED) {
        throw new FieldViolationException("status", "only FAILED may be set from the web");
      }
      if (current.status() == RunStatus.SUCCEEDED || current.status() == RunStatus.FAILED) {
        throw new ConflictException("Cannot change status of a finished run");
      }
      nextStatus = RunStatus.FAILED;
      if (nextFinishedAt == null) {
        nextFinishedAt = now.isBefore(current.startedAt()) ? current.startedAt() : now;
      }
      transitionedToFailed = true;
    }

    RunResponse saved =
        db.sql(
                """
                UPDATE experiment_runs
                SET name = :name,
                    note = :note,
                    project_id = :projectId,
                    task_id = :taskId,
                    status = :status,
                    finished_at = :finishedAt,
                    version = version + 1,
                    updated_at = :now
                WHERE id = :id AND user_id = :userId AND deleted_at IS NULL
                RETURNING\s
                """
                    + COLUMNS)
            .param("name", nextName)
            .param("note", nextNote, Types.VARCHAR)
            .param("projectId", nextProjectId, Types.OTHER)
            .param("taskId", nextTaskId, Types.OTHER)
            .param("status", nextStatus.name())
            .param(
                "finishedAt", nextFinishedAt == null ? null : from(nextFinishedAt), Types.TIMESTAMP)
            .param("now", from(now))
            .param("id", id)
            .param("userId", userId)
            .query(this::mapRun)
            .single();
    if (transitionedToFailed) {
      publishFinished(userId, saved);
    }
    return saved;
  }

  @Transactional
  public void delete(UUID userId, UUID id, String version) {
    Long currentVersion =
        db.sql(
                "SELECT version FROM experiment_runs WHERE user_id = ? AND id = ? AND deleted_at IS NULL FOR UPDATE")
            .params(userId, id)
            .query(Long.class)
            .optional()
            .orElseThrow(() -> new ResourceNotFoundException("No such run"));
    VersionMatch.require(version, currentVersion);
    Instant now = truncateMicros(clock.instant());
    db.sql(
            "UPDATE experiment_runs SET deleted_at = :now, updated_at = :now WHERE id = :id AND user_id = :userId")
        .param("now", from(now))
        .param("id", id)
        .param("userId", userId)
        .update();
  }

  @Transactional(readOnly = true)
  public List<RunResponse> pageForAssistant(
      UUID userId,
      Instant from,
      Instant to,
      UUID projectId,
      RunStatus status,
      Instant before,
      UUID beforeId,
      int limit) {
    return db.sql(
            "SELECT "
                + COLUMNS
                + " FROM experiment_runs"
                + " WHERE user_id = :userId AND deleted_at IS NULL"
                + " AND started_at >= :from AND started_at < :to"
                + " AND (CAST(:projectId AS uuid) IS NULL OR project_id = CAST(:projectId AS uuid))"
                + " AND (CAST(:status AS varchar) IS NULL OR status = CAST(:status AS varchar))"
                + " AND (CAST(:before AS timestamptz) IS NULL"
                + "      OR started_at < CAST(:before AS timestamptz)"
                + "      OR (started_at = CAST(:before AS timestamptz) AND id < CAST(:beforeId AS uuid)))"
                + " ORDER BY started_at DESC, id DESC LIMIT :limit")
        .param("userId", userId)
        .param("from", from(from))
        .param("to", from(to))
        .param("projectId", projectId, Types.OTHER)
        .param("status", status == null ? null : status.name(), Types.VARCHAR)
        .param("before", before == null ? null : from(before), Types.TIMESTAMP)
        .param("beforeId", beforeId, Types.OTHER)
        .param("limit", limit)
        .query(this::mapRun)
        .list();
  }

  private Optional<RunResponse> conditionalUpdateRunning(
      UUID userId,
      UUID id,
      UUID projectId,
      UUID taskId,
      String name,
      Instant startedAt,
      String host,
      String note,
      String metricsJson,
      Instant now) {
    return db.sql(
            """
            UPDATE experiment_runs
            SET last_heartbeat_at = CASE WHEN status = 'LOST' THEN :now ELSE last_heartbeat_at END,
                status = 'RUNNING',
                finished_at = NULL,
                name = COALESCE(CAST(:name AS varchar), name),
                project_id = COALESCE(CAST(:projectId AS uuid), project_id),
                task_id = COALESCE(CAST(:taskId AS uuid), task_id),
                host = COALESCE(CAST(:host AS varchar), host),
                note = COALESCE(CAST(:note AS varchar), note),
                metrics = metrics || CAST(:metrics AS jsonb),
                version = version + 1,
                updated_at = :now
            WHERE id = :id
              AND user_id = :userId
              AND deleted_at IS NULL
              AND status IN ('RUNNING', 'LOST')
              AND (CAST(:startedAt AS timestamptz) IS NULL OR started_at = CAST(:startedAt AS timestamptz))
              AND (SELECT count(*) FROM jsonb_object_keys(metrics || CAST(:metrics AS jsonb))) <= :maxMetrics
            RETURNING\s
            """
                + COLUMNS)
        .param("id", id)
        .param("userId", userId)
        .param("name", name, Types.VARCHAR)
        .param("projectId", projectId, Types.OTHER)
        .param("taskId", taskId, Types.OTHER)
        .param("startedAt", startedAt == null ? null : from(startedAt), Types.TIMESTAMP)
        .param("host", host, Types.VARCHAR)
        .param("note", note, Types.VARCHAR)
        .param("metrics", metricsJson)
        .param("maxMetrics", MAX_METRICS)
        .param("now", from(now))
        .query(this::mapRun)
        .optional();
  }

  private Optional<RunResponse> conditionalTransitionToFinished(
      UUID userId,
      UUID id,
      RunStatus targetStatus,
      UUID projectId,
      UUID taskId,
      String name,
      Instant startedAt,
      Instant finishedAt,
      String host,
      String note,
      String metricsJson,
      Instant now) {
    return db.sql(
            """
            UPDATE experiment_runs
            SET status = :targetStatus,
                finished_at = COALESCE(CAST(:finishedAt AS timestamptz), GREATEST(started_at, :now)),
                name = COALESCE(CAST(:name AS varchar), name),
                project_id = COALESCE(CAST(:projectId AS uuid), project_id),
                task_id = COALESCE(CAST(:taskId AS uuid), task_id),
                host = COALESCE(CAST(:host AS varchar), host),
                note = COALESCE(CAST(:note AS varchar), note),
                metrics = metrics || CAST(:metrics AS jsonb),
                version = version + 1,
                updated_at = :now
            WHERE id = :id
              AND user_id = :userId
              AND deleted_at IS NULL
              AND status IN ('RUNNING', 'LOST')
              AND (CAST(:startedAt AS timestamptz) IS NULL OR started_at = CAST(:startedAt AS timestamptz))
              AND (CAST(:finishedAt AS timestamptz) IS NULL OR CAST(:finishedAt AS timestamptz) >= started_at)
              AND (SELECT count(*) FROM jsonb_object_keys(metrics || CAST(:metrics AS jsonb))) <= :maxMetrics
            RETURNING\s
            """
                + COLUMNS)
        .param("id", id)
        .param("userId", userId)
        .param("targetStatus", targetStatus.name())
        .param("finishedAt", finishedAt == null ? null : from(finishedAt), Types.TIMESTAMP)
        .param("name", name, Types.VARCHAR)
        .param("projectId", projectId, Types.OTHER)
        .param("taskId", taskId, Types.OTHER)
        .param("startedAt", startedAt == null ? null : from(startedAt), Types.TIMESTAMP)
        .param("host", host, Types.VARCHAR)
        .param("note", note, Types.VARCHAR)
        .param("metrics", metricsJson)
        .param("maxMetrics", MAX_METRICS)
        .param("now", from(now))
        .query(this::mapRun)
        .optional();
  }

  private Optional<RunResponse> conditionalRepeatFinished(
      UUID userId,
      UUID id,
      RunStatus targetStatus,
      UUID projectId,
      UUID taskId,
      String name,
      Instant startedAt,
      String host,
      String note,
      String metricsJson,
      Instant now) {
    return db.sql(
            """
            UPDATE experiment_runs
            SET name = COALESCE(CAST(:name AS varchar), name),
                project_id = COALESCE(CAST(:projectId AS uuid), project_id),
                task_id = COALESCE(CAST(:taskId AS uuid), task_id),
                host = COALESCE(CAST(:host AS varchar), host),
                note = COALESCE(CAST(:note AS varchar), note),
                metrics = metrics || CAST(:metrics AS jsonb),
                version = version + 1,
                updated_at = :now
            WHERE id = :id
              AND user_id = :userId
              AND deleted_at IS NULL
              AND status = :targetStatus
              AND (CAST(:startedAt AS timestamptz) IS NULL OR started_at = CAST(:startedAt AS timestamptz))
              AND (SELECT count(*) FROM jsonb_object_keys(metrics || CAST(:metrics AS jsonb))) <= :maxMetrics
            RETURNING\s
            """
                + COLUMNS)
        .param("id", id)
        .param("userId", userId)
        .param("targetStatus", targetStatus.name())
        .param("name", name, Types.VARCHAR)
        .param("projectId", projectId, Types.OTHER)
        .param("taskId", taskId, Types.OTHER)
        .param("startedAt", startedAt == null ? null : from(startedAt), Types.TIMESTAMP)
        .param("host", host, Types.VARCHAR)
        .param("note", note, Types.VARCHAR)
        .param("metrics", metricsJson)
        .param("maxMetrics", MAX_METRICS)
        .param("now", from(now))
        .query(this::mapRun)
        .optional();
  }

  private Optional<RunResponse> conditionalMergeMetadata(
      UUID userId,
      UUID id,
      UUID projectId,
      UUID taskId,
      String name,
      Instant startedAt,
      String host,
      String note,
      String metricsJson,
      Instant now) {
    return db.sql(
            """
            UPDATE experiment_runs
            SET name = COALESCE(CAST(:name AS varchar), name),
                project_id = COALESCE(CAST(:projectId AS uuid), project_id),
                task_id = COALESCE(CAST(:taskId AS uuid), task_id),
                host = COALESCE(CAST(:host AS varchar), host),
                note = COALESCE(CAST(:note AS varchar), note),
                metrics = metrics || CAST(:metrics AS jsonb),
                version = version + 1,
                updated_at = :now
            WHERE id = :id
              AND user_id = :userId
              AND deleted_at IS NULL
              AND (CAST(:startedAt AS timestamptz) IS NULL OR started_at = CAST(:startedAt AS timestamptz))
              AND (SELECT count(*) FROM jsonb_object_keys(metrics || CAST(:metrics AS jsonb))) <= :maxMetrics
            RETURNING\s
            """
                + COLUMNS)
        .param("id", id)
        .param("userId", userId)
        .param("name", name, Types.VARCHAR)
        .param("projectId", projectId, Types.OTHER)
        .param("taskId", taskId, Types.OTHER)
        .param("startedAt", startedAt == null ? null : from(startedAt), Types.TIMESTAMP)
        .param("host", host, Types.VARCHAR)
        .param("note", note, Types.VARCHAR)
        .param("metrics", metricsJson)
        .param("maxMetrics", MAX_METRICS)
        .param("now", from(now))
        .query(this::mapRun)
        .optional();
  }

  private RuntimeException diagnoseUpsertFailure(
      UUID userId,
      UUID id,
      RunStatus targetStatus,
      String trimmedName,
      Instant requestedStart,
      Instant requestedFinish) {
    Optional<ExistingMeta> existing =
        db.sql("SELECT user_id, deleted_at, status, started_at FROM experiment_runs WHERE id = ?")
            .param(id)
            .query(
                (rs, row) ->
                    new ExistingMeta(
                        rs.getObject("user_id", UUID.class),
                        toInstant(rs, "deleted_at"),
                        RunStatus.valueOf(rs.getString("status")),
                        rs.getTimestamp("started_at").toInstant()))
            .optional();
    if (existing.isEmpty()) {
      if (trimmedName == null) {
        return new FieldViolationException("name", "must not be blank");
      }
      return new FieldViolationException("status", "must not be null");
    }
    ExistingMeta row = existing.get();
    if (!row.userId().equals(userId) || row.deletedAt() != null) {
      return new ConflictException("The run id is already in use");
    }
    if (requestedStart != null && !requestedStart.equals(row.startedAt())) {
      return new ConflictException("startedAt cannot be changed after creation");
    }
    if (requestedFinish != null && requestedFinish.isBefore(row.startedAt())) {
      return new BusinessRuleException("finishedAt cannot be before startedAt");
    }
    if (targetStatus != null
        && (row.status() == RunStatus.SUCCEEDED || row.status() == RunStatus.FAILED)
        && row.status() != targetStatus) {
      return new ConflictException(
          "Cannot transition run from " + row.status() + " to " + targetStatus);
    }
    return new BusinessRuleException("A run can have at most " + MAX_METRICS + " metrics");
  }

  private UUID resolveProject(UUID userId, UUID projectId, String projectName) {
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
    return null;
  }

  private static Map<String, Object> validateMetrics(Map<String, Object> raw) {
    if (raw == null || raw.isEmpty()) {
      return Map.of();
    }
    if (raw.size() > MAX_METRICS) {
      throw new FieldViolationException("metrics", "must have at most " + MAX_METRICS + " entries");
    }
    var clean = new LinkedHashMap<String, Object>();
    for (var entry : raw.entrySet()) {
      String key = entry.getKey();
      Object value = entry.getValue();
      if (key == null || key.isEmpty() || key.length() > MAX_METRIC_KEY) {
        throw new FieldViolationException(
            "metrics", "keys must be 1 to " + MAX_METRIC_KEY + " characters");
      }
      if (value instanceof Number number) {
        double d = number.doubleValue();
        if (!Double.isFinite(d)) {
          throw new FieldViolationException("metrics", "numeric values must be finite");
        }
        clean.put(key, number);
      } else if (value instanceof String text) {
        if (text.length() > MAX_METRIC_STRING) {
          throw new FieldViolationException(
              "metrics", "string values must be at most " + MAX_METRIC_STRING + " characters");
        }
        clean.put(key, text);
      } else {
        throw new FieldViolationException(
            "metrics", "values must be numbers or strings up to " + MAX_METRIC_STRING + " chars");
      }
    }
    return clean;
  }

  private void publishFinished(UUID userId, RunResponse run) {
    events.publishEvent(
        new RunFinished(
            userId,
            run.id(),
            run.name(),
            run.status(),
            durationSeconds(run.startedAt(), run.finishedAt()),
            topNumericMetrics(run.metrics())));
  }

  public static Map<String, Number> numericMetrics(Map<String, Object> metrics) {
    var result = new LinkedHashMap<String, Number>();
    if (metrics == null) {
      return result;
    }
    for (var entry : metrics.entrySet()) {
      if (entry.getValue() instanceof Number number) {
        result.put(entry.getKey(), number);
      }
    }
    return result;
  }

  private static Map<String, Number> topNumericMetrics(Map<String, Object> metrics) {
    var result = new LinkedHashMap<String, Number>();
    if (metrics == null) {
      return result;
    }
    for (var entry : metrics.entrySet()) {
      if (entry.getValue() instanceof Number number) {
        result.put(entry.getKey(), number);
        if (result.size() == MAX_EVENT_METRICS) {
          break;
        }
      }
    }
    return result;
  }

  private static long durationSeconds(Instant startedAt, Instant finishedAt) {
    if (startedAt == null || finishedAt == null) {
      return 0L;
    }
    return Math.max(0L, Duration.between(startedAt, finishedAt).toSeconds());
  }

  private RunResponse mapRun(ResultSet rs, int rowNum) throws SQLException {
    return new RunResponse(
        rs.getObject("id", UUID.class),
        rs.getString("name"),
        RunStatus.valueOf(rs.getString("status")),
        rs.getTimestamp("started_at").toInstant(),
        toInstant(rs, "finished_at"),
        toInstant(rs, "last_heartbeat_at"),
        rs.getObject("project_id", UUID.class),
        rs.getObject("task_id", UUID.class),
        rs.getString("host"),
        rs.getString("note"),
        parseMetrics(rs.getString("metrics")),
        rs.getLong("version"),
        rs.getTimestamp("created_at").toInstant(),
        rs.getTimestamp("updated_at").toInstant());
  }

  private Map<String, Object> parseMetrics(String raw) {
    if (raw == null || raw.isBlank()) {
      return Map.of();
    }
    return json.readValue(raw, METRICS_TYPE);
  }

  private static Instant toInstant(ResultSet rs, String column) throws SQLException {
    Timestamp ts = rs.getTimestamp(column);
    return ts == null ? null : ts.toInstant();
  }

  private static Instant truncateMicros(Instant value) {
    return value == null ? null : value.truncatedTo(ChronoUnit.MICROS);
  }

  private record ExistingMeta(
      UUID userId, Instant deletedAt, RunStatus status, Instant startedAt) {}

  private record SweptRun(
      UUID id,
      UUID userId,
      String name,
      RunStatus status,
      Instant startedAt,
      Instant finishedAt,
      Map<String, Object> metrics) {}
}
