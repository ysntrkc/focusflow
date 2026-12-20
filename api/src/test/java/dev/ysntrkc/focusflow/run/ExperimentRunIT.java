package dev.ysntrkc.focusflow.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import dev.ysntrkc.focusflow.assistants.AssistantIntegrationTest;
import dev.ysntrkc.focusflow.common.UuidV7;

@Import(ExperimentRunIT.FinishedEventRecorder.class)
class ExperimentRunIT extends AssistantIntegrationTest {
  private static final String INGEST_RUNS = "/api/v1/ingest/runs/";
  private static final String WEB_RUNS = "/api/v1/runs";
  private static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");

  @Autowired private Clock clock;
  @Autowired private FinishedEventRecorder recorder;

  @Autowired(required = false)
  private RunService runService;

  @Test
  void should_enforceOwnershipAndProjectNameResolution_when_ingestingRuns() throws Exception {
    UUID owner = user();
    UUID other = user();
    String runsToken = scopedToken(owner, List.of("runs:write"));
    UUID ownerProject = createProject(owner, "Thesis");
    UUID otherProject = createProject(other, "Foreign");
    UUID otherTask = createTask(other, otherProject, "Foreign task");

    // Foreign projectId -> 404
    mvc.perform(
            put(INGEST_RUNS + UuidV7.generate())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name", "run-foreign-proj",
                            "status", "RUNNING",
                            "projectId", otherProject))))
        .andExpect(status().isNotFound());

    // Foreign taskId -> 404
    mvc.perform(
            put(INGEST_RUNS + UuidV7.generate())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name", "run-foreign-task",
                            "status", "RUNNING",
                            "taskId", otherTask))))
        .andExpect(status().isNotFound());

    // Unknown project name -> 422
    mvc.perform(
            put(INGEST_RUNS + UuidV7.generate())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name", "run-missing-proj",
                            "status", "RUNNING",
                            "project", "Nonexistent"))))
        .andExpect(status().isUnprocessableContent());

    // Unique project name resolves to projectId
    UUID resolvedRun = UuidV7.generate();
    mvc.perform(
            put(INGEST_RUNS + resolvedRun)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name", "train-model",
                            "status", "RUNNING",
                            "project", "Thesis"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projectId").value(ownerProject.toString()));

    // Ambiguous project name (two active projects with same name) -> 422
    createProject(owner, "Thesis");
    mvc.perform(
            put(INGEST_RUNS + UuidV7.generate())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name", "run-ambiguous",
                            "status", "RUNNING",
                            "project", "Thesis"))))
        .andExpect(status().isUnprocessableContent());
  }

  @Test
  void should_enforceTransitionTableMetricsMergeStartedAtLockAndFinishedEvents_when_updatingRuns()
      throws Exception {
    recorder.clear();
    UUID owner = user();
    String runsToken = scopedToken(owner, List.of("runs:write"));
    UUID runId = UuidV7.generate();
    Instant startedAt = clock.instant().minusSeconds(600).truncatedTo(ChronoUnit.SECONDS);

    // Create RUNNING
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name", "train-model",
                            "status", "RUNNING",
                            "startedAt", startedAt.toString(),
                            "host", "gpu-box-1",
                            "note", "initial",
                            "metrics", Map.of("epoch", 1, "checkpoint", "/tmp/e1.pt")))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("RUNNING"))
        .andExpect(jsonPath("$.metrics.epoch").value(1));
    assertThat(recorder.eventsFor(runId)).isEmpty();

    // Changing startedAt after creation -> 409
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name", "train-model",
                            "status", "RUNNING",
                            "startedAt", startedAt.plusSeconds(5).toString()))))
        .andExpect(status().isConflict());

    // Repeated RUNNING merges metrics and note without emitting run-finished
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "status", "RUNNING",
                            "note", "epoch 5",
                            "metrics",
                                Map.of(
                                    "val_ssim",
                                    0.71,
                                    "val_psnr",
                                    24.5,
                                    "loss",
                                    0.12,
                                    "extra",
                                    9)))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.note").value("epoch 5"))
        .andExpect(jsonPath("$.metrics.epoch").value(1))
        .andExpect(jsonPath("$.metrics.val_ssim").value(0.71));
    assertThat(recorder.eventsFor(runId)).isEmpty();

    // Heartbeat succeeds on RUNNING
    mvc.perform(
            post(INGEST_RUNS + runId + "/heartbeat")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken))
        .andExpect(status().isNoContent());

    // Transition RUNNING -> SUCCEEDED emits exactly one run-finished with at most 3 numeric metrics
    Instant finishedAt = startedAt.plusSeconds(300);
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "status", "SUCCEEDED",
                            "finishedAt", finishedAt.toString(),
                            "metrics", Map.of("val_ssim", 0.74)))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SUCCEEDED"))
        .andExpect(jsonPath("$.metrics.val_ssim").value(0.74))
        .andExpect(jsonPath("$.metrics.epoch").value(1));
    assertThat(recorder.eventsFor(runId)).hasSize(1);
    var finishedEvent = recorder.eventsFor(runId).getFirst();
    assertThat(finishedEvent.status()).isEqualTo(RunStatus.SUCCEEDED);
    assertThat(finishedEvent.durationSeconds()).isEqualTo(300L);
    assertThat(finishedEvent.metrics().size()).isLessThanOrEqualTo(3);
    assertThat(finishedEvent.metrics()).doesNotContainKey("checkpoint");

    // Repeated finishing PUT (same status) returns 200, merges metrics/note, emits NOTHING
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "status", "SUCCEEDED",
                            "note", "final note",
                            "metrics", Map.of("fid", 18.2)))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.note").value("final note"))
        .andExpect(jsonPath("$.metrics.fid").value(18.2));
    assertThat(recorder.eventsFor(runId)).hasSize(1);

    // Cannot transition SUCCEEDED -> FAILED or RUNNING, and late heartbeat -> 409
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("status", "FAILED"))))
        .andExpect(status().isConflict());
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("status", "RUNNING"))))
        .andExpect(status().isConflict());
    mvc.perform(
            post(INGEST_RUNS + runId + "/heartbeat")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken))
        .andExpect(status().isConflict());
  }

  @Test
  void should_markStaleRunsLostWithExpectedFinishedAtAndAllowRecovery_when_sweeping()
      throws Exception {
    recorder.clear();
    UUID owner = user();
    String runsToken = scopedToken(owner, List.of("runs:write"));
    Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);

    UUID staleHeartbeatRun = UuidV7.generate();
    Instant hbStarted = now.minus(Duration.ofHours(2));
    Instant oldHeartbeat = now.minus(Duration.ofMinutes(35));
    mvc.perform(
            put(INGEST_RUNS + staleHeartbeatRun)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name", "stale-hb",
                            "status", "RUNNING",
                            "startedAt", hbStarted.toString()))))
        .andExpect(status().isOk());
    jdbc.update(
        "UPDATE experiment_runs SET last_heartbeat_at = ? WHERE id = ?",
        Timestamp.from(oldHeartbeat),
        staleHeartbeatRun);

    UUID staleNoHbRun = UuidV7.generate();
    Instant oldStarted = now.minus(Duration.ofHours(73));
    mvc.perform(
            put(INGEST_RUNS + staleNoHbRun)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name", "stale-no-hb",
                            "status", "RUNNING",
                            "startedAt", oldStarted.toString()))))
        .andExpect(status().isOk());

    UUID freshRun = UuidV7.generate();
    mvc.perform(
            put(INGEST_RUNS + freshRun)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("name", "fresh", "status", "RUNNING"))))
        .andExpect(status().isOk());

    assertThat(runService).isNotNull();
    runService.sweepLostRuns();

    // Verify finishedAt for both LOST runs
    mvc.perform(
            get(WEB_RUNS + "/" + staleHeartbeatRun)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("LOST"))
        .andExpect(jsonPath("$.finishedAt").value(oldHeartbeat.toString()));
    mvc.perform(
            get(WEB_RUNS + "/" + staleNoHbRun)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("LOST"))
        .andExpect(jsonPath("$.finishedAt").value(oldStarted.toString()));
    mvc.perform(
            get(WEB_RUNS + "/" + freshRun)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("RUNNING"));

    assertThat(recorder.eventsFor(staleHeartbeatRun)).hasSize(1);
    assertThat(recorder.eventsFor(staleNoHbRun)).hasSize(1);
    assertThat(recorder.eventsFor(freshRun)).isEmpty();

    // Heartbeat recovers LOST -> RUNNING and clears finishedAt
    mvc.perform(
            post(INGEST_RUNS + staleHeartbeatRun + "/heartbeat")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken))
        .andExpect(status().isNoContent());
    mvc.perform(
            get(WEB_RUNS + "/" + staleHeartbeatRun)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("RUNNING"))
        .andExpect(jsonPath("$.finishedAt").isEmpty());

    // Real finish after silence wins: LOST -> SUCCEEDED
    mvc.perform(
            put(INGEST_RUNS + staleNoHbRun)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("status", "SUCCEEDED"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SUCCEEDED"));
    assertThat(recorder.eventsFor(staleNoHbRun)).hasSize(2);
  }

  @Test
  void should_notSweepAgainAtOnce_when_lostRunIsRevivedByRunningPut() throws Exception {
    UUID owner = user();
    String runsToken = scopedToken(owner, List.of("runs:write"));
    Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
    UUID runId = UuidV7.generate();
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name",
                            "revived",
                            "status",
                            "RUNNING",
                            "startedAt",
                            now.minus(Duration.ofHours(2)).toString()))))
        .andExpect(status().isOk());
    jdbc.update(
        "UPDATE experiment_runs SET last_heartbeat_at = ? WHERE id = ?",
        Timestamp.from(now.minus(Duration.ofMinutes(40))),
        runId);
    runService.sweepLostRuns();

    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("status", "RUNNING"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("RUNNING"))
        .andExpect(jsonPath("$.finishedAt").isEmpty());
    runService.sweepLostRuns();

    mvc.perform(
            get(WEB_RUNS + "/" + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("RUNNING"));
  }

  @Test
  void should_answerBadRequest_when_deletingRunWithoutIfMatch() throws Exception {
    UUID owner = user();
    String runsToken = scopedToken(owner, List.of("runs:write"));
    UUID runId = UuidV7.generate();
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(Map.of("name", "no-if-match", "status", "RUNNING"))))
        .andExpect(status().isOk());

    mvc.perform(
            delete(WEB_RUNS + "/" + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner)))
        .andExpect(status().isBadRequest());
  }

  @Test
  void should_supportWebCrudFinishedSinceAndSafeMcpListRuns_when_queryingRuns() throws Exception {
    UUID owner = user();
    String jwtToken = session(owner);
    String readToken = scopedToken(owner, List.of("read"));
    String runsToken = scopedToken(owner, List.of("runs:write"));
    UUID projectId = createProject(owner, "Thesis");
    Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);

    UUID runId = UuidV7.generate();
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "name",
                            "dwt-exp",
                            "status",
                            "SUCCEEDED",
                            "projectId",
                            projectId,
                            "startedAt",
                            now.minusSeconds(1800).toString(),
                            "finishedAt",
                            now.minusSeconds(60).toString(),
                            "host",
                            "secret-gpu.internal",
                            "note",
                            "check https://private.example/log",
                            "metrics",
                            Map.of("val_ssim", 0.82, "log_path", "/home/user/run.log")))))
        .andExpect(status().isOk());

    // finishedSince combined with from or to -> 400
    mvc.perform(
            get(WEB_RUNS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken)
                .param("finishedSince", now.minusSeconds(300).toString())
                .param("from", now.minusSeconds(3600).toString()))
        .andExpect(status().isBadRequest());

    // finishedSince alone returns the finished run
    mvc.perform(
            get(WEB_RUNS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken)
                .param("finishedSince", now.minusSeconds(300).toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value(runId.toString()));

    // MCP list_runs exposes safe fields only (no note, no host, no string metrics)
    LocalDate today = LocalDate.ofInstant(now, ISTANBUL);
    var mcpBody =
        json.readTree(
                tool(
                        readToken,
                        "list_runs",
                        "{\"from\":\"%s\",\"to\":\"%s\"}"
                            .formatted(today.minusDays(1), today.plusDays(1)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.isError").value(false))
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray())
            .path("result")
            .path("structuredContent");
    assertThat(mcpBody.at("/runs/0/id").asString()).isEqualTo(runId.toString());
    assertThat(mcpBody.at("/runs/0/name").asString()).isEqualTo("dwt-exp");
    assertThat(mcpBody.at("/runs/0/metrics/val_ssim").asDouble()).isEqualTo(0.82);
    assertThat(mcpBody.at("/runs/0/metrics/log_path").isMissingNode()).isTrue();
    assertThat(mcpBody.at("/runs/0/note").isMissingNode()).isTrue();
    assertThat(mcpBody.at("/runs/0/host").isMissingNode()).isTrue();

    // Web PATCH & DELETE with If-Match
    mvc.perform(
            patch(WEB_RUNS + "/" + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken)
                .header(HttpHeaders.IF_MATCH, "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("name", "dwt-exp-renamed"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("dwt-exp-renamed"))
        .andExpect(jsonPath("$.version").value(1));
    mvc.perform(
            delete(WEB_RUNS + "/" + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken)
                .header(HttpHeaders.IF_MATCH, "1"))
        .andExpect(status().isNoContent());
    mvc.perform(get(WEB_RUNS + "/" + runId).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken))
        .andExpect(status().isNotFound());
  }

  @Test
  void should_streamRunFinishedSseAfterCommit_when_runFinishes() throws Exception {
    UUID owner = user();
    String jwtToken = session(owner);
    String runsToken = scopedToken(owner, List.of("runs:write"));
    Instant started = clock.instant().minusSeconds(120).truncatedTo(ChronoUnit.SECONDS);
    Instant finished = started.plusSeconds(90);

    var stream =
        mvc.perform(
                get("/api/v1/events")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken)
                    .accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(request().asyncStarted())
            .andReturn();
    try {
      await()
          .atMost(Duration.ofSeconds(2))
          .untilAsserted(
              () -> assertThat(stream.getResponse().getContentAsString()).contains("event:timer"));

      UUID runId = UuidV7.generate();
      mvc.perform(
              put(INGEST_RUNS + runId)
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      json.writeValueAsString(
                          Map.of(
                              "name", "sse-exp",
                              "status", "SUCCEEDED",
                              "startedAt", started.toString(),
                              "finishedAt", finished.toString(),
                              "metrics", Map.of("val_ssim", 0.77, "path", "/tmp/x")))))
          .andExpect(status().isOk());

      await()
          .atMost(Duration.ofSeconds(2))
          .untilAsserted(
              () -> {
                String body = stream.getResponse().getContentAsString();
                assertThat(body)
                    .contains("event:run-finished")
                    .contains(runId.toString())
                    .contains("\"val_ssim\":0.77")
                    .doesNotContain("/tmp/x");
              });
    } finally {
      if (stream.getRequest().isAsyncStarted()) {
        stream.getRequest().getAsyncContext().complete();
      }
    }
  }

  private UUID createProject(UUID owner, String name) throws Exception {
    UUID id = UuidV7.generate();
    mvc.perform(
            post("/api/v1/projects")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(Map.of("id", id, "name", name, "color", "#3D3A8C"))))
        .andExpect(status().isCreated());
    return id;
  }

  private UUID createTask(UUID owner, UUID projectId, String title) throws Exception {
    UUID id = UuidV7.generate();
    mvc.perform(
            post("/api/v1/tasks")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "id", id, "title", title, "projectId", projectId, "status", "TODO"))))
        .andExpect(status().isCreated());
    return id;
  }

  private String scopedToken(UUID owner, List<String> scopes) throws Exception {
    return json.readTree(
            mvc.perform(
                    post(TOKENS)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            json.writeValueAsString(
                                Map.of("name", "Script", "expiresInDays", 30, "scopes", scopes))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsByteArray())
        .path("token")
        .asString();
  }

  @Component
  static class FinishedEventRecorder {
    private final CopyOnWriteArrayList<RunFinished> events = new CopyOnWriteArrayList<>();

    @TransactionalEventListener
    void onFinished(RunFinished event) {
      events.add(event);
    }

    List<RunFinished> eventsFor(UUID runId) {
      return events.stream().filter(e -> e.runId().equals(runId)).toList();
    }

    void clear() {
      events.clear();
    }
  }
}
