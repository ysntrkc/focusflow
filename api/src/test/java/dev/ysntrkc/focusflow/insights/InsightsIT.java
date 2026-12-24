package dev.ysntrkc.focusflow.insights;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.AbstractIntegrationTest;
import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.security.JwtService;
import dev.ysntrkc.focusflow.user.Role;
import dev.ysntrkc.focusflow.week.WeekService;
import tools.jackson.databind.ObjectMapper;

class InsightsIT extends AbstractIntegrationTest {
  private static final Instant DEFAULT_NOW = Instant.parse("2026-11-04T12:00:00Z");
  private static final AtomicReference<Instant> TIME = new AtomicReference<>(DEFAULT_NOW);

  @TestBean(name = "clock")
  private Clock clock;

  static Clock clock() {
    return ((InstantSource) TIME::get).withZone(ZoneOffset.UTC);
  }

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JdbcClient db;
  @Autowired private JwtService jwt;
  @Autowired private WeekService weekService;
  @Autowired private ObjectMapper mapper;

  private UUID userId;
  private String bearer;

  @BeforeEach
  void setUp() {
    TIME.set(DEFAULT_NOW);
    userId = createUser("Europe/Istanbul", 10);
    bearer =
        "Bearer "
            + jwt.issueAccessToken(userId, userId + "@example.com", Role.USER, UUID.randomUUID());
  }

