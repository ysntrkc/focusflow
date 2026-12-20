package dev.ysntrkc.focusflow.assistants;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import dev.ysntrkc.focusflow.common.UuidV7;
import tools.jackson.databind.JsonNode;

class McpToolsIT extends AssistantIntegrationTest {
  private static final LocalDate MONDAY = LocalDate.of(2026, 12, 14);
  private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
  private static final String CAPABILITY =
      "https://private.example/document?signature=do-not-share";
  private static final String OTHER_NAME = "Other account confidential data";

  @Autowired Clock clock;

  @Test
  void should_attributeMatchingSegments_when_filteringAndPagingSessions() throws Exception {
    Seed seed = seed();
    String args =
        """
        {"from":"%s","to":"%s","projectId":"%s","limit":1}
        """
            .formatted(MONDAY, MONDAY, seed.thesis());
    var first = result(seed.token(), "list_sessions", args);
    assertThat(first.at("/sessions/0/id").asString()).isEqualTo(seed.overlap().toString());
    assertThat(first.at("/sessions/0/overlaps").asBoolean()).isTrue();
    assertThat(first.path("totalFocusedSeconds").asLong()).isEqualTo(180);
    String cursor = first.path("nextCursor").asString();
    assertThat(cursor).isNotBlank();
    var second =
        result(
            seed.token(),
            "list_sessions",
            args.strip().replace("}", ",\"cursor\":\"" + cursor + "\"}"));
    assertThat(second.at("/sessions/0/id").asString()).isEqualTo(seed.switched().toString());
    assertThat(second.path("totalFocusedSeconds").asLong()).isEqualTo(180);
    assertThat(second.at("/sessions/0/segments/0/focusedSeconds").asLong()).isEqualTo(180);
    assertThat(second.at("/sessions/0/segments/1/focusedSeconds").asLong()).isEqualTo(420);
    assertThat(second.at("/sessions/0/segments/1/projectId").asString())
        .isEqualTo(seed.otherProject().toString());
    assertThat(second.at("/sessions/0/phase").asString()).isEqualTo("FOCUS");
    assertThat(second.at("/sessions/0/source").asString()).isEqualTo("MANUAL");
    assertThat(second.at("/sessions/0/note").asString()).contains("Session note");
    assertThat(second.path("nextCursor").isNull()).isTrue();
    var other =
        result(
            seed.token(),
            "list_sessions",
            args.replace(seed.thesis().toString(), seed.otherProject().toString()));
    assertThat(other.path("totalFocusedSeconds").asLong()).isEqualTo(420);
    tool(seed.token(), "list_sessions", args.replace("}", ",\"cursor\":\"bad\"}"))
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                    "$.result.isError")
                .value(true));
  }

  @Test
  void should_offerAToolError_when_aSessionTaskFilterIsUnknown() throws Exception {
    tool(
            personal(user()),
            "list_sessions",
            """
        {"from":"%s","to":"%s","taskId":"%s"}
        """
                .formatted(MONDAY, MONDAY, UuidV7.generate()))
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                    "$.result.isError")
                .value(true));
  }

  @Test
  void should_filterEveryWeekSection_when_aProjectOrTagIsSelected() throws Exception {
    Seed seed = seed();
    var project =
        result(
            seed.token(),
            "get_week",
            """
        {"weekStart":"%s","projectId":"%s"}
        """
                .formatted(MONDAY, seed.thesis()));
    assertThat(project.path("focusedSeconds").asLong()).isEqualTo(180);
    assertThat(project.at("/days/0/focusedSeconds").asLong()).isEqualTo(180);
    assertThat(project.path("byProject").size()).isEqualTo(1);
    assertThat(project.path("byTag").size()).isEqualTo(1);
    assertThat(project.at("/tasksDone/0/projectId").asString()).isEqualTo(seed.thesis().toString());
    assertThat(project.at("/tasksDone/0/tagIds/0").asString()).isEqualTo(seed.tag().toString());
    assertThat(project.path("waitingOn").isEmpty()).isTrue();
    assertThat(project.at("/resumeNotes/0/taskId").asString()).isEqualTo(seed.task().toString());
    assertThat(project.has("markdown")).isFalse();
    var tag =
        result(
            seed.token(),
            "get_week",
            """
        {"weekStart":"%s","tagId":"%s"}
        """
                .formatted(MONDAY, seed.otherTag()));
    assertThat(tag.path("focusedSeconds").asLong()).isEqualTo(420);
    assertThat(tag.path("tasksDone").isEmpty()).isTrue();
    assertThat(tag.path("waitingOn").size()).isEqualTo(1);
    assertThat(tag.at("/waitingOn/0/projectId").asString())
        .isEqualTo(seed.otherProject().toString());
    assertThat(tag.at("/resumeNotes/0/tagIds/0").asString()).isEqualTo(seed.otherTag().toString());
    var both =
        result(
            seed.token(),
            "get_week",
            """
        {"weekStart":"%s","tagId":"%s","projectId":"%s"}
        """
                .formatted(MONDAY, seed.otherTag(), seed.thesis()));
    assertThat(both.path("focusedSeconds").asLong()).isZero();
    assertThat(both.path("resumeNotes").isEmpty()).isTrue();
  }

  @Test
  void should_hideLinksAndForeignData_when_readingEachTool() throws Exception {
    Seed seed = seed();
    UUID stranger = user();
    UUID strangerProject = project(stranger, OTHER_NAME);
    UUID strangerTask = task(stranger, strangerProject, OTHER_NAME, "TODO");
    UUID strangerSession = addSession(stranger, atMonday().plusSeconds(1), false);
    segment(
        stranger,
        strangerSession,
        strangerTask,
        0,
        atMonday().plusSeconds(1),
        atMonday().plusSeconds(901));
    String theirToken = personal(stranger);
    assertThat(result(theirToken, "list_tasks", "{}").at("/tasks/0/title").asString())
        .isEqualTo(OTHER_NAME);
    tool(theirToken, "get_task", "{\"taskId\":\"" + seed.task() + "\"}")
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                    "$.result.isError")
                .value(true));
    tool(seed.token(), "get_task", "{\"taskId\":\"" + strangerTask + "\"}")
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                    "$.result.isError")
                .value(true));
    var today = result(seed.token(), "get_today", "{}");
    assertThat(today.path("timeZone").asString()).isEqualTo(ZONE.getId());
    assertThat(today.path("plannedTasks").size()).isEqualTo(1);
    assertThat(today.at("/plannedTasks/0/title").asString()).isEqualTo("Thesis");
    assertThat(today.path("followUpsDue").size()).isEqualTo(1);
    var week = result(seed.token(), "get_week", "{\"weekStart\":\"" + MONDAY + "\"}");
    assertThat(week.path("focusedSeconds").asLong()).isEqualTo(600);
    var sessions =
        result(
            seed.token(),
            "list_sessions",
            "{\"from\":\"" + MONDAY + "\",\"to\":\"" + MONDAY + "\"}");
    assertThat(sessions.path("sessions").size()).isEqualTo(2);
    var tasks = result(seed.token(), "list_tasks", "{\"status\":\"DONE\",\"query\":\"tHeSiS\"}");
    assertThat(tasks.at("/tasks/0/id").asString()).isEqualTo(seed.task().toString());
    assertThat(tasks.at("/tasks/0/focusedSeconds").asLong()).isEqualTo(180);
    assertThat(tasks.at("/tasks/0/lastFocusedAt").asString()).endsWith("+03:00");
    assertThat(tasks.at("/tasks/0/plannedForToday").asBoolean()).isTrue();
    assertThat(tasks.at("/tasks/0/notes").isMissingNode()).isTrue();
    var task = result(seed.token(), "get_task", "{\"taskId\":\"" + seed.task() + "\"}");
    assertThat(task.at("/task/notes").asString()).contains("Task note");
    assertThat(task.at("/task/checklist/0/text").asString()).isEqualTo("First item");
    assertThat(task.at("/sessions/1/focusedSeconds").asLong()).isEqualTo(180);
    var projects = result(seed.token(), "list_projects", "{}");
    assertThat(projects.path("projects").size()).isEqualTo(2);
    assertThat(projects.path("tags").size()).isEqualTo(2);
  }

  @Test
  void should_continueTheTaskList_when_aCursorIsReturned() throws Exception {
    UUID owner = user();
    UUID first = task(owner, null, "First", "TODO");
    UUID second = task(owner, null, "Second", "WAITING");
    task(owner, null, "Excluded", "INBOX");
    String bearer = personal(owner);
    var page = result(bearer, "list_tasks", "{\"limit\":1}");
    assertThat(page.at("/tasks/0/id").asString()).isEqualTo(first.toString());
    var next =
        result(
            bearer,
            "list_tasks",
            "{\"limit\":1,\"cursor\":\"" + page.path("nextCursor").asString() + "\"}");
    assertThat(next.at("/tasks/0/id").asString()).isEqualTo(second.toString());
    assertThat(next.path("nextCursor").isNull()).isTrue();
  }

  @Test
  void should_leaveAttendanceUnchanged_when_anAssistantReadsToday() throws Exception {
    UUID owner = user();
    UUID id = UuidV7.generate();
    Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
    Instant lastSeen = now.minusSeconds(300);
    jdbc.update(
        """
        INSERT INTO timer_states (user_id, status, phase, session_id, started_at, segment_started_at,
          ends_at, last_seen_at, long_break_every)
        VALUES (?, 'RUNNING', 'FOCUS', ?, ?, ?, ?, ?, 4)
        """,
        owner,
        id,
        Timestamp.from(lastSeen),
        Timestamp.from(lastSeen),
        Timestamp.from(now.plusSeconds(50)),
        Timestamp.from(lastSeen));
    String bearer = personal(owner);
    assertThat(result(bearer, "get_today", "{}").at("/timer/status").asString())
        .isEqualTo("RUNNING");
    assertThat(
            jdbc.queryForObject(
                    "SELECT last_seen_at FROM timer_states WHERE user_id = ?",
                    Timestamp.class,
                    owner)
                .toInstant())
        .isEqualTo(lastSeen);
    jdbc.update(
        "UPDATE timer_states SET ends_at = ? WHERE user_id = ?",
        Timestamp.from(now.minusSeconds(10)),
        owner);
    assertThat(result(bearer, "get_today", "{}").at("/timer/status").asString()).isEqualTo("IDLE");
    assertThat(
            jdbc.queryForObject(
                "SELECT outcome FROM focus_sessions WHERE user_id = ? AND id = ?",
                String.class,
                owner,
                id))
        .isEqualTo("AUTO_COMPLETED");
    assertThat(
            jdbc.queryForObject(
                    "SELECT attended_until FROM focus_sessions WHERE user_id = ? AND id = ?",
                    Timestamp.class,
                    owner,
                    id)
                .toInstant())
        .isEqualTo(lastSeen);
  }

  @Test
  void should_exposeEstimatesAndMilestonesWithoutLinksOrTaskTitles_when_callingMcpTools()
      throws Exception {
    UUID owner = user();
    UUID other = user();
    UUID thesis = project(owner, "Thesis");
    UUID archived = project(owner, "Old work");
    UUID foreignProject = project(other, "Foreign");
    jdbc.update("UPDATE projects SET archived = true WHERE id = ?", archived);
    LocalDate today = LocalDate.now(clock.withZone(ZONE));
    UUID openMs = UuidV7.generate();
    UUID doneMs = UuidV7.generate();
    UUID archivedMs = UuidV7.generate();
    jdbc.update(
        "INSERT INTO milestones (id, user_id, project_id, title, due_on, estimate_hours) VALUES (?, ?, ?, ?, ?, 10)",
        openMs,
        owner,
        thesis,
        "Chapter 3 " + CAPABILITY,
        today.plusDays(7));
    jdbc.update(
        "INSERT INTO milestones (id, user_id, project_id, title, due_on, estimate_hours, done_at) VALUES (?, ?, ?, ?, ?, 5, ?)",
        doneMs,
        owner,
        thesis,
        "Chapter 2",
        today.minusDays(5),
        Timestamp.from(atMonday()));
    jdbc.update(
        "INSERT INTO milestones (id, user_id, project_id, title, due_on) VALUES (?, ?, ?, ?, ?)",
        archivedMs,
        owner,
        archived,
        "Archived goal",
        today.plusDays(3));
    UUID doneTask = task(owner, thesis, "Secret task title", "DONE");
    jdbc.update(
        "UPDATE tasks SET estimate_minutes = 90, milestone_id = ? WHERE id = ?", openMs, doneTask);
    UUID openTask = task(owner, thesis, "Another secret task", "TODO");
    jdbc.update(
        "UPDATE tasks SET estimate_minutes = 60, milestone_id = ? WHERE id = ?", openMs, openTask);
    Instant start = atMonday();
    UUID sessionId = addSession(owner, start, false);
    segment(owner, sessionId, doneTask, 0, start, start.plusSeconds(3600));

    String token = personal(owner);

    // get_week tasksDone has estimateMinutes and focusedSeconds
    var week = result(token, "get_week", "{\"weekStart\":\"" + MONDAY + "\"}");
    assertThat(week.at("/tasksDone/0/estimateMinutes").asInt()).isEqualTo(90);
    assertThat(week.at("/tasksDone/0/focusedSeconds").asLong()).isEqualTo(3600);

    // list_tasks and get_task have estimateMinutes and milestoneId
    var listed = result(token, "list_tasks", "{\"status\":\"TODO\"}");
    assertThat(listed.at("/tasks/0/estimateMinutes").asInt()).isEqualTo(60);
    assertThat(listed.at("/tasks/0/milestoneId").asString()).isEqualTo(openMs.toString());
    var detail = result(token, "get_task", "{\"taskId\":\"" + openTask + "\"}");
    assertThat(detail.at("/task/estimateMinutes").asInt()).isEqualTo(60);
    assertThat(detail.at("/task/milestoneId").asString()).isEqualTo(openMs.toString());

    // list_milestones default: only open milestones of unarchived projects; no links or task titles
    var defaultMs = result(token, "list_milestones", "{}");
    assertThat(defaultMs.path("milestones").size()).isEqualTo(1);
    var first = defaultMs.at("/milestones/0");
    assertThat(first.path("id").asString()).isEqualTo(openMs.toString());
    assertThat(first.path("projectId").asString()).isEqualTo(thesis.toString());
    assertThat(first.path("title").asString()).isEqualTo("Chapter 3 [link omitted]");
    assertThat(first.path("basis").asString()).isEqualTo("MILESTONE");
    assertThat(first.path("partial").asBoolean()).isFalse();
    assertThat(first.path("focusedSeconds").asLong()).isEqualTo(3600);
    assertThat(first.path("linkedTasks").asInt()).isEqualTo(2);
    assertThat(first.path("openTasks").asInt()).isEqualTo(1);
    assertThat(defaultMs.toString()).doesNotContain("Secret task title", "Another secret task");

    // state=all includes done milestones; projectId includes archived project
    var allMs = result(token, "list_milestones", "{\"state\":\"all\"}");
    assertThat(allMs.path("milestones").size()).isEqualTo(2);
    var archivedRes = result(token, "list_milestones", "{\"projectId\":\"" + archived + "\"}");
    assertThat(archivedRes.path("milestones").size()).isEqualTo(1);
    assertThat(archivedRes.at("/milestones/0/id").asString()).isEqualTo(archivedMs.toString());

    // Foreign projectId and invalid state return tool errors
    tool(token, "list_milestones", "{\"projectId\":\"" + foreignProject + "\"}")
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                    "$.result.isError")
                .value(true));
    tool(token, "list_milestones", "{\"state\":\"done\"}")
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                    "$.result.isError")
                .value(true));
  }

  @Test
  void should_returnACompactToolError_when_aResultExceedsTheCap() throws Exception {
    UUID owner = user();
    UUID task = task(owner, null, "Large task", "TODO");
    jdbc.update("UPDATE tasks SET notes = ? WHERE id = ?", "é".repeat(150_000), task);
    var response =
        tool(personal(owner), "get_task", "{\"taskId\":\"" + task + "\"}")
            .andExpect(status().isOk())
            .andReturn()
            .getResponse();
    assertThat(response.getContentAsByteArray().length).isLessThan(256 * 1024);
    assertThat(json.readTree(response.getContentAsByteArray()).at("/result/isError").asBoolean())
        .isTrue();
  }

  private JsonNode result(String token, String name, String args) throws Exception {
    var response = tool(token, name, args).andExpect(status().isOk()).andReturn().getResponse();
    String raw = response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    assertThat(raw)
        .doesNotContain(CAPABILITY, "signature=do-not-share", "\"link\"", "\"returnLink\"");
    if (!name.equals("list_tasks") || !args.equals("{}")) {
      assertThat(raw).doesNotContain(OTHER_NAME);
    }
    var envelope = json.readTree(raw);
    assertThat(envelope.at("/result/isError").asBoolean()).as(raw).isFalse();
    var structured = envelope.at("/result/structuredContent");
    assertThat(structured.isObject()).as(raw).isTrue();
    assertThat(json.readTree(envelope.at("/result/content/0/text").asString()))
        .isEqualTo(structured);
    return structured;
  }

  private Seed seed() throws Exception {
    UUID owner = user();
    UUID thesis = project(owner, "Thesis project");
    UUID other = project(owner, "Work");
    UUID task = task(owner, thesis, "Thesis", "DONE");
    UUID waiting = task(owner, other, "Waiting task", "WAITING");
    LocalDate today = LocalDate.now(clock.withZone(ZONE));
    jdbc.update(
        """
        UPDATE tasks SET notes = ?, resume_note = ?, link = ?, return_link = ?, next_step = 'Write the next section',
          checklist = CAST(? AS jsonb) WHERE id = ?
        """,
        "Task note " + CAPABILITY,
        "Continue [draft](" + CAPABILITY + ")",
        CAPABILITY,
        CAPABILITY,
        "[{\"id\":\"" + UUID.randomUUID() + "\",\"text\":\"First item\",\"done\":true}]",
        task);
    jdbc.update(
        "UPDATE tasks SET waiting_on = 'Review', follow_up_on = ?, resume_note = 'Call on Friday' WHERE id = ?",
        today,
        waiting);
    jdbc.update(
        "INSERT INTO day_plan_items (id, user_id, date, task_id, position) VALUES (?, ?, ?, ?, 0)",
        UuidV7.generate(),
        owner,
        today,
        task);
    UUID firstTag = tag(owner, task, "Writing");
    UUID secondTag = tag(owner, waiting, "Reading");
    Instant start = atMonday();
    UUID switched = addSession(owner, start, false);
    segment(owner, switched, task, 0, start, start.plusSeconds(180));
    segment(owner, switched, waiting, 1, start.plusSeconds(180), start.plusSeconds(600));
    UUID overlap = addSession(owner, start.plusSeconds(30), true);
    segment(owner, overlap, task, 0, start.plusSeconds(30), start.plusSeconds(90));
    return new Seed(personal(owner), thesis, other, task, firstTag, secondTag, switched, overlap);
  }

  private static Instant atMonday() {
    return MONDAY.atTime(11, 0).atZone(ZONE).toInstant();
  }

  private UUID project(UUID owner, String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO projects (id, user_id, name, color) VALUES (?, ?, ?, '#3D3A8C')",
        id,
        owner,
        name);
    return id;
  }

  private UUID task(UUID owner, UUID project, String title, String status) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO tasks (id, user_id, project_id, title, status, completed_at) VALUES (?, ?, ?, ?, ?, ?)",
        id,
        owner,
        project,
        title,
        status,
        status.equals("DONE") ? Timestamp.from(atMonday()) : null);
    return id;
  }

  private UUID tag(UUID owner, UUID task, String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO tags (id, user_id, name, color) VALUES (?, ?, ?, '#3D3A8C')", id, owner, name);
    jdbc.update("INSERT INTO task_tags (task_id, tag_id) VALUES (?, ?)", task, id);
    return id;
  }

  private UUID addSession(UUID owner, Instant start, boolean overlaps) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO focus_sessions (id, user_id, started_at, ended_at, outcome, source, "overlaps", resume_note, return_link)
        VALUES (?, ?, ?, ?, 'COMPLETED', 'MANUAL', ?, ?, ?)
        """,
        id,
        owner,
        Timestamp.from(start),
        Timestamp.from(start.plusSeconds(1000)),
        overlaps,
        "Session note " + CAPABILITY,
        CAPABILITY);
    return id;
  }

  private void segment(
      UUID owner, UUID session, UUID task, int position, Instant start, Instant end) {
    jdbc.update(
        """
        INSERT INTO session_segments (user_id, session_id, task_id, position, started_at, ended_at)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        owner,
        session,
        task,
        position,
        Timestamp.from(start),
        Timestamp.from(end));
  }

  private record Seed(
      String token,
      UUID thesis,
      UUID otherProject,
      UUID task,
      UUID tag,
      UUID otherTag,
      UUID switched,
      UUID overlap) {}
}
