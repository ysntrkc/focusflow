package dev.ysntrkc.focusflow.milestone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import dev.ysntrkc.focusflow.AbstractIntegrationTest;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.security.JwtService;
import dev.ysntrkc.focusflow.user.Role;
import tools.jackson.databind.ObjectMapper;

class MilestoneIT extends AbstractIntegrationTest {
  private static final String PROJECTS = "/api/v1/projects";
  private static final String TASKS = "/api/v1/tasks";
  private static final String MILESTONES = "/api/v1/milestones";
  private static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwt;
  @Autowired private ObjectMapper mapper;
  @Autowired private Clock clock;
  @Autowired private EntityManagerFactory emf;

  private UUID ownerId;
  private String owner;
  private UUID otherId;
  private String other;

  @BeforeEach
  void createUsers() {
    ownerId = UuidV7.generate();
    owner = createUser(ownerId);
    otherId = UuidV7.generate();
    other = createUser(otherId);
  }

  @Test
  void should_excludeOverlappingSessionsAndCountDeletedTaskFocus_when_computingMilestoneForecast()
      throws Exception {
    UUID project = createProject(owner, "Tez");
    LocalDate today = LocalDate.now(clock.withZone(ISTANBUL));
    LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    UUID milestone = createMilestone(owner, project, "Bölüm 3", today.plusDays(6), 10);

    UUID liveTask = createTask(owner, project, milestone, "Yazım", "TODO", 120);
    UUID deletedTask = createTask(owner, project, milestone, "Eski taslak", "TODO", 60);

    // Historical focus from 5 weeks ago + 4h each in last 4 weeks -> HISTORY pace = 4h/week (14400
    // s)
    Instant fiveWeeksAgo = monday.minusWeeks(5).atTime(10, 0).atZone(ISTANBUL).toInstant();
    addFocus(ownerId, liveTask, fiveWeeksAgo, 3600, false);
    for (int w = 1; w <= 4; w++) {
      Instant start = monday.minusWeeks(w).atTime(10, 0).atZone(ISTANBUL).toInstant();
      addFocus(ownerId, liveTask, start, 4 * 3600, false);
    }
    // Overlapping unresolved session on liveTask must be ignored.
    Instant overlapStart = monday.minusWeeks(1).atTime(14, 0).atZone(ISTANBUL).toInstant();
    addFocus(ownerId, liveTask, overlapStart, 10 * 3600, true);
    // Deleted task keeps its focus in the milestone's history.
    Instant deletedStart = monday.atTime(9, 0).atZone(ISTANBUL).toInstant();
    addFocus(ownerId, deletedTask, deletedStart, 3600, false);
    mvc.perform(
            delete(TASKS + "/" + deletedTask)
                .header("Authorization", owner)
                .header("If-Match", "0"))
        .andExpect(status().isNoContent());

    // Total focused = 1h (5w ago) + 16h (4w) + 1h (deletedTask) = 18h = 64800s.
    // Estimate = 10h -> remaining = 0, but 1 open task remains -> OVER_ESTIMATE.
    mvc.perform(get(MILESTONES).header("Authorization", owner))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value(milestone.toString()))
        .andExpect(jsonPath("$[0].forecast.status").value("OVER_ESTIMATE"))
        .andExpect(jsonPath("$[0].forecast.basis").value("MILESTONE"))
        .andExpect(jsonPath("$[0].forecast.focusedSeconds").value(18 * 3600))
        .andExpect(jsonPath("$[0].forecast.remainingSeconds").value(0))
        .andExpect(jsonPath("$[0].forecast.paceSeconds").value(4 * 3600))
        .andExpect(jsonPath("$[0].forecast.paceSource").value("HISTORY"))
        .andExpect(jsonPath("$[0].forecast.daysLeft").value(6))
        .andExpect(jsonPath("$[0].forecast.linkedTasks").value(1))
        .andExpect(jsonPath("$[0].forecast.openTasks").value(1));
  }

  @Test
  void should_enforceOwnershipProjectScopeIfMatchAndPatchOrder_when_managingMilestonesAndTasks()
      throws Exception {
    UUID projectA = createProject(owner, "Tez");
    UUID projectB = createProject(owner, "Yan proje");
    UUID otherProject = createProject(other, "Gizli");
    LocalDate today = LocalDate.now(clock.withZone(ISTANBUL));

    // Foreign project -> 404 on create and list
    as(
            owner,
            post(MILESTONES),
            Map.of(
                "id",
                UuidV7.generate(),
                "projectId",
                otherProject,
                "title",
                "Yabancı",
                "dueOn",
                today.plusDays(5).toString()))
        .andExpect(status().isNotFound());
    mvc.perform(
            get(MILESTONES)
                .header("Authorization", owner)
                .param("projectId", otherProject.toString()))
        .andExpect(status().isNotFound());

    UUID milestoneA = createMilestone(owner, projectA, "A1", today.minusDays(2), 5);
    UUID milestoneB = createMilestone(owner, projectB, "B1", today.plusDays(10), null);
    UUID otherMilestone = createMilestone(other, otherProject, "O1", today.plusDays(3), 4);

    // Past dueOn is allowed and forecasts OVERDUE
    mvc.perform(
            get(MILESTONES).header("Authorization", owner).param("projectId", projectA.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].forecast.status").value("OVERDUE"))
        .andExpect(jsonPath("$[0].forecast.daysLeft").value(-2));

    // Foreign milestone on PATCH / DELETE -> 404
    as(other, patch(MILESTONES + "/" + milestoneA).header("If-Match", "0"), Map.of("title", "X"))
        .andExpect(status().isNotFound());
    mvc.perform(
            delete(MILESTONES + "/" + milestoneA)
                .header("Authorization", other)
                .header("If-Match", "0"))
        .andExpect(status().isNotFound());

    // Task linking rules: foreign milestone, wrong project, or no project -> 422
    as(
            owner,
            post(TASKS),
            Map.of("id", UuidV7.generate(), "title", "No project", "milestoneId", milestoneA))
        .andExpect(status().isUnprocessableContent());
    as(
            owner,
            post(TASKS),
            Map.of(
                "id",
                UuidV7.generate(),
                "title",
                "Wrong project",
                "projectId",
                projectA,
                "milestoneId",
                milestoneB))
        .andExpect(status().isUnprocessableContent());
    as(
            owner,
            post(TASKS),
            Map.of(
                "id",
                UuidV7.generate(),
                "title",
                "Foreign milestone",
                "projectId",
                projectA,
                "milestoneId",
                otherMilestone))
        .andExpect(status().isUnprocessableContent());

    // Valid create with estimateMinutes & milestoneId
    UUID task = createTask(owner, projectA, milestoneA, "Bölüm 3.1", "TODO", 90);

    // Project-then-milestone PATCH order: moving to projectB with milestoneB succeeds
    as(
            owner,
            patch(TASKS + "/" + task).header("If-Match", "0"),
            Map.of("projectId", projectB, "milestoneId", milestoneB))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projectId").value(projectB.toString()))
        .andExpect(jsonPath("$.milestoneId").value(milestoneB.toString()))
        .andExpect(jsonPath("$.version").value(1));

    // Moving to projectA with milestoneB -> 422 (checked against resulting projectA)
    as(
            owner,
            patch(TASKS + "/" + task).header("If-Match", "1"),
            Map.of("projectId", projectA, "milestoneId", milestoneB))
        .andExpect(status().isUnprocessableContent());

    // Moving to projectA without milestoneId clears milestoneId
    as(owner, patch(TASKS + "/" + task).header("If-Match", "1"), Map.of("projectId", projectA))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projectId").value(projectA.toString()))
        .andExpect(jsonPath("$.milestoneId").isEmpty())
        .andExpect(jsonPath("$.version").value(2));

    // Milestone PATCH: done true/false, estimateHours null, If-Match conflict
    as(owner, patch(MILESTONES + "/" + milestoneA).header("If-Match", "0"), Map.of("done", true))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.doneAt").isString())
        .andExpect(jsonPath("$.version").value(1))
        .andExpect(jsonPath("$.forecast.status").value("DONE"));
    as(owner, patch(MILESTONES + "/" + milestoneA).header("If-Match", "0"), Map.of("done", false))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(1));
    mvc.perform(
            patch(MILESTONES + "/" + milestoneA)
                .header("Authorization", owner)
                .header("If-Match", "1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"done\":false,\"estimateHours\":null}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.doneAt").isEmpty())
        .andExpect(jsonPath("$.estimateHours").isEmpty())
        .andExpect(jsonPath("$.version").value(2));
  }

  @Test
  void should_clearLinksOnLiveAndDeletedTasksAndBumpLiveVersions_when_deletingAMilestone()
      throws Exception {
    UUID project = createProject(owner, "Tez");
    LocalDate today = LocalDate.now(clock.withZone(ISTANBUL));
    UUID milestone = createMilestone(owner, project, "Teslim", today.plusDays(14), 8);
    UUID liveTask = createTask(owner, project, milestone, "Canlı", "TODO", 60);
    UUID deletedTask = createTask(owner, project, milestone, "Silinmiş", "TODO", 60);

    mvc.perform(
            delete(TASKS + "/" + deletedTask)
                .header("Authorization", owner)
                .header("If-Match", "0"))
        .andExpect(status().isNoContent());
    long deletedVersionBefore =
        jdbc.queryForObject("SELECT version FROM tasks WHERE id = ?", Long.class, deletedTask);
    assertThat(
            jdbc.queryForObject(
                "SELECT milestone_id FROM tasks WHERE id = ?", UUID.class, deletedTask))
        .isEqualTo(milestone);

    // Stale If-Match on milestone delete -> 409
    as(
            owner,
            patch(MILESTONES + "/" + milestone).header("If-Match", "0"),
            Map.of("title", "Teslim 2"))
        .andExpect(status().isOk());
    mvc.perform(
            delete(MILESTONES + "/" + milestone)
                .header("Authorization", owner)
                .header("If-Match", "0"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(1));

    mvc.perform(
            delete(MILESTONES + "/" + milestone)
                .header("Authorization", owner)
                .header("If-Match", "1"))
        .andExpect(status().isNoContent());

    // Both live and deleted tasks have milestone_id cleared; only live task's version bumped.
    assertThat(
            jdbc.queryForObject(
                "SELECT milestone_id FROM tasks WHERE id = ?", UUID.class, liveTask))
        .isNull();
    assertThat(
            jdbc.queryForObject(
                "SELECT milestone_id FROM tasks WHERE id = ?", UUID.class, deletedTask))
        .isNull();
    assertThat(jdbc.queryForObject("SELECT version FROM tasks WHERE id = ?", Long.class, liveTask))
        .isEqualTo(1L);
    assertThat(
            jdbc.queryForObject("SELECT version FROM tasks WHERE id = ?", Long.class, deletedTask))
        .isEqualTo(deletedVersionBefore);
  }

  @Test
  void should_serializeConcurrentMilestoneDeleteAndTaskLink_when_racingInParallel()
      throws Exception {
    UUID project = createProject(owner, "Tez");
    LocalDate today = LocalDate.now(clock.withZone(ISTANBUL));
    var pool = Executors.newFixedThreadPool(2);
    try {
      for (int i = 0; i < 6; i++) {
        UUID milestone = createMilestone(owner, project, "M" + i, today.plusDays(10), 4);
        UUID task = createTask(owner, project, null, "T" + i, "TODO", 30);
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        Callable<Integer> deleteMilestone =
            () -> {
              ready.countDown();
              go.await(5, TimeUnit.SECONDS);
              return mvc.perform(
                      delete(MILESTONES + "/" + milestone)
                          .header("Authorization", owner)
                          .header("If-Match", "0"))
                  .andReturn()
                  .getResponse()
                  .getStatus();
            };
        Callable<Integer> linkTask =
            () -> {
              ready.countDown();
              go.await(5, TimeUnit.SECONDS);
              return as(
                      owner,
                      patch(TASKS + "/" + task).header("If-Match", "0"),
                      Map.of("milestoneId", milestone))
                  .andReturn()
                  .getResponse()
                  .getStatus();
            };
        var delFuture = pool.submit(deleteMilestone);
        var linkFuture = pool.submit(linkTask);
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        go.countDown();
        int delStatus = delFuture.get(10, TimeUnit.SECONDS);
        int linkStatus = linkFuture.get(10, TimeUnit.SECONDS);
        assertThat(delStatus).isEqualTo(204);
        assertThat(linkStatus).isIn(200, 422);
        assertThat(
                jdbc.queryForObject(
                    "SELECT milestone_id FROM tasks WHERE id = ?", UUID.class, task))
            .isNull();
      }
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void
      should_refuseProjectDeleteWithMilestonesAndHideArchivedFromDefaultList_when_queryingMilestones()
          throws Exception {
    UUID project = createProject(owner, "Tez");
    LocalDate today = LocalDate.now(clock.withZone(ISTANBUL));
    UUID milestone = createMilestone(owner, project, "Savunma", today.plusDays(30), 12);

    // Project with open milestone -> 422
    mvc.perform(
            delete(PROJECTS + "/" + project).header("Authorization", owner).header("If-Match", "0"))
        .andExpect(status().isUnprocessableContent());

    // Mark milestone done -> still 422
    as(owner, patch(MILESTONES + "/" + milestone).header("If-Match", "0"), Map.of("done", true))
        .andExpect(status().isOk());
    mvc.perform(
            delete(PROJECTS + "/" + project).header("Authorization", owner).header("If-Match", "0"))
        .andExpect(status().isUnprocessableContent());

    // Reopen and archive the project -> omitted from default list, present when filtering by
    // projectId
    as(owner, patch(MILESTONES + "/" + milestone).header("If-Match", "1"), Map.of("done", false))
        .andExpect(status().isOk());
    as(owner, patch(PROJECTS + "/" + project).header("If-Match", "0"), Map.of("archived", true))
        .andExpect(status().isOk());
    mvc.perform(get(MILESTONES).header("Authorization", owner))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isEmpty());
    mvc.perform(
            get(MILESTONES).header("Authorization", owner).param("projectId", project.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value(milestone.toString()));

    // Deleting the milestone allows deleting the project
    mvc.perform(
            delete(MILESTONES + "/" + milestone)
                .header("Authorization", owner)
                .header("If-Match", "2"))
        .andExpect(status().isNoContent());
    mvc.perform(
            delete(PROJECTS + "/" + project).header("Authorization", owner).header("If-Match", "1"))
        .andExpect(status().isNoContent());
  }

  @Test
  void should_runAFixedQueryCount_when_listingOneOrManyMilestones() throws Exception {
    LocalDate today = LocalDate.now(clock.withZone(ISTANBUL));
    UUID firstProject = createProject(owner, "P1");
    UUID firstMilestone = createMilestone(owner, firstProject, "M1", today.plusDays(5), 5);
    createTask(owner, firstProject, firstMilestone, "T1", "TODO", 60);

    var stats = emf.unwrap(SessionFactory.class).getStatistics();
    boolean wasEnabled = stats.isStatisticsEnabled();
    stats.setStatisticsEnabled(true);
    try {
      stats.clear();
      mvc.perform(get(MILESTONES).header("Authorization", owner))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.length()").value(1));
      long queriesForOne = stats.getPrepareStatementCount();
      assertThat(queriesForOne).isGreaterThan(0);

      // Add 2 more projects, 9 more milestones, and 15 linked tasks
      for (int p = 0; p < 2; p++) {
        UUID proj = createProject(owner, "Extra " + p);
        for (int m = 0; m < 4; m++) {
          UUID ms = createMilestone(owner, proj, "M" + p + "-" + m, today.plusDays(6 + m), 4);
          createTask(owner, proj, ms, "Task " + m, "TODO", 45);
          createTask(owner, proj, ms, "Task2 " + m, "DOING", 30);
        }
      }
      createMilestone(owner, firstProject, "M1b", today.plusDays(15), null);

      stats.clear();
      mvc.perform(get(MILESTONES).header("Authorization", owner))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.length()").value(10));
      long queriesForMany = stats.getPrepareStatementCount();
      assertThat(queriesForMany).isEqualTo(queriesForOne);
    } finally {
      stats.setStatisticsEnabled(wasEnabled);
    }
  }

  private UUID createProject(String bearer, String name) throws Exception {
    UUID id = UuidV7.generate();
    as(bearer, post(PROJECTS), Map.of("id", id, "name", name, "color", "#3D3A8C"))
        .andExpect(status().isCreated());
    return id;
  }

  private UUID createMilestone(
      String bearer, UUID projectId, String title, LocalDate dueOn, Integer estimateHours)
      throws Exception {
    UUID id = UuidV7.generate();
    var body = new java.util.LinkedHashMap<String, Object>();
    body.put("id", id);
    body.put("projectId", projectId);
    body.put("title", title);
    body.put("dueOn", dueOn.toString());
    if (estimateHours != null) {
      body.put("estimateHours", estimateHours);
    }
    as(bearer, post(MILESTONES), body).andExpect(status().isCreated());
    return id;
  }

  private UUID createTask(
      String bearer,
      UUID projectId,
      UUID milestoneId,
      String title,
      String status,
      Integer estimateMinutes)
      throws Exception {
    UUID id = UuidV7.generate();
    var body = new java.util.LinkedHashMap<String, Object>();
    body.put("id", id);
    body.put("title", title);
    body.put("status", status);
    if (projectId != null) {
      body.put("projectId", projectId);
    }
    if (milestoneId != null) {
      body.put("milestoneId", milestoneId);
    }
    if (estimateMinutes != null) {
      body.put("estimateMinutes", estimateMinutes);
    }
    as(bearer, post(TASKS), body).andExpect(status().isCreated());
    return id;
  }

  private void addFocus(UUID userId, UUID taskId, Instant start, long seconds, boolean overlaps) {
    UUID sessionId = UuidV7.generate();
    Instant end = start.plusSeconds(seconds);
    jdbc.update(
        """
        INSERT INTO focus_sessions (id, user_id, started_at, ended_at, outcome, "overlaps")
        VALUES (?, ?, ?, ?, 'COMPLETED', ?)
        """,
        sessionId,
        userId,
        Timestamp.from(start),
        Timestamp.from(end),
        overlaps);
    jdbc.update(
        """
        INSERT INTO session_segments (user_id, session_id, task_id, position, started_at, ended_at)
        VALUES (?, ?, ?, 0, ?, ?)
        """,
        userId,
        sessionId,
        taskId,
        Timestamp.from(start),
        Timestamp.from(end));
  }

  private ResultActions as(String bearer, MockHttpServletRequestBuilder request, Object body)
      throws Exception {
    return mvc.perform(
        request
            .header("Authorization", bearer)
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(body)));
  }

  private String createUser(UUID id) {
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?, 'unused', 'Milestone tester')",
        id,
        id + "@example.com");
    return "Bearer " + jwt.issueAccessToken(id, id + "@example.com", Role.USER, UuidV7.generate());
  }
}