  @Test
  void should_splitMidnightIntoTwoCellsWhileKeepingWeekRuleEqualToWeekService() throws Exception {
    // 2026-11-04 is Wednesday; Monday of that week is 2026-11-02.
    // Sunday 2026-11-01 23:30 Europe/Istanbul (+03) = 2026-11-01T20:30:00Z (previous week:
    // 2026-10-26)
    // ends Monday 2026-11-02 00:30 Europe/Istanbul (+03) = 2026-11-01T21:30:00Z.
    UUID projectId = insertProject(userId, "Tez", "#3D3A8C");
    UUID taskId =
        insertTask(
            userId, projectId, "Write chapter", "DONE", 60, Instant.parse("2026-11-02T10:00:00Z"));
    Instant start = Instant.parse("2026-11-01T20:30:00Z");
    Instant end = Instant.parse("2026-11-01T21:30:00Z");
    insertSession(userId, start, end, 4, false, taskId);
    // Overlapping session must be excluded from every section.
    insertSession(userId, start.plusSeconds(3600), end.plusSeconds(3600), 1, true, taskId);

    var raw =
        mvc.perform(get("/api/v1/insights").header("Authorization", bearer).param("weeks", "4"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.weeks.length()").value(4))
            .andExpect(jsonPath("$.estimateAccuracy.tasks").value(1))
            .andExpect(jsonPath("$.estimateAccuracy.ratio").value(1.0))
            .andReturn()
            .getResponse()
            .getContentAsString();
    var response = mapper.readValue(raw, InsightsResponse.class);

    // Heatmap splits 23:30-00:30 into Sunday 23:00 (weekday 7, hour 23) and Monday 00:00 (weekday
    // 1, hour 0).
    assertThat(response.heatmap())
        .containsExactly(
            new InsightsResponse.HeatmapCell(1, 0, 1800, 4.0),
            new InsightsResponse.HeatmapCell(7, 23, 1800, 4.0));

    // Week rule: session started Sunday 23:30 counts wholly in the week starting 2026-10-26,
    // matching WeekService.
    for (var bucket : response.weeks()) {
      var week = weekService.get(userId, bucket.weekStart(), Language.TR);
      assertThat(bucket.focusedSeconds()).isEqualTo(week.focusedSeconds());
      assertThat(bucket.goalSeconds()).isEqualTo(week.goalSeconds());
    }
    assertThat(response.weeks().get(2).weekStart()).isEqualTo(LocalDate.of(2026, 10, 26));
    assertThat(response.weeks().get(2).focusedSeconds()).isEqualTo(3600);
    assertThat(response.weeks().get(3).weekStart()).isEqualTo(LocalDate.of(2026, 11, 2));
    assertThat(response.weeks().get(3).focusedSeconds()).isZero();
    assertThat(response.byProject()).hasSize(1);
    assertThat(response.byProject().getFirst().name()).isEqualTo("Tez");
    assertThat(response.byProject().getFirst().weeks()).containsExactly(0L, 0L, 3600L, 0L);
  }

  @Test
  void should_mergeRepeatedFallBackHourAndSkipSpringForwardGap_when_userZoneHasDst()
      throws Exception {
    // Switch user timezone to Europe/Berlin.
    jdbc.update("UPDATE user_settings SET time_zone = 'Europe/Berlin' WHERE user_id = ?", userId);

    // Fall-back DST: 2026-10-25 in Europe/Berlin repeats local hour 02:00.
    // 00:30Z (02:30+02) -> 01:30Z (02:30+01): 60 min all inside local Sunday hour 2!
    insertSession(
        userId,
        Instant.parse("2026-10-25T00:30:00Z"),
        Instant.parse("2026-10-25T01:30:00Z"),
        5,
        false,
        null);

    // Spring-forward DST: 2026-03-29 in Europe/Berlin skips local hour 02:00 (01:59+01 ->
    // 03:00+02).
    // 00:30Z (01:30+01) -> 01:30Z (03:30+02): 30 min in hour 1, 30 min in hour 3, nothing in hour
    // 2.
    insertSession(
        userId,
        Instant.parse("2026-03-29T00:30:00Z"),
        Instant.parse("2026-03-29T01:30:00Z"),
        3,
        false,
        null);

    var raw =
        mvc.perform(get("/api/v1/insights").header("Authorization", bearer).param("weeks", "52"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    var response = mapper.readValue(raw, InsightsResponse.class);

    assertThat(response.heatmap())
        .containsExactly(
            new InsightsResponse.HeatmapCell(7, 1, 1800, 3.0),
            new InsightsResponse.HeatmapCell(7, 2, 3600, 5.0),
            new InsightsResponse.HeatmapCell(7, 3, 1800, 3.0));
    // Unattributed sessions group under "Projesiz".
    assertThat(response.byProject()).hasSize(1);
    assertThat(response.byProject().getFirst().projectId()).isNull();
    assertThat(response.byProject().getFirst().name()).isEqualTo("Projesiz");
  }

  @Test
  void should_executeAllFourQueriesQuickly_when_analyzing52WeeksOfSyntheticData() throws Exception {
    // Seed 52 weeks x 14 sessions/week = 728 sessions, 1456 segments, 4 projects, 120 done tasks.
    List<UUID> projectIds = new ArrayList<>();
    for (int p = 0; p < 4; p++) {
      projectIds.add(insertProject(userId, "Project " + p, "#3D3A8C"));
    }
    ZoneId zone = ZoneId.of("Europe/Istanbul");
    LocalDate today = LocalDate.now(clock().withZone(zone));
    LocalDate currentMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    LocalDate firstMonday = currentMonday.minusWeeks(51);

    List<UUID> taskIds = new ArrayList<>();
    for (int t = 0; t < 120; t++) {
      LocalDate day = firstMonday.plusDays((t * 3L) % 360);
      Instant completedAt = day.atTime(18, 0).atZone(zone).toInstant();
      taskIds.add(
          insertTask(
              userId,
              projectIds.get(t % projectIds.size()),
              "Task " + t,
              "DONE",
              60 + (t % 4) * 30,
              completedAt));
    }

    for (int w = 0; w < 52; w++) {
      LocalDate monday = firstMonday.plusWeeks(w);
      for (int s = 0; s < 14; s++) {
        LocalDate day = monday.plusDays(s % 7);
        int startHour = 8 + (s % 12);
        Instant sStart = day.atTime(startHour, 15).atZone(zone).toInstant();
        Instant sMid = sStart.plusSeconds(1800);
        Instant sEnd = sStart.plusSeconds(3600);
        UUID sessionId = UuidV7.generate();
        Integer rating = (s % 3 == 0) ? null : 3 + (s % 3);
        jdbc.update(
            """
            INSERT INTO focus_sessions
              (user_id, id, phase, mode, started_at, ended_at, outcome, source, rating, confirmed, "overlaps")
            VALUES (?, ?, 'FOCUS', 'TIMED', ?, ?, 'COMPLETED', 'LIVE', ?, true, false)
            """,
            userId,
            sessionId,
            Timestamp.from(sStart),
            Timestamp.from(sEnd),
            rating);
        UUID taskA = taskIds.get((w * 14 + s) % taskIds.size());
        UUID taskB = (s % 5 == 0) ? null : taskIds.get((w * 14 + s + 1) % taskIds.size());
        jdbc.update(
            """
            INSERT INTO session_segments (user_id, session_id, task_id, position, started_at, ended_at)
            VALUES (?, ?, ?, 0, ?, ?), (?, ?, ?, 1, ?, ?)
            """,
            userId,
            sessionId,
            taskA,
            Timestamp.from(sStart),
            Timestamp.from(sMid),
            userId,
            sessionId,
            taskB,
            Timestamp.from(sMid),
            Timestamp.from(sEnd));
      }
    }
    jdbc.execute("ANALYZE focus_sessions");
    jdbc.execute("ANALYZE session_segments");
    jdbc.execute("ANALYZE tasks");

    List<Instant> weekStarts = new ArrayList<>();
    for (int i = 0; i <= 52; i++) {
      weekStarts.add(firstMonday.plusWeeks(i).atStartOfDay(zone).toInstant());
    }
    Instant from = weekStarts.getFirst();
    Instant to = weekStarts.getLast();
    Timestamp[] weekTs = weekStarts.stream().map(Timestamp::from).toArray(Timestamp[]::new);

    List<String> heatmapPlan =
        db.sql("EXPLAIN ANALYZE " + InsightsRepository.HEATMAP_SQL)
            .param("userId", userId)
            .param("scanFrom", Timestamp.from(from.minus(Duration.ofDays(7))))
            .param("from", Timestamp.from(from))
            .param("to", Timestamp.from(to))
            .param("zone", zone.getId())
            .query(String.class)
            .list();
    List<String> weeksPlan =
        db.sql("EXPLAIN ANALYZE " + InsightsRepository.WEEKS_SQL)
            .param("userId", userId)
            .param("weekStarts", weekTs)
            .param("from", Timestamp.from(from))
            .param("to", Timestamp.from(to))
            .query(String.class)
            .list();
    List<String> projectPlan =
        db.sql("EXPLAIN ANALYZE " + InsightsRepository.BY_PROJECT_SQL)
            .param("userId", userId)
            .param("weekStarts", weekTs)
            .param("from", Timestamp.from(from))
            .param("to", Timestamp.from(to))
            .query(String.class)
            .list();
    List<String> accuracyPlan =
        db.sql("EXPLAIN ANALYZE " + InsightsRepository.ESTIMATE_ACCURACY_SQL)
            .param("userId", userId)
            .param("from", Timestamp.from(from))
            .param("to", Timestamp.from(to))
            .query(String.class)
            .list();

    System.out.println("=== EXPLAIN ANALYZE heatmap ===\n" + String.join("\n", heatmapPlan));
    System.out.println("=== EXPLAIN ANALYZE weeks ===\n" + String.join("\n", weeksPlan));
    System.out.println("=== EXPLAIN ANALYZE byProject ===\n" + String.join("\n", projectPlan));
    System.out.println(
        "=== EXPLAIN ANALYZE estimateAccuracy ===\n" + String.join("\n", accuracyPlan));

    mvc.perform(get("/api/v1/insights").header("Authorization", bearer).param("weeks", "52"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.weeks.length()").value(52))
        .andExpect(jsonPath("$.heatmap").isNotEmpty())
        .andExpect(jsonPath("$.byProject.length()").value(5))
        .andExpect(jsonPath("$.estimateAccuracy.tasks").value(120));
  }

  private UUID createUser(String zone, int weeklyGoalHours) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO users (id, email, password_hash, display_name, role)
        VALUES (?, ?, 'hash', 'User', 'USER')
        """,
        id,
        id + "@example.com");
    jdbc.update(
        """
        INSERT INTO user_settings (user_id, time_zone, weekly_goal_hours)
        VALUES (?, ?, ?)
        """,
        id,
        zone,
        weeklyGoalHours);
    return id;
  }

  private UUID insertProject(UUID userId, String name, String color) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO projects (id, user_id, name, color) VALUES (?, ?, ?, ?)",
        id,
        userId,
        name,
        color);
    return id;
  }

  private UUID insertTask(
      UUID userId,
      UUID projectId,
      String title,
      String status,
      Integer estimateMinutes,
      Instant completedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO tasks (id, user_id, project_id, title, status, estimate_minutes, completed_at)
        VALUES (?, ?, ?, ?, ?, ?, ?)
        """,
        id,
        userId,
        projectId,
        title,
        status,
        estimateMinutes,
        completedAt == null ? null : Timestamp.from(completedAt));
    return id;
  }

  private void insertSession(
      UUID userId, Instant start, Instant end, Integer rating, boolean overlaps, UUID taskId) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO focus_sessions
          (user_id, id, phase, mode, started_at, ended_at, outcome, source, rating, confirmed, "overlaps")
        VALUES (?, ?, 'FOCUS', 'TIMED', ?, ?, 'COMPLETED', 'LIVE', ?, true, ?)
        """,
        userId,
        id,
        Timestamp.from(start),
        Timestamp.from(end),
        rating,
        overlaps);
    jdbc.update(
        """
        INSERT INTO session_segments (user_id, session_id, task_id, position, started_at, ended_at)
        VALUES (?, ?, ?, 0, ?, ?)
        """,
        userId,
        id,
        taskId,
        Timestamp.from(start),
        Timestamp.from(end));
  }
}
