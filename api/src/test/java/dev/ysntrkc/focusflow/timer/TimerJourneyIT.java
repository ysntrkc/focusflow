package dev.ysntrkc.focusflow.timer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import dev.ysntrkc.focusflow.AbstractIntegrationTest;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.security.JwtService;
import dev.ysntrkc.focusflow.user.Role;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class TimerJourneyIT extends AbstractIntegrationTest {
  private static final String API = "/api/v1";
  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwt;
  @Autowired private ObjectMapper mapper;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private WebApplicationContext webContext;

  @TestBean(name = "clock")
  private Clock clock;

  @Autowired private TimerSweeper sweeper;
  @Autowired private EventBroadcaster broadcaster;

  private static final Instant START = Instant.parse("2099-12-15T09:00:00Z");
  private static final AtomicReference<Instant> TIME = new AtomicReference<>(START);

  static Clock clock() {
    return ((InstantSource) TIME::get).withZone(ZoneOffset.UTC);
  }

  private String owner;
  private String other;

  @BeforeEach
  void createUsers() {
    TIME.set(START);
    owner = createUser();
    other = createUser();
  }

  @Test
  void should_storeSegmentsAndUpdateTotals_when_theSweeperFinishesAResumedTimer() throws Exception {
    // Given
    UUID task = createTask(owner);
    UUID session = UuidV7.generate();
    command(owner, start(session, task)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(25));
    command(owner, change("PAUSE", 1)).andExpect(jsonPath("$.status").value("PAUSED"));
    TIME.set(START.plusSeconds(120));
    command(owner, change("RESUME", 2)).andExpect(jsonPath("$.status").value("RUNNING"));
    Instant deadline = START.plusSeconds(155);
    TIME.set(deadline.plusSeconds(5));

    // When
    sweeper.sweep();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM focus_sessions WHERE id = ?", Long.class, session))
        .isEqualTo(1);
    // Then
    as(owner, get(API + "/timer"))
        .andExpect(jsonPath("$.version").value(4))
        .andExpect(jsonPath("$.lastCompletedSessionId").value(session.toString()));
    var history = json(sessions(owner).andExpect(status().isOk())).get(0);
    assertThat(history.path("endedAt").asString()).isEqualTo(deadline.toString());
    assertThat(history.path("segments")).hasSize(2);
    int seconds = history.path("focusedSeconds").asInt();
    assertThat(seconds).isEqualTo(60);
    as(owner, get(API + "/tasks")).andExpect(jsonPath("$[0].focusedSeconds").value(seconds));
    as(
            owner,
            patch(API + "/sessions/" + session).header("If-Match", 0),
            Map.of("resumeNote", "Continue here", "returnLink", "file:///tmp/draft"))
        .andExpect(status().isOk());
    as(owner, get(API + "/tasks"))
        .andExpect(jsonPath("$[0].resumeNote").value("Continue here"))
        .andExpect(jsonPath("$[0].returnLink").value("file:///tmp/draft"));
    as(owner, delete(API + "/sessions/" + session).header("If-Match", 1))
        .andExpect(status().isNoContent());
    as(owner, get(API + "/tasks")).andExpect(jsonPath("$[0].focusedSeconds").value(0));
  }

  @Test
  void should_acceptOneCommand_when_twoCommandsRaceForTheSameVersion() throws Exception {
    // Given / When
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var ready = new CyclicBarrier(2);
      java.util.concurrent.Callable<Integer> send =
          () -> {
            ready.await(5, TimeUnit.SECONDS);
            return command(owner, start(UuidV7.generate(), null))
                .andReturn()
                .getResponse()
                .getStatus();
          };
      var first = executor.submit(send);
      var second = executor.submit(send);

      // Then
      assertThat(
              java.util.List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
          .containsExactlyInAnyOrder(200, 409);
    }
    as(owner, get(API + "/timer")).andExpect(jsonPath("$.version").value(1));
  }

  @Test
  void should_returnTheLatestSnapshot_when_replayingAnAcceptedCommand() throws Exception {
    // Given
    var start = start(UuidV7.generate(), null);
    command(owner, start).andExpect(status().isOk());
    command(owner, change("PAUSE", 1)).andExpect(status().isOk());

    // When / Then
    command(owner, start)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(2))
        .andExpect(jsonPath("$.status").value("PAUSED"));
  }

  @Test
  void should_sendTheSnapshotFirst_when_aBearerClientSubscribes() throws Exception {
    // Given
    var stream =
        as(owner, get(API + "/events").accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(request().asyncStarted())
            .andReturn();
    // When
    UUID session = UuidV7.generate();
    command(owner, start(session, null)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(61));
    as(owner, get(API + "/timer")).andExpect(jsonPath("$.status").value("IDLE"));
    // Then
    await()
        .atMost(java.time.Duration.ofSeconds(5))
        .untilAsserted(
            () -> {
              String events = stream.getResponse().getContentAsString();
              assertThat(events)
                  .startsWith("event:timer\ndata:")
                  .containsSubsequence(
                      "\"status\":\"IDLE\"",
                      "event:timer",
                      "\"status\":\"RUNNING\"",
                      "event:timer",
                      "\"status\":\"IDLE\"",
                      "event:session-completed",
                      "{\"sessionId\":\"" + session + "\"}");
            });
    stream.getRequest().getAsyncContext().complete();
  }

  @Test
  void should_completeTheStream_when_theBearerExpires() throws Exception {
    TIME.set(START.plus(JwtService.ACCESS_TTL).minusSeconds(1));
    var stream = openStream(mvc);
    try {
      await()
          .atMost(Duration.ofSeconds(1))
          .untilAsserted(
              () -> assertThat(stream.getResponse().getContentAsString()).contains("event:timer"));
      TIME.set(START.plus(JwtService.ACCESS_TTL));

      assertThat(stream.getAsyncResult(2500)).isNull();
      as(owner, get(API + "/events").accept(MediaType.TEXT_EVENT_STREAM))
          .andExpect(status().isUnauthorized());
    } finally {
      finishStream(stream);
    }
  }

  @Test
  void should_deliverTheNewSnapshot_when_anIntermediateVersionIsMissing() throws Exception {
    var stream = openStream(mvc);
    try {
      broadcaster.afterCommit(new TimerChanged(jwt.parse(owner).userId(), snapshot(2), null, null));

      await()
          .atMost(Duration.ofSeconds(2))
          .untilAsserted(
              () ->
                  assertThat(stream.getResponse().getContentAsString())
                      .containsSubsequence("\"version\":0", "\"version\":2"));
    } finally {
      finishStream(stream);
    }
  }

  @Test
  void should_allowTheSweepToProceed_when_aHeartbeatWriteStalls() throws Exception {
    UUID session = UuidV7.generate();
    command(owner, start(session, null)).andExpect(status().isOk());
    var blocked = new BlockingFlush();
    var stream = openStream(blocked.client());
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      try {
        awaitSnapshot(stream, 1);
        blocked.arm();
        var heartbeatAndSweep =
            executor.submit(
                () -> {
                  broadcaster.heartbeat();
                  TIME.set(START.plusSeconds(61));
                  sweeper.sweep();
                });

        assertThat(blocked.entered.await(2, TimeUnit.SECONDS)).isTrue();
        heartbeatAndSweep.get(2, TimeUnit.SECONDS);
        assertThat(
                jdbc.queryForObject(
                    "SELECT count(*) FROM focus_sessions WHERE id = ?", Long.class, session))
            .isEqualTo(1);
      } finally {
        blocked.release.countDown();
        finishStream(stream);
      }
    }
  }

  @Test
  void should_disconnectOnlyTheStalledSubscriber_when_itsQueueFills() throws Exception {
    var blocked = new BlockingFlush();
    var slow = openStream(blocked.client());
    var healthy = openStream(mvc);
    UUID user = jwt.parse(owner).userId();
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      try {
        awaitSnapshot(slow, 0);
        awaitSnapshot(healthy, 0);
        blocked.arm();
        executor.submit(
            () -> broadcaster.afterCommit(new TimerChanged(user, snapshot(1), null, null)));
        assertThat(blocked.entered.await(2, TimeUnit.SECONDS)).isTrue();
        awaitSnapshot(healthy, 1);

        for (int version = 2; version <= 18; version++) {
          var change = new TimerChanged(user, snapshot(version), null, null);
          executor.submit(() -> broadcaster.afterCommit(change)).get(2, TimeUnit.SECONDS);
          awaitSnapshot(healthy, version);
        }
        blocked.release.countDown();

        assertThat(slow.getAsyncResult(2000)).isNull();
        assertThat(slow.getResponse().getContentAsString()).doesNotContain("\"version\":2,");
        broadcaster.afterCommit(new TimerChanged(user, snapshot(19), null, null));
        awaitSnapshot(healthy, 19);
      } finally {
        blocked.release.countDown();
        finishStream(slow);
        finishStream(healthy);
      }
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"START", "SWITCH_TASK"})
  void should_holdATaskShareLockUntilCommit_when_aTimerCommandReferencesIt(String type)
      throws Exception {
    UUID task = createTask(owner);
    Map<String, Object> body;
    if (type.equals("START")) {
      body = start(UuidV7.generate(), task);
    } else {
      command(owner, start(UuidV7.generate(), null)).andExpect(status().isOk());
      body = new java.util.HashMap<>(change(type, 1));
      body.put("taskId", task);
    }

    assertTaskShareLocks(() -> command(owner, body).andExpect(status().isOk()), task);
  }

  @Test
  void should_holdEveryTaskShareLockUntilCommit_when_replacingADayPlan() throws Exception {
    UUID first = createTask(owner);
    UUID second = createTask(owner);
    assertTaskShareLocks(
        () ->
            as(
                    owner,
                    put(API + "/day-plans/2026-12-15"),
                    Map.of("taskIds", java.util.List.of(second, first)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskIds[0]").value(second.toString())),
        first,
        second);
  }

  @Test
  void should_returnProblemDetails_when_resumingWouldOpenThe101stSegment() throws Exception {
    command(owner, start(UuidV7.generate(), null)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(30));
    command(owner, change("PAUSE", 1)).andExpect(status().isOk());
    jdbc.update(
        """
        UPDATE timer_states
        SET closed_segments = (
          SELECT jsonb_agg(jsonb_build_object(
            'taskId', NULL,
            'startedAt', started_at + n * interval '300 milliseconds',
            'endedAt', started_at + (n + 1) * interval '300 milliseconds'
          ) ORDER BY n)
          FROM generate_series(0, 99) AS n
        )
        WHERE user_id = ?
        """,
        jwt.parse(owner).userId());

    command(owner, change("RESUME", 2))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.code").value("SEGMENT_LIMIT"))
        .andExpect(jsonPath("$.detail").value("A focus session can contain at most 100 segments"));
    as(owner, get(API + "/timer"))
        .andExpect(jsonPath("$.status").value("PAUSED"))
        .andExpect(jsonPath("$.version").value(2));
  }

  @Test
  void should_commitExpiry_when_anExtendArrivesAtTheDeadline() throws Exception {
    // Given
    UUID session = UuidV7.generate();
    var start = start(session, null);
    command(owner, start).andExpect(status().isOk());
    TIME.set(START.plusSeconds(60));
    var extend = new java.util.HashMap<>(change("EXTEND", 1));
    extend.put("extendSeconds", 60);

    // When / Then
    command(owner, extend)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.snapshot.version").value(2))
        .andExpect(jsonPath("$.snapshot.lastCompletedSessionId").value(session.toString()));
    command(owner, start).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
    sessions(owner)
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].focusedSeconds").value(60));
  }

  @Test
  void should_keepOnlyTheNewestCommands_when_theReplayWindowFills() throws Exception {
    // Given
    UUID userId = jwt.parse(owner).userId();
    as(owner, get(API + "/timer")).andExpect(status().isOk());
    jdbc.update("UPDATE timer_states SET version = 200 WHERE user_id = ?", userId);
    jdbc.update(
        """
        INSERT INTO timer_commands (user_id, command_id, applied_at, applied_version)
        SELECT ?, gen_random_uuid(), ?, version FROM generate_series(1, 200) AS version
        """,
        userId,
        java.sql.Timestamp.from(START));
    var start = new java.util.HashMap<>(start(UuidV7.generate(), null));
    start.put("expectedVersion", 200);

    // When
    command(owner, start).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(201));

    // Then
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM timer_commands WHERE user_id = ?", Long.class, userId))
        .isEqualTo(200);
    assertThat(
            jdbc.queryForObject(
                "SELECT min(applied_version) FROM timer_commands WHERE user_id = ?",
                Long.class,
                userId))
        .isEqualTo(2);
  }

  @Test
  void should_closeTheOldestConnection_when_aSixthStreamSubscribes() throws Exception {
    // Given / When
    var streams = new java.util.ArrayList<MvcResult>();
    try {
      for (int count = 0; count < 6; count++) {
        streams.add(openStream(mvc));
      }

      // Then
      assertThat(streams.getFirst().getAsyncResult(2000)).isNull();
      broadcaster.heartbeat();
      assertThat(streams.getFirst().getResponse().getContentAsString())
          .doesNotContain(":heartbeat");
      for (var stream : streams.subList(1, 6)) {
        await()
            .atMost(Duration.ofSeconds(2))
            .untilAsserted(
                () -> assertThat(stream.getResponse().getContentAsString()).contains(":heartbeat"));
      }
    } finally {
      streams.forEach(TimerJourneyIT::finishStream);
    }
  }

  @Test
  void should_hideOtherUsersData_when_readingOrWritingThroughTheApi() throws Exception {
    // Given
    UUID task = createTask(owner);
    UUID session = UuidV7.generate();
    command(owner, start(session, task)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(61));
    sweeper.sweep();

    // When / Then
    as(other, get(API + "/tasks")).andExpect(jsonPath("$").isEmpty());
    as(other, patch(API + "/tasks/" + task).header("If-Match", 0), Map.of("title", "Other"))
        .andExpect(status().isNotFound());
    as(other, delete(API + "/tasks/" + task).header("If-Match", 0))
        .andExpect(status().isNotFound());
    sessions(other).andExpect(jsonPath("$").isEmpty());
    as(
            other,
            patch(API + "/sessions/" + session).header("If-Match", 0),
            Map.of("resumeNote", "Other"))
        .andExpect(status().isNotFound());
    as(other, delete(API + "/sessions/" + session).header("If-Match", 0))
        .andExpect(status().isNotFound());
    as(other, get(API + "/timer")).andExpect(jsonPath("$.version").value(0));
    command(other, start(UuidV7.generate(), task)).andExpect(status().isNotFound());
    as(other, put(API + "/day-plans/2026-12-15"), Map.of("taskIds", java.util.List.of(task)))
        .andExpect(status().isUnprocessableContent());
    as(owner, get(API + "/timer"))
        .andExpect(jsonPath("$.lastCompletedSessionId").value(session.toString()));
  }

  @Test
  void should_restartTheLongBreakCycle_when_focusStartsAfterTwoIdleHours() throws Exception {
    // Given
    UUID user = UuidV7.generate();
    String token = createUser(user);
    command(token, focus(UuidV7.generate(), null, 0)).andExpect(status().isOk());
    Instant ended = START.plusSeconds(720);
    TIME.set(ended);
    sweeper.sweep();

    // When
    TIME.set(ended.plus(Duration.ofHours(2)).minusSeconds(1));
    token = accessToken(user);
    command(token, focus(UuidV7.generate(), null, 2))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.cycleIndex").value(1))
        .andExpect(jsonPath("$.lastFocusedAt").value(ended.toString()));
    command(token, change("DISCARD", 3)).andExpect(status().isOk());
    TIME.set(ended.plus(Duration.ofHours(2)));

    // Then
    command(token, focus(UuidV7.generate(), null, 4))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.cycleIndex").value(0));
  }

  @Test
  void should_restoreTheEarlierFocusEnd_when_theOfflineDeviceDiscardedASweptSession()
      throws Exception {
    // Given
    UUID user = UuidV7.generate();
    String token = createUser(user);
    command(token, focus(UuidV7.generate(), null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(720));
    sweeper.sweep();
    command(token, focus(UuidV7.generate(), null, 2)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(1441));
    sweeper.sweep();

    // When
    var result =
        offline(accessToken(user), sync(3, List.of(UuidV7.generate()), List.of(), idle(1)));

    // Then
    result
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("ADOPTED"))
        .andExpect(jsonPath("$.snapshot.lastFocusedAt").value(START.plusSeconds(720).toString()));
  }

  @Test
  void should_replaceASweptSession_when_theOfflineDevicePausedAndFinished() throws Exception {
    UUID task = createTask(owner);
    UUID id = UuidV7.generate();
    command(owner, focus(id, task, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(721));
    sweeper.sweep();
    phaseTwoHistory(owner).andExpect(jsonPath("$[0].focusedSeconds").value(720));

    var body = sync(1, List.of(), List.of(offlineSession(id, task, 0, 600)), idle(1));
    offline(owner, body)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("ADOPTED"))
        .andExpect(jsonPath("$.snapshot.version").value(3))
        .andExpect(jsonPath("$.snapshot.cycleIndex").value(1))
        .andExpect(jsonPath("$.snapshot.lastCompletedSessionId").value(id.toString()))
        .andExpect(jsonPath("$.snapshot.lastFocusedAt").value(START.plusSeconds(600).toString()));
    offline(owner, body)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("ALREADY_APPLIED"))
        .andExpect(jsonPath("$.snapshot.version").value(3));
    phaseTwoHistory(owner)
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value(id.toString()))
        .andExpect(jsonPath("$[0].source").value("OFFLINE"))
        .andExpect(jsonPath("$[0].outcome").value("INTERRUPTED"))
        .andExpect(jsonPath("$[0].focusedSeconds").value(600));
  }

  @Test
  void should_rejectAStaleDelete_when_adoptionReplacesAnExpiry() throws Exception {
    UUID id = UuidV7.generate();
    command(owner, focus(id, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(721));
    sweeper.sweep();
    assertThat(historySession(owner, id).path("version").asInt()).isZero();

    offline(owner, sync(1, List.of(), List.of(offlineSession(id, null, 0, 600)), idle(1)))
        .andExpect(jsonPath("$.result").value("ADOPTED"));
    as(owner, delete(API + "/sessions/" + id).header("If-Match", 0))
        .andExpect(status().isConflict());
    assertThat(historySession(owner, id).path("version").asInt()).isEqualTo(1);
  }

  @Test
  void should_storeDistinctCopies_when_twoSyncsReportTheSameConflictingSession() throws Exception {
    UUID id = UuidV7.generate();
    command(owner, focus(id, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(80));
    command(owner, change("FINISH", 1)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(220));

    var first = sync(1, List.of(), List.of(offlineSession(id, null, 0, 120)), idle(1));
    var second = sync(1, List.of(), List.of(offlineSession(id, null, 0, 180)), idle(1));
    offline(owner, first).andExpect(jsonPath("$.result").value("STORED_SEPARATELY"));
    offline(owner, second).andExpect(jsonPath("$.result").value("STORED_SEPARATELY"));
    offline(owner, first).andExpect(jsonPath("$.result").value("ALREADY_APPLIED"));
    offline(owner, second).andExpect(jsonPath("$.result").value("ALREADY_APPLIED"));

    var history = json(phaseTwoHistory(owner).andExpect(jsonPath("$.length()").value(3)));
    assertThat(history.valueStream().map(session -> session.path("endedAt").asString()).toList())
        .contains(START.plusSeconds(120).toString(), START.plusSeconds(180).toString());
  }

  @Test
  void should_capSeparateRunningTime_when_theDeviceIsPastItsDeadline() throws Exception {
    UUID id = UuidV7.generate();
    command(owner, focus(id, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(80));
    command(owner, change("DISCARD", 1)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(780));

    offline(owner, sync(1, List.of(), List.of(), running(id, 180)))
        .andExpect(jsonPath("$.result").value("STORED_SEPARATELY"));
    resolve(owner, id, 0, "KEEP").andExpect(status().isNoContent());
    var saved = historySession(owner, id);
    assertThat(saved.path("endedAt").asString()).isEqualTo(START.plusSeconds(180).toString());
    assertThat(saved.path("focusedSeconds").asInt()).isEqualTo(180);
  }

  @Test
  void should_rejectACommandReceipt_when_usedAsASyncId() throws Exception {
    var start = focus(UuidV7.generate(), null, 0);
    command(owner, start).andExpect(status().isOk());
    var body = new HashMap<>(sync(1, List.of(), List.of(), idle(0)));
    body.put("syncId", start.get("commandId"));

    offline(owner, body).andExpect(status().isUnprocessableContent());
  }

  @Test
  void should_rejectASyncReceipt_when_usedAsACommandId() throws Exception {
    var body = sync(0, List.of(), List.of(), idle(0));
    offline(owner, body).andExpect(jsonPath("$.result").value("ADOPTED"));
    var start = focus(UuidV7.generate(), null, 1);
    start.put("commandId", body.get("syncId"));

    command(owner, start).andExpect(status().isUnprocessableContent());
  }

  @Test
  void should_rejectASyncId_when_listedAmongItsCommands() throws Exception {
    var body = new HashMap<>(sync(0, List.of(), List.of(), idle(0)));
    body.put("appliedCommandIds", List.of(body.get("syncId")));

    offline(owner, body).andExpect(status().isUnprocessableContent());
  }

  @Test
  void should_rejectAnEarlierSyncId_when_acknowledgedAsACommand() throws Exception {
    var previous = sync(0, List.of(), List.of(), idle(0));
    offline(owner, previous).andExpect(jsonPath("$.result").value("ADOPTED"));

    offline(owner, sync(1, List.of(previous.get("syncId")), List.of(), idle(0)))
        .andExpect(status().isUnprocessableContent());
  }

  @Test
  void should_returnTheCurrentSnapshot_when_anAdoptedOfflineCommandRetries() throws Exception {
    UUID id = UuidV7.generate();
    var start = focus(id, null, 0);
    var finish = change("FINISH", 1);
    TIME.set(START.plusSeconds(120));
    offline(
            owner,
            sync(
                0,
                List.of(start.get("commandId"), finish.get("commandId")),
                List.of(offlineSession(id, null, 0, 100)),
                idle(1)))
        .andExpect(jsonPath("$.result").value("ADOPTED"));
    command(owner, focus(UuidV7.generate(), null, 1)).andExpect(status().isOk());

    command(owner, start).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
    command(owner, finish).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
    phaseTwoHistory(owner).andExpect(jsonPath("$.length()").value(1));
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void should_preserveTheNewerPresence_when_adoptingTheSameExpiredTimer(boolean alreadySwept)
      throws Exception {
    UUID id = UuidV7.generate();
    command(owner, focus(id, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(660));
    as(owner, post(API + "/timer/presence")).andExpect(status().isNoContent());

    TIME.set(START.plusSeconds(721));
    if (alreadySwept) {
      sweeper.sweep();
    }
    var body = new HashMap<>(sync(1, List.of(), List.of(), running(id, 720)));
    body.put("deviceNow", START.plusSeconds(500));
    offline(owner, body).andExpect(jsonPath("$.result").value("ADOPTED"));

    var saved = historySession(owner, id);
    assertThat(saved.path("outcome").asString()).isEqualTo("COMPLETED");
    assertThat(saved.path("attendedUntil").isNull()).isTrue();
    assertThat(saved.path("version").asInt()).isEqualTo(1);
  }

  @Test
  void should_restoreTheExactPausedTime_when_adoptingASnapshot() throws Exception {
    UUID id = UuidV7.generate();
    var start = focus(id, null, 0);
    start.put("durationSeconds", 60);
    command(owner, start).andExpect(status().isOk());
    TIME.set(START.plusMillis(899));
    var pause = change("PAUSE", 1);
    var paused = json(command(owner, pause).andExpect(status().isOk()));

    var live = mapper.convertValue(paused, new TypeReference<Map<String, Object>>() {});
    TIME.set(START.plusSeconds(120));
    offline(owner, sync(2, List.of(), List.of(), live))
        .andExpect(jsonPath("$.result").value("ADOPTED"));
    command(owner, change("RESUME", 3))
        .andExpect(jsonPath("$.endsAt").value(START.plusSeconds(179).plusMillis(101).toString()));
    assertThat(paused.path("pausedRemainingSeconds").asInt()).isEqualTo(60);
    assertThat(paused.path("pausedRemainingMillis").asDecimal())
        .isEqualByComparingTo(new BigDecimal("59101"));
  }

  @Test
  void should_rejectAnUploadedCycleIndexAboveTenThousand() throws Exception {
    offline(owner, sync(0, List.of(), List.of(), idle(10_001)))
        .andExpect(status().isUnprocessableContent());
    offline(owner, sync(0, List.of(), List.of(), idle(10_000)))
        .andExpect(jsonPath("$.snapshot.cycleIndex").value(10_000));
  }

  @Test
  void should_invalidateRemovedAndInsertedHistory_when_anUploadIsAdopted() throws Exception {
    UUID expired = UuidV7.generate();
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    command(owner, focus(expired, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(721));
    sweeper.sweep();
    var stream = openStream(mvc);
    try {
      awaitSnapshot(stream, 2);
      TIME.set(START.plusSeconds(890));
      var body =
          sync(
              1,
              List.of(),
              List.of(offlineSession(first, null, 0, 600), offlineSession(second, null, 730, 850)),
              idle(2));
      new TransactionTemplate(transactions)
          .executeWithoutResult(
              transaction ->
                  assertThatCode(
                          () -> {
                            offline(owner, body).andExpect(jsonPath("$.result").value("ADOPTED"));
                            assertThat(stream.getResponse().getContentAsString())
                                .doesNotContain("event:session-changed");
                          })
                      .doesNotThrowAnyException());
      awaitSnapshot(stream, 3);

      var streamBody = stream.getResponse().getContentAsString();
      for (UUID id : List.of(expired, first, second)) {
        assertThat(streamBody)
            .contains("event:session-changed\ndata:{\"sessionId\":\"" + id + "\"}");
      }
      assertThat(streamBody.split("event:timer", -1)).hasSize(3);
      phaseTwoHistory(owner).andExpect(jsonPath("$.length()").value(2));
    } finally {
      finishStream(stream);
    }
  }

  @Test
  void should_storeAnInterruptedCopy_when_anotherDeviceChangedTheTimer() throws Exception {
    UUID old = UUID.fromString("019b0000-0000-7000-8000-000000000002");
    UUID current = UuidV7.generate();
    command(owner, focus(old, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(80));
    command(owner, change("FINISH", 1)).andExpect(status().isOk());
    command(owner, focus(UuidV7.generate(), null, 2)).andExpect(status().isOk());
    command(owner, change("DISCARD", 3)).andExpect(status().isOk());
    command(owner, focus(current, null, 4)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(180));
    var active = new HashMap<>(idle(0));
    active.putAll(
        Map.of(
            "status",
            "RUNNING",
            "sessionId",
            old,
            "startedAt",
            START,
            "endsAt",
            START.plusSeconds(720),
            "segmentStartedAt",
            START,
            "longBreakEvery",
            4));
    var body = new HashMap<>(sync(1, List.of(), List.of(), active));
    body.put("syncId", UUID.fromString("019b0000-0000-7000-8000-000000000003"));
    offline(owner, body)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("STORED_SEPARATELY"))
        .andExpect(jsonPath("$.snapshot.version").value(5))
        .andExpect(jsonPath("$.snapshot.sessionId").value(current.toString()));

    var history = json(phaseTwoHistory(owner).andExpect(status().isOk()));
    var copy =
        history.findValues("id").stream()
            .map(value -> UUID.fromString(value.asString()))
            .filter(id -> !id.equals(old))
            .findFirst()
            .orElseThrow();
    assertThat(copy).isEqualTo(UUID.fromString("43852e77-25ae-5f1f-8e6d-96ef3c9451d5"));
    resolve(owner, copy, 0, "KEEP")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.detail").value("Zamanlayıcı bitince tekrar dene"));
    as(
            owner,
            post(API + "/sessions/" + copy + "/resolve")
                .header("If-Match", 0)
                .header("X-Interface-Language", "en"),
            Map.of("action", "KEEP"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.detail").value("Try again when the timer has finished"));
    command(owner, change("DISCARD", 5)).andExpect(status().isOk());
    resolve(owner, copy, 0, "KEEP").andExpect(status().isNoContent());
    assertThat(historySession(owner, copy).path("focusedSeconds").asInt()).isEqualTo(100);
    assertThat(historySession(owner, old).path("version").asInt()).isEqualTo(1);

    UUID discarded = UuidV7.generate();
    offline(owner, sync(1, List.of(), List.of(offlineSession(discarded, null, 0, 70)), idle(1)))
        .andExpect(jsonPath("$.result").value("STORED_SEPARATELY"));
    resolve(owner, discarded, 0, "DISCARD").andExpect(status().isNoContent());
    phaseTwoHistory(owner).andExpect(jsonPath("$.length()").value(2));
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void should_requireCommandEvidence_when_syncFollowsAnExclusion(boolean acknowledged)
      throws Exception {
    UUID id = UuidV7.generate();
    command(owner, focus(id, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(120));
    var exclude = new HashMap<>(change("EXCLUDE", 1));
    exclude.put("sessionId", id);
    exclude.put("from", START.plusSeconds(30));
    exclude.put("to", START.plusSeconds(60));
    command(owner, exclude)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.endsAt").value(START.plusSeconds(750).toString()))
        .andExpect(jsonPath("$.focusedSeconds").value(90));
    command(owner, exclude).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));

    var paused = new HashMap<>(idle(0));
    paused.putAll(
        Map.of(
            "status",
            "PAUSED",
            "sessionId",
            id,
            "startedAt",
            START,
            "longBreakEvery",
            4,
            "pausedRemainingMillis",
            630_000,
            "pausedRemainingSeconds",
            630,
            "segments",
            List.of(segment(null, 0, 30), segment(null, 60, 120))));
    if (!acknowledged) {
      paused.put("segments", List.of(segment(null, 0, 120)));
      paused.put("pausedRemainingMillis", 600_000);
      paused.put("pausedRemainingSeconds", 600);
    }
    offline(
            owner,
            sync(
                1, acknowledged ? List.of(exclude.get("commandId")) : List.of(), List.of(), paused))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value(acknowledged ? "ADOPTED" : "STORED_SEPARATELY"))
        .andExpect(jsonPath("$.snapshot.status").value(acknowledged ? "PAUSED" : "RUNNING"))
        .andExpect(jsonPath("$.snapshot.focusedSeconds").value(90));
    if (acknowledged) {
      phaseTwoHistory(owner).andExpect(jsonPath("$").isEmpty());
    } else {
      phaseTwoHistory(owner)
          .andExpect(jsonPath("$[0].overlaps").value(true))
          .andExpect(jsonPath("$[0].source").value("OFFLINE"))
          .andExpect(jsonPath("$[0].segments.length()").value(1));
    }
  }

  @Test
  void should_returnOnlyActiveOwnedSessions_when_gettingSessionById() throws Exception {
    UUID id = UuidV7.generate();
    String path = API + "/sessions/" + id;
    as(owner, get(path)).andExpect(status().isNotFound());

    command(owner, focus(id, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(180));
    command(owner, change("FINISH", 1)).andExpect(status().isOk());
    as(owner, get(path))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(id.toString()))
        .andExpect(jsonPath("$.version").value(0))
        .andExpect(jsonPath("$.source").value("LIVE"))
        .andExpect(jsonPath("$.segments.length()").value(1));
    as(other, get(path)).andExpect(status().isNotFound());
    as(owner, delete(path).header("If-Match", "0")).andExpect(status().isNoContent());
    as(owner, get(path)).andExpect(status().isNotFound());
  }

  @Test
  void should_splitThenDeleteTheStoredSession_when_excludingFinishedFocus() throws Exception {
    UUID id = UuidV7.generate();
    UUID task = createTask(owner);
    command(owner, focus(id, task, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(180));
    command(owner, change("FINISH", 1)).andExpect(status().isOk());
    String path = API + "/sessions/" + id + "/exclude";
    var range = Map.of("from", START.plusSeconds(60), "to", START.plusSeconds(100));
    var stream = openStream(mvc);
    try {
      as(owner, post(path).header("If-Match", "0"), range).andExpect(status().isNoContent());
      await()
          .atMost(Duration.ofSeconds(2))
          .untilAsserted(
              () ->
                  assertThat(stream.getResponse().getContentAsString())
                      .contains("event:session-changed\ndata:{\"sessionId\":\"" + id + "\"}"));
    } finally {
      finishStream(stream);
    }
    phaseTwoHistory(owner)
        .andExpect(jsonPath("$[0].focusedSeconds").value(140))
        .andExpect(jsonPath("$[0].endedAt").value(START.plusSeconds(180).toString()))
        .andExpect(jsonPath("$[0].outcome").value("INTERRUPTED"))
        .andExpect(jsonPath("$[0].version").value(1))
        .andExpect(jsonPath("$[0].segments.length()").value(2))
        .andExpect(jsonPath("$[0].segments[0].endedAt").value(START.plusSeconds(60).toString()))
        .andExpect(jsonPath("$[0].segments[1].startedAt").value(START.plusSeconds(100).toString()))
        .andExpect(jsonPath("$[0].segments[1].taskId").value(task.toString()));
    as(owner, post(path).header("If-Match", "0"), range).andExpect(status().isConflict());
    as(owner, post(path).header("If-Match", "1"), range)
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.code").value("INVALID_EXCLUDE"));
    as(
            owner,
            post(path).header("If-Match", "1"),
            Map.of("from", START.plusSeconds(40), "to", START.plusSeconds(180)))
        .andExpect(status().isNoContent());
    phaseTwoHistory(owner).andExpect(jsonPath("$").isEmpty());
  }

  @Test
  void should_adopt_when_theStartResponseWasLost() throws Exception {
    UUID id = UuidV7.generate();
    var start = focus(id, null, 0);
    command(owner, start).andExpect(status().isOk());
    TIME.set(START.plusSeconds(120));
    var paused = new HashMap<>(idle(0));
    paused.putAll(
        Map.of(
            "status",
            "PAUSED",
            "sessionId",
            id,
            "startedAt",
            START,
            "pausedRemainingSeconds",
            600,
            "pausedRemainingMillis",
            600_000,
            "longBreakEvery",
            4,
            "segments",
            List.of(segment(null, 0, 120))));
    offline(owner, sync(0, List.of(start.get("commandId")), List.of(), paused))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("ADOPTED"))
        .andExpect(jsonPath("$.snapshot.version").value(2))
        .andExpect(jsonPath("$.snapshot.status").value("PAUSED"))
        .andExpect(jsonPath("$.snapshot.focusedSeconds").value(120))
        .andExpect(
            jsonPath("$.snapshot.segments[0].endedAt").value(START.plusSeconds(120).toString()));
  }

  @Test
  void should_preserveTheStoredSession_when_theFinishResponseWasLost() throws Exception {
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    command(owner, focus(first, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(70));
    var finish = change("FINISH", 1);
    command(owner, finish).andExpect(status().isOk());
    TIME.set(START.plusSeconds(200));
    offline(
            owner,
            sync(
                1,
                List.of(finish.get("commandId")),
                List.of(offlineSession(first, null, 0, 75), offlineSession(second, null, 80, 160)),
                idle(2)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("ADOPTED"))
        .andExpect(jsonPath("$.snapshot.cycleIndex").value(2))
        .andExpect(jsonPath("$.snapshot.lastCompletedSessionId").value(second.toString()));
    phaseTwoHistory(owner)
        .andExpect(jsonPath("$[0].source").value("OFFLINE"))
        .andExpect(jsonPath("$[1].source").value("LIVE"))
        .andExpect(jsonPath("$[1].focusedSeconds").value(70));
  }

  @Test
  void should_leaveHistoryUntouched_when_offlinePayloadIsInvalid() throws Exception {
    TIME.set(START.plusSeconds(100));
    offline(
            owner,
            sync(0, List.of(), List.of(offlineSession(UuidV7.generate(), null, 0, 101)), idle(1)))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.code").value("OFFLINE_SYNC_REJECTED"));
    as(owner, get(API + "/timer")).andExpect(jsonPath("$.version").value(0));
    phaseTwoHistory(owner).andExpect(jsonPath("$").isEmpty());
  }

  @ParameterizedTest
  @ValueSource(ints = {45, 120})
  void should_trimAtTheLastPresence_when_aPingFinalizesAnUnattendedTimer(int seconds)
      throws Exception {
    UUID id = UuidV7.generate();
    command(owner, focus(id, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(seconds));
    as(owner, post(API + "/timer/presence")).andExpect(status().isNoContent());
    as(owner, get(API + "/timer")).andExpect(jsonPath("$.version").value(1));
    TIME.set(START.plusSeconds(721));
    as(owner, post(API + "/timer/presence")).andExpect(status().isNoContent());

    phaseTwoHistory(owner)
        .andExpect(jsonPath("$[0].outcome").value("AUTO_COMPLETED"))
        .andExpect(jsonPath("$[0].attendedUntil").value(START.plusSeconds(seconds).toString()))
        .andExpect(jsonPath("$[0].focusedSeconds").value(720));
    as(owner, post(API + "/sessions/" + id + "/trim").header("If-Match", 0))
        .andExpect(status().isNoContent());
    if (seconds < 60) {
      phaseTwoHistory(owner).andExpect(jsonPath("$").isEmpty());
    } else {
      phaseTwoHistory(owner)
          .andExpect(jsonPath("$[0].focusedSeconds").value(seconds))
          .andExpect(jsonPath("$[0].endedAt").value(START.plusSeconds(seconds).toString()))
          .andExpect(jsonPath("$[0].attendedUntil").doesNotExist());
    }
  }

  @Test
  void should_countOnlyUncoveredTime_when_keepingAnOverlappingManualSession() throws Exception {
    UUID task = createTask(owner);
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    TIME.set(START.plusSeconds(220));
    manual(owner, first, task, 60, 120).andExpect(status().isCreated());
    manual(owner, second, task, 0, 180)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.source").value("MANUAL"))
        .andExpect(jsonPath("$.overlaps").value(true))
        .andExpect(jsonPath("$.focusedSeconds").value(0));
    as(owner, get(API + "/tasks")).andExpect(jsonPath("$[0].focusedSeconds").value(60));
    resolve(owner, second, 1, "KEEP").andExpect(status().isConflict());
    resolve(owner, second, 0, "KEEP").andExpect(status().isNoContent());
    as(owner, get(API + "/tasks")).andExpect(jsonPath("$[0].focusedSeconds").value(180));
    phaseTwoHistory(owner)
        .andExpect(jsonPath("$[0].version").value(1))
        .andExpect(jsonPath("$[1].segments.length()").value(2))
        .andExpect(jsonPath("$[1].overlaps").value(false));
  }

  @Test
  void should_scopeEveryPhaseTwoOperationToTheBearer() throws Exception {
    UUID task = createTask(owner);
    UUID active = UuidV7.generate();
    UUID stored = UuidV7.generate();
    command(owner, focus(active, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(120));
    as(other, post(API + "/timer/presence")).andExpect(status().isNoContent());
    manual(owner, stored, task, 0, 60).andExpect(status().isCreated());
    manual(other, stored, task, 0, 60).andExpect(status().isNotFound());
    manual(other, stored, null, 0, 60).andExpect(status().isCreated());
    as(other, post(API + "/sessions/" + active + "/trim").header("If-Match", 0))
        .andExpect(status().isNotFound());
    UUID ownOnly = UuidV7.generate();
    manual(owner, ownOnly, null, 60, 110).andExpect(status().isCreated());
    resolve(other, ownOnly, 0, "DISCARD").andExpect(status().isNotFound());
    as(other, post(API + "/sessions/" + ownOnly + "/trim").header("If-Match", 0))
        .andExpect(status().isNotFound());

    TIME.set(START.plusSeconds(721));
    var deviceSession = offlineSession(active, task, 0, 80);
    offline(other, sync(0, List.of(), List.of(deviceSession), idle(1)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("ADOPTED"));
    as(owner, get(API + "/timer")).andExpect(jsonPath("$.version").value(2));
    assertThat(historySession(owner, active).path("attendedUntil").asString())
        .isEqualTo(START.toString());
    assertThat(historySession(other, active).path("segments").get(0).path("taskId").isNull())
        .isTrue();
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void should_preserveTheSweptDecision_when_theUserEditedOrDeletedIt(boolean remove)
      throws Exception {
    UUID id = UuidV7.generate();
    command(owner, focus(id, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(721));
    sweeper.sweep();
    if (remove) {
      as(owner, delete(API + "/sessions/" + id).header("If-Match", 0))
          .andExpect(status().isNoContent());
    } else {
      as(owner, patch(API + "/sessions/" + id).header("If-Match", 0), Map.of("intent", "Keep"))
          .andExpect(status().isOk());
    }
    var body = sync(1, List.of(), List.of(offlineSession(id, null, 0, 600)), idle(1));
    offline(owner, body).andExpect(jsonPath("$.result").value("STORED_SEPARATELY"));
    phaseTwoHistory(owner).andExpect(jsonPath("$.length()").value(remove ? 1 : 2));
    if (!remove) {
      assertThat(historySession(owner, id).path("intent").asString()).isEqualTo("Keep");
    }
  }

  @Test
  void should_preserveACoveringExpiry_when_anOverlapWasAlreadyResolved() throws Exception {
    UUID id = UuidV7.generate();
    command(owner, focus(id, null, 0)).andExpect(status().isOk());
    TIME.set(START.plusSeconds(840));
    sweeper.sweep();
    UUID manualId = UuidV7.generate();
    manual(owner, manualId, null, 660, 780)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.overlaps").value(true));
    resolve(owner, manualId, 0, "KEEP").andExpect(status().isNoContent());

    offline(owner, sync(1, List.of(), List.of(offlineSession(id, null, 0, 600)), idle(1)))
        .andExpect(jsonPath("$.result").value("STORED_SEPARATELY"));
    assertThat(historySession(owner, id).path("focusedSeconds").asInt()).isEqualTo(720);
    assertThat(historySession(owner, manualId).path("focusedSeconds").asInt()).isEqualTo(60);
  }

  @Test
  void should_expireAdoptedLiveStateAndPublishOneSnapshot_when_bothTimersAreDue() throws Exception {
    UUID id = UuidV7.generate();
    command(owner, focus(id, null, 0)).andExpect(status().isOk());
    var stream = openStream(mvc);
    try {
      awaitSnapshot(stream, 1);
      TIME.set(START.plusSeconds(841));
      var active = new HashMap<>(idle(0));
      active.putAll(
          Map.of(
              "status",
              "RUNNING",
              "sessionId",
              id,
              "startedAt",
              START,
              "endsAt",
              START.plusSeconds(840),
              "segmentStartedAt",
              START,
              "longBreakEvery",
              4));
      var body = new HashMap<>(sync(1, List.of(), List.of(), active));
      body.put("deviceNow", START.plusSeconds(839));
      offline(owner, body)
          .andExpect(jsonPath("$.result").value("ADOPTED"))
          .andExpect(jsonPath("$.snapshot.status").value("IDLE"))
          .andExpect(jsonPath("$.snapshot.version").value(4));
      awaitSnapshot(stream, 4);
      assertThat(stream.getResponse().getContentAsString())
          .doesNotContain("\"version\":2,", "\"version\":3,");
      phaseTwoHistory(owner)
          .andExpect(jsonPath("$.length()").value(1))
          .andExpect(jsonPath("$[0].source").value("OFFLINE"))
          .andExpect(jsonPath("$[0].outcome").value("COMPLETED"))
          .andExpect(jsonPath("$[0].focusedSeconds").value(840));
    } finally {
      finishStream(stream);
    }
  }

  private JsonNode historySession(String token, UUID id) throws Exception {
    for (var session : json(phaseTwoHistory(token).andExpect(status().isOk()))) {
      if (session.path("id").asString().equals(id.toString())) {
        return session;
      }
    }
    throw new AssertionError("Session missing from history: " + id);
  }

  private Map<String, Object> focus(UUID id, UUID task, int version) {
    var body = start(id, task);
    body.put("expectedVersion", version);
    body.put("durationSeconds", 720);
    return body;
  }

  private static Map<String, Object> segment(UUID task, int from, int to) {
    var segment = new HashMap<String, Object>();
    segment.put("taskId", task);
    segment.put("startedAt", START.plusSeconds(from));
    segment.put("endedAt", START.plusSeconds(to));
    return segment;
  }

  private static Map<String, Object> offlineSession(UUID id, UUID task, int from, int to) {
    return Map.of(
        "id",
        id,
        "startedAt",
        START.plusSeconds(from),
        "endedAt",
        START.plusSeconds(to),
        "outcome",
        "INTERRUPTED",
        "segments",
        List.of(segment(task, from, to)));
  }

  private static Map<String, Object> running(UUID id, int deadline) {
    var live = new HashMap<>(idle(0));
    live.putAll(
        Map.of(
            "status",
            "RUNNING",
            "sessionId",
            id,
            "startedAt",
            START,
            "endsAt",
            START.plusSeconds(deadline),
            "segmentStartedAt",
            START,
            "longBreakEvery",
            4));
    return live;
  }

  private static Map<String, Object> idle(int cycle) {
    return Map.of(
        "status",
        "IDLE",
        "phase",
        "FOCUS",
        "segments",
        List.of(),
        "cycleIndex",
        cycle,
        "suggestedNextPhase",
        cycle == 0 ? "FOCUS" : "SHORT_BREAK");
  }

  private Map<String, Object> sync(
      long base, List<?> commands, List<?> sessions, Map<String, Object> live) {
    return Map.of(
        "syncId",
        UuidV7.generate(),
        "baseVersion",
        base,
        "appliedCommandIds",
        commands,
        "deviceNow",
        clock.instant(),
        "sessions",
        sessions,
        "live",
        live);
  }

  private ResultActions offline(String token, Map<String, Object> body) throws Exception {
    return as(token, post(API + "/timer/offline-sync"), body);
  }

  private ResultActions resolve(String token, UUID id, int version, String action)
      throws Exception {
    return as(
        token,
        post(API + "/sessions/" + id + "/resolve").header("If-Match", version),
        Map.of("action", action));
  }

  private ResultActions manual(String token, UUID id, UUID task, int from, int to)
      throws Exception {
    return as(
        token,
        post(API + "/sessions"),
        Map.of(
            "id",
            id,
            "startedAt",
            START.plusSeconds(from),
            "endedAt",
            START.plusSeconds(to),
            "segments",
            List.of(segment(task, from, to))));
  }

  private ResultActions phaseTwoHistory(String token) throws Exception {
    return as(
        token,
        get(API + "/sessions")
            .param("from", START.toString())
            .param("to", START.plusSeconds(900).toString()));
  }

  private String createUser() {
    return createUser(UuidV7.generate());
  }

  private String createUser(UUID id) {
    String email = id + "@example.com";
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?, 'unused', 'Tester')",
        id,
        email);
    return accessToken(id);
  }

  /** Tokens expire with the test clock, so a case that jumps hours needs a fresh one. */
  private String accessToken(UUID id) {
    return jwt.issueAccessToken(id, id + "@example.com", Role.USER, UUID.randomUUID());
  }

  private MvcResult openStream(MockMvc client) throws Exception {
    return client
        .perform(
            get(API + "/events")
                .accept(MediaType.TEXT_EVENT_STREAM)
                .header("Authorization", "Bearer " + owner))
        .andExpect(request().asyncStarted())
        .andReturn();
  }

  private static void finishStream(MvcResult stream) {
    if (stream.getRequest().isAsyncStarted()) {
      stream.getRequest().getAsyncContext().complete();
    }
  }

  private static void awaitSnapshot(MvcResult stream, long version) {
    await()
        .pollInterval(Duration.ofMillis(10))
        .atMost(Duration.ofSeconds(2))
        .untilAsserted(
            () ->
                assertThat(stream.getResponse().getContentAsString())
                    .contains("\"version\":" + version + ","));
  }

  private final class BlockingFlush {
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private volatile boolean armed;

    void arm() {
      armed = true;
    }

    MockMvc client() {
      return MockMvcBuilders.webAppContextSetup(webContext)
          .apply(springSecurity())
          .addFilters(
              (request, response, chain) ->
                  chain.doFilter(
                      request,
                      new HttpServletResponseWrapper((HttpServletResponse) response) {
                        @Override
                        public void flushBuffer() throws IOException {
                          if (armed) {
                            entered.countDown();
                            try {
                              if (!release.await(10, TimeUnit.SECONDS)) {
                                throw new IOException("Test did not release the SSE write");
                              }
                            } catch (InterruptedException e) {
                              Thread.currentThread().interrupt();
                              throw new IOException(e);
                            }
                          }
                          super.flushBuffer();
                        }
                      }))
          .build();
    }
  }

  private static TimerSnapshot snapshot(long version) {
    return new TimerSnapshot(
        version,
        TimerStatus.IDLE,
        TimerPhase.FOCUS,
        TimerMode.TIMED,
        null,
        null,
        null,
        null,
        null,
        null,
        0,
        0,
        TimerPhase.FOCUS,
        null,
        null,
        START,
        List.of(),
        null,
        null,
        null,
        null);
  }

  private void assertTaskShareLocks(ThrowingCallable write, UUID... tasks) {
    var outside = new TransactionTemplate(transactions);
    outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            transaction -> {
              assertThatCode(write).doesNotThrowAnyException();
              for (UUID task : tasks) {
                outside.executeWithoutResult(
                    probe ->
                        assertThat(
                                jdbc.queryForObject(
                                    "SELECT id FROM tasks WHERE id = ? FOR SHARE NOWAIT",
                                    UUID.class,
                                    task))
                            .isEqualTo(task));
                assertThatThrownBy(
                        () ->
                            outside.executeWithoutResult(
                                probe ->
                                    jdbc.queryForObject(
                                        "SELECT id FROM tasks WHERE id = ? FOR NO KEY UPDATE NOWAIT",
                                        UUID.class,
                                        task)))
                    .rootCause()
                    .asInstanceOf(InstanceOfAssertFactories.type(SQLException.class))
                    .extracting(SQLException::getSQLState)
                    .isEqualTo("55P03");
              }
            });
  }

  private UUID createTask(String token) throws Exception {
    UUID id = UuidV7.generate();
    as(token, post(API + "/tasks"), Map.of("id", id, "title", "Draft", "status", "INBOX"))
        .andExpect(status().isCreated());
    return id;
  }

  private Map<String, Object> start(UUID session, UUID task) {
    var body = new java.util.HashMap<>(change("START", 0));
    body.put("sessionId", session);
    body.put("phase", "FOCUS");
    body.put("durationSeconds", 60);
    if (task != null) {
      body.put("taskId", task);
    }
    return body;
  }

  private Map<String, Object> change(String type, int version) {
    return Map.of("commandId", UuidV7.generate(), "type", type, "expectedVersion", version);
  }

  private ResultActions command(String token, Map<String, Object> body) throws Exception {
    return as(token, post(API + "/timer/commands"), body);
  }

  private ResultActions sessions(String token) throws Exception {
    Instant now = clock.instant();
    return as(
        token,
        get(API + "/sessions")
            .param("from", now.minusSeconds(600).toString())
            .param("to", now.plusSeconds(600).toString()));
  }

  private ResultActions as(String token, MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(request.header("Authorization", "Bearer " + token));
  }

  private ResultActions as(String token, MockHttpServletRequestBuilder request, Object body)
      throws Exception {
    return as(
        token,
        request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body)));
  }

  private JsonNode json(ResultActions response) throws Exception {
    return mapper.readTree(response.andReturn().getResponse().getContentAsByteArray());
  }
}
