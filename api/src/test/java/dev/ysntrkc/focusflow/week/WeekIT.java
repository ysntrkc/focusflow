package dev.ysntrkc.focusflow.week;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.AbstractIntegrationTest;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.security.JwtService;
import dev.ysntrkc.focusflow.user.Role;

class WeekIT extends AbstractIntegrationTest {
  private static final String WEEKS = "/api/v1/weeks/";
  private static final LocalDate MONDAY = LocalDate.parse("2026-12-14");
  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwt;

  @ParameterizedTest
  @ValueSource(strings = {"Etc/UTC", "Europe/Istanbul", "America/New_York", "SystemV/AST4"})
  void should_groupFocusBySessionStartAndSplitAttribution_when_theWeekChangesLocally(
      String timeZone) throws Exception {
    var user = user();
    var other = user();
    var project = UuidV7.generate();
    var task = UuidV7.generate();
    var previous = UuidV7.generate();
    var waiting = UuidV7.generate();
    ZoneId zone = ZoneId.of(timeZone);
    Instant from = MONDAY.atStartOfDay(zone).toInstant();
    Instant next = MONDAY.plusWeeks(1).atStartOfDay(zone).toInstant();
    Instant sunday = next.minusSeconds(1800);
    jdbc.update(
        "INSERT INTO user_settings (user_id, weekly_goal_hours, time_zone) VALUES (?, 12, ?)",
        user,
        timeZone);
    jdbc.update(
        "INSERT INTO projects (id, user_id, name, color) VALUES (?, ?, 'Tez', '#3D3A8C')",
        project,
        user);
    jdbc.update(
        """
        INSERT INTO tasks (id, user_id, project_id, title, status, completed_at, resume_note, return_link)
        VALUES (?, ?, ?, 'Bölüm 3.2', 'DONE', ?, 'İkinci paragraf', 'https://example.org')
        """,
        task,
        user,
        project,
        Timestamp.from(sunday));
    jdbc.update(
        """
        INSERT INTO tasks (id, user_id, title, status, completed_at, resume_note)
        VALUES (?, ?, 'Önceki bölüm', 'DONE', ?, 'Eski not')
        """,
        previous,
        user,
        Timestamp.from(from.minusSeconds(1)));
    jdbc.update(
        """
        INSERT INTO tasks (id, user_id, title, status, waiting_on, follow_up_on)
        VALUES (?, ?, 'Bölüm 2', 'WAITING', 'Danışman', DATE '2026-12-21')
        """,
        waiting,
        user);
    tag(user, task, "Yazım");
    tag(user, task, "Okuma");

    // The session and a later segment cross the Monday boundary. Both count on Sunday.
    var crossing = session(user, sunday, next.plusSeconds(700), false);
    segment(user, crossing, task, 0, sunday, next.plusSeconds(600));
    segment(user, crossing, null, 1, next.plusSeconds(640), next.plusSeconds(700));
    var upper = session(user, next, next.plusSeconds(60), false);
    segment(user, upper, task, 0, next, next.plusSeconds(60));
    var lower = session(user, from.minusSeconds(60), from.plusSeconds(60), false);
    segment(user, lower, previous, 0, from, from.plusSeconds(60));
    var deleted = session(user, from, from.plusSeconds(60), true);
    segment(user, deleted, task, 0, from, from.plusSeconds(60));
    var foreign = session(other, sunday, sunday.plusSeconds(60), false);
    segment(other, foreign, null, 0, sunday, sunday.plusSeconds(60));

    mvc.perform(get(WEEKS + MONDAY).header("Authorization", bearer(user)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.focusedSeconds").value(2460))
        .andExpect(jsonPath("$.goalSeconds").value(43200))
        .andExpect(jsonPath("$.days.length()").value(7))
        .andExpect(jsonPath("$.days[0].date").value("2026-12-14"))
        .andExpect(jsonPath("$.days[0].focusedSeconds").value(0))
        .andExpect(jsonPath("$.days[6].date").value("2026-12-20"))
        .andExpect(jsonPath("$.days[6].focusedSeconds").value(2460))
        .andExpect(jsonPath("$.byProject[0].projectId").value(project.toString()))
        .andExpect(jsonPath("$.byProject[0].seconds").value(2400))
        .andExpect(jsonPath("$.byProject[1].projectId").isEmpty())
        .andExpect(jsonPath("$.byProject[1].name").value("Projesiz"))
        .andExpect(jsonPath("$.byProject[1].seconds").value(60))
        .andExpect(jsonPath("$.byTag[*].name", containsInAnyOrder("Yazım", "Okuma")))
        .andExpect(jsonPath("$.byTag[*].seconds", containsInAnyOrder(2400, 2400)))
        .andExpect(jsonPath("$.tasksDone.length()").value(1))
        .andExpect(jsonPath("$.tasksDone[0].id").value(task.toString()))
        .andExpect(jsonPath("$.waitingOn[0].id").value(waiting.toString()))
        .andExpect(jsonPath("$.waitingOn[0].followUpOn").value("2026-12-21"))
        .andExpect(jsonPath("$.resumeNotes.length()").value(1))
        .andExpect(jsonPath("$.resumeNotes[0].taskId").value(task.toString()))
        .andExpect(
            jsonPath("$.markdown")
                .value(org.hamcrest.Matchers.containsString("Odak: 41 dk (hedef 12 sa)")));
    mvc.perform(
            get(WEEKS + MONDAY)
                .header("Authorization", bearer(user))
                .header("X-Interface-Language", "en"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.byProject[1].name").value("No project"))
        .andExpect(
            jsonPath("$.markdown")
                .value(org.hamcrest.Matchers.containsString("Focus: 41 min (goal 12 h)")));
    mvc.perform(get("/api/v1/tasks").param("status", "DONE").header("Authorization", bearer(user)))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath(
                "$[?(@.id == '%s')].focusedSeconds".formatted(task), containsInAnyOrder(2460)));
  }

  @Test
  void should_bucketByJavaMidnights_when_theLegacyZoneHasDifferentDaylightSavingRules()
      throws Exception {
    var user = user();
    jdbc.update(
        "INSERT INTO user_settings (user_id, time_zone) VALUES (?, 'SystemV/EST5EDT')", user);
    var monday = LocalDate.parse("2026-03-16");

    // Java is still on UTC-05:00, while PostgreSQL has switched to UTC-04:00.
    var start = Instant.parse("2026-03-23T04:30:00Z");
    var end = start.plusSeconds(60);
    segment(user, session(user, start, end, false), null, 0, start, end);

    mvc.perform(get(WEEKS + monday).header("Authorization", bearer(user)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.focusedSeconds").value(60))
        .andExpect(jsonPath("$.days[6].date").value("2026-03-22"))
        .andExpect(jsonPath("$.days[6].focusedSeconds").value(60));
  }

  @Test
  void should_sumTruncatedDailyTotals_when_focusHasFractionalSeconds() throws Exception {
    var user = user();
    jdbc.update("INSERT INTO user_settings (user_id, time_zone) VALUES (?, 'Etc/UTC')", user);
    var project = UuidV7.generate();
    var draft = UuidV7.generate();
    var reading = UuidV7.generate();
    jdbc.update(
        "INSERT INTO projects (id, user_id, name, color) VALUES (?, ?, 'Tez', '#3D3A8C')",
        project,
        user);
    jdbc.update(
        "INSERT INTO tasks (id, user_id, project_id, title, status) VALUES (?, ?, ?, 'Taslak', 'TODO')",
        draft,
        user,
        project);
    jdbc.update(
        "INSERT INTO tasks (id, user_id, title, status) VALUES (?, ?, 'Makale', 'TODO')",
        reading,
        user);
    tag(user, draft, "Yazım");
    tag(user, draft, "Tez");
    tag(user, reading, "Okuma");

    var monday = Instant.parse("2026-12-14T12:00:00Z");
    var firstEnd = monday.plusMillis(29_800);
    var secondStart = firstEnd.plusSeconds(1);
    var secondEnd = secondStart.plusMillis(30_800);
    var mondaySession = session(user, monday, secondEnd, false);
    segment(user, mondaySession, draft, 0, monday, firstEnd);
    segment(user, mondaySession, draft, 1, secondStart, secondEnd);
    var tuesday = monday.plusSeconds(86_400);
    var end = tuesday.plusMillis(60_600);
    segment(user, session(user, tuesday, end, false), reading, 0, tuesday, end);

    mvc.perform(get(WEEKS + MONDAY).header("Authorization", bearer(user)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.focusedSeconds").value(120))
        .andExpect(jsonPath("$.days[0].focusedSeconds").value(60))
        .andExpect(jsonPath("$.days[1].focusedSeconds").value(60))
        .andExpect(jsonPath("$.byProject[*].seconds", containsInAnyOrder(60, 60)))
        .andExpect(jsonPath("$.byTag[*].seconds", containsInAnyOrder(60, 60, 60)));
  }

  @Test
  void should_useWholeMillisecondsPerSegment_when_aggregatingWeekBuckets() throws Exception {
    var user = user();
    jdbc.update("INSERT INTO user_settings (user_id, time_zone) VALUES (?, 'Etc/UTC')", user);
    var start = Instant.parse("2026-12-14T12:00:00Z");
    var firstEnd = start.plusNanos(30_999_600_000L);
    var secondStart = firstEnd.plusSeconds(1);
    var secondEnd = secondStart.plusNanos(29_000_400_000L);
    var session = session(user, start, secondEnd, false);
    segment(user, session, null, 0, start, firstEnd);
    segment(user, session, null, 1, secondStart, secondEnd);

    mvc.perform(get(WEEKS + MONDAY).header("Authorization", bearer(user)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.focusedSeconds").value(59))
        .andExpect(jsonPath("$.days[0].focusedSeconds").value(59))
        .andExpect(jsonPath("$.byProject[0].seconds").value(59));
  }

  @Test
  void should_includeAllTimeFocusAndEstimateAccuracy_when_doneTasksHaveEstimates()
      throws Exception {
    var user = user();
    jdbc.update("INSERT INTO user_settings (user_id, time_zone) VALUES (?, 'Etc/UTC')", user);
    var task = UuidV7.generate();
    var offTimer = UuidV7.generate();
    Instant weekStart = Instant.parse("2026-12-14T00:00:00Z");
    Instant priorStart = weekStart.minusSeconds(7 * 86400);
    Instant completedAt = Instant.parse("2026-12-16T15:00:00Z");
    jdbc.update(
        """
        INSERT INTO tasks (id, user_id, title, status, estimate_minutes, completed_at)
        VALUES (?, ?, 'Estimated task', 'DONE', 60, ?)
        """,
        task,
        user,
        Timestamp.from(completedAt));
    jdbc.update(
        """
        INSERT INTO tasks (id, user_id, title, status, estimate_minutes, completed_at)
        VALUES (?, ?, 'Off-timer task', 'DONE', 120, ?)
        """,
        offTimer,
        user,
        Timestamp.from(completedAt.plusSeconds(60)));
    // 30 min prior week + 54 min this week = 84 min = 5040s vs 60 min estimate -> 1.4 (%40 uzun
    // sürdü)
    segment(
        user,
        session(user, priorStart, priorStart.plusSeconds(1800), false),
        task,
        0,
        priorStart,
        priorStart.plusSeconds(1800));
    Instant thisWeek = Instant.parse("2026-12-15T10:00:00Z");
    segment(
        user,
        session(user, thisWeek, thisWeek.plusSeconds(3240), false),
        task,
        0,
        thisWeek,
        thisWeek.plusSeconds(3240));

    mvc.perform(get(WEEKS + MONDAY).header("Authorization", bearer(user)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.tasksDone[0].id").value(task.toString()))
        .andExpect(jsonPath("$.tasksDone[0].estimateMinutes").value(60))
        .andExpect(jsonPath("$.tasksDone[0].focusedSeconds").value(5040))
        .andExpect(jsonPath("$.tasksDone[1].id").value(offTimer.toString()))
        .andExpect(jsonPath("$.tasksDone[1].estimateMinutes").value(120))
        .andExpect(jsonPath("$.tasksDone[1].focusedSeconds").value(0))
        .andExpect(
            jsonPath("$.markdown")
                .value(
                    org.hamcrest.Matchers.containsString("Tahmin isabeti: 1,4 (%40 uzun sürdü)")));
  }

  @Test
  void should_returnAnEmptyWeekWithDefaultSettings_when_noActivityExists() throws Exception {
    String bearer = bearer(user());
    mvc.perform(get(WEEKS + MONDAY.plusDays(1)).header("Authorization", bearer))
        .andExpect(status().isUnprocessableContent());
    mvc.perform(get(WEEKS + MONDAY).header("Authorization", bearer))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.focusedSeconds").value(0))
        .andExpect(jsonPath("$.goalSeconds").value(36000))
        .andExpect(jsonPath("$.days.length()").value(7))
        .andExpect(jsonPath("$.byProject").isEmpty())
        .andExpect(jsonPath("$.byTag").isEmpty())
        .andExpect(jsonPath("$.tasksDone").isEmpty())
        .andExpect(jsonPath("$.waitingOn").isEmpty())
        .andExpect(jsonPath("$.resumeNotes").isEmpty());
  }

  private UUID user() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?, 'unused', 'Week owner')",
        id,
        id + "@example.com");
    return id;
  }

  private String bearer(UUID user) {
    return "Bearer "
        + jwt.issueAccessToken(user, user + "@example.com", Role.USER, UuidV7.generate());
  }

  private UUID session(UUID user, Instant start, Instant end, boolean deleted) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO focus_sessions (id, user_id, started_at, ended_at, outcome, deleted_at)
        VALUES (?, ?, ?, ?, 'COMPLETED', ?)
        """,
        id,
        user,
        Timestamp.from(start),
        Timestamp.from(end),
        deleted ? Timestamp.from(end) : null);
    return id;
  }

  private void segment(
      UUID user, UUID session, UUID task, int position, Instant start, Instant end) {
    jdbc.update(
        """
        INSERT INTO session_segments (user_id, session_id, task_id, position, started_at, ended_at)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        user,
        session,
        task,
        position,
        Timestamp.from(start),
        Timestamp.from(end));
  }

  private void tag(UUID user, UUID task, String name) {
    UUID tag = UuidV7.generate();
    jdbc.update(
        "INSERT INTO tags (id, user_id, name, color) VALUES (?, ?, ?, '#3D3A8C')", tag, user, name);
    jdbc.update("INSERT INTO task_tags (task_id, tag_id) VALUES (?, ?)", task, tag);
  }
}
