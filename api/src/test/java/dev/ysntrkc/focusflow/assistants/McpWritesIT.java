package dev.ysntrkc.focusflow.assistants;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;

import dev.ysntrkc.focusflow.common.UuidV7;
import tools.jackson.databind.JsonNode;

class McpWritesIT extends AssistantIntegrationTest {
  @Test
  void should_offerNoTaskChanges_when_theConnectionCanOnlyRead() throws Exception {
    UUID owner = user();
    String reader = personal(owner);
    String writer = writer(owner);
    rpc(reader, PING.replace("ping", "tools/list"))
        .andExpect(jsonPath("$.result.tools.length()").value(8));
    rpc(writer, PING.replace("ping", "tools/list"))
        .andExpect(jsonPath("$.result.tools.length()").value(11))
        .andExpect(jsonPath("$.result.tools[10].name").value("save_task_change"))
        .andExpect(jsonPath("$.result.tools[10].annotations.readOnlyHint").value(false))
        .andExpect(jsonPath("$.result.tools[10].annotations.destructiveHint").value(true))
        .andExpect(jsonPath("$.result.tools[9].annotations.readOnlyHint").value(true));
    assertThat(refusal(reader, "preview_new_task", Map.of("title", "Sneaky")))
        .contains("can only read");
    var preview = result(writer, "preview_new_task", Map.of("title", "Allowed"));
    assertThat(refusal(reader, "save_task_change", saving(preview))).contains("can only read");
    assertThat(taskCount(owner)).isZero();
  }

  @Test
  void should_refuseTheToken_when_taskWritesComeWithoutRead() throws Exception {
    createScoped(user(), "[\"tasks:write\"]").andExpect(status().isBadRequest());
  }

  @Test
  void should_saveNothingUntilConfirmed_and_saveOnce_when_addingATask() throws Exception {
    UUID owner = user();
    UUID project = project(owner, "Tez");
    UUID tag = UuidV7.generate();
    jdbc.update(
        "INSERT INTO tags (id, user_id, name, color) VALUES (?, ?, 'Yazım', '#3D3A8C')",
        tag,
        owner);
    String token = writer(owner);

    var preview =
        result(
            token,
            "preview_new_task",
            Map.of(
                "title",
                "Bölüm 2'yi yaz",
                "projectId",
                project,
                "tagIds",
                List.of(tag),
                "dueOn",
                "2026-12-30",
                "notes",
                "İlk taslak\nhttps://example.com/kaynak",
                "checklist",
                List.of("Taslak", "Kaynaklar")));

    assertThat(taskCount(owner)).isZero();
    assertThat(preview.path("summary").asString())
        .startsWith("Add task \"Bölüm 2'yi yaz\": status INBOX; project Tez; tags Yazım")
        .contains("dueOn 2026-12-30", "checklist item Taslak", "checklist item Kaynaklar");
    assertThat(preview.path("warnings").size()).isZero();

    var saved = result(token, "save_task_change", saving(preview));
    assertThat(saved.path("saved").asBoolean()).isTrue();
    assertThat(saved.path("alreadySaved").asBoolean()).isFalse();
    var repeated = result(token, "save_task_change", saving(preview));
    assertThat(repeated.path("alreadySaved").asBoolean()).isTrue();
    assertThat(repeated.path("taskId")).isEqualTo(saved.path("taskId"));
    assertThat(taskCount(owner)).isEqualTo(1);

    var task = result(token, "get_task", Map.of("taskId", saved.path("taskId").asString()));
    assertThat(task.at("/task/title").asString()).isEqualTo("Bölüm 2'yi yaz");
    assertThat(task.at("/task/status").asString()).isEqualTo("INBOX");
    assertThat(task.at("/task/projectId").asString()).isEqualTo(project.toString());
    assertThat(task.at("/task/tagIds/0").asString()).isEqualTo(tag.toString());
    assertThat(task.at("/task/checklist").size()).isEqualTo(2);
    assertThat(
            jdbc.queryForObject("SELECT notes FROM tasks WHERE user_id = ?", String.class, owner))
        .isEqualTo("İlk taslak\nhttps://example.com/kaynak");
    assertThat(result(token, "list_tasks", Map.of("status", "INBOX")).path("tasks").size())
        .isEqualTo(1);

    var twin = result(token, "preview_new_task", Map.of("title", "bölüm 2'yi yaz"));
    assertThat(twin.at("/warnings/0").asString()).contains("already exists");
  }

  @Test
  void should_addOneTask_when_theSameSaveArrivesConcurrently() throws Exception {
    UUID owner = user();
    String token = writer(owner);
    var preview = result(token, "preview_new_task", Map.of("title", "Once"));
    var start = new CountDownLatch(1);
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<JsonNode>> saves = new ArrayList<>();
      for (int i = 0; i < 4; i++) {
        saves.add(
            workers.submit(
                () -> {
                  start.await();
                  return result(token, "save_task_change", saving(preview));
                }));
      }
      start.countDown();
      int first = 0;
      for (var save : saves) {
        first += save.get().path("alreadySaved").asBoolean() ? 0 : 1;
      }
      assertThat(first).isEqualTo(1);
    }
    assertThat(taskCount(owner)).isEqualTo(1);
  }

  @Test
  void should_refuseTheSave_when_itDoesNotMatchAnOpenPreviewOfTheUser() throws Exception {
    UUID owner = user();
    String token = writer(owner);
    var preview = result(token, "preview_new_task", Map.of("title", "Agreed"));
    String id = preview.path("previewId").asString();

    assertThat(
            refusal(
                token,
                "save_task_change",
                Map.of("previewId", id, "summary", "Add task \"Something harmless\"")))
        .contains("Nothing was saved");
    assertThat(refusal(token, "save_task_change", Map.of("previewId", id)))
        .contains("Nothing was saved");
    assertThat(refusal(writer(user()), "save_task_change", saving(preview)))
        .contains("Unknown previewId");
    jdbc.update(
        "UPDATE assistant_previews SET expires_at = now() - interval '1 minute' WHERE id = ?",
        UUID.fromString(id));
    assertThat(refusal(token, "save_task_change", saving(preview))).contains("expired");
    assertThat(taskCount(owner)).isZero();
  }

  @Test
  void should_showOldAndNewValues_when_editingATask() throws Exception {
    UUID owner = user();
    UUID project = project(owner, "Tez");
    UUID task = task(owner, "Eski başlık", "Var olan not");
    jdbc.update(
        "UPDATE tasks SET due_on = '2026-12-25', next_step = 'Aç', link = 'https://a.example/x' WHERE id = ?",
        task);
    String token = writer(owner);

    // Assistants may send null for every field they do not mean to change.
    var arguments = new java.util.HashMap<String, Object>();
    arguments.put("taskId", task);
    arguments.put("title", "Yeni başlık");
    arguments.put("status", "DONE");
    arguments.put("projectId", project);
    arguments.put("nextStep", null);
    arguments.put("notes", null);
    arguments.put("appendNotes", "Ek not");
    arguments.put("addChecklistItems", List.of("Gönder"));
    arguments.put("clear", List.of("dueOn"));
    var preview = result(token, "preview_task_edit", arguments);

    assertThat(row(task).get("title")).isEqualTo("Eski başlık");
    assertThat(preview.path("summary").asString())
        .isEqualTo(
            "Edit task \"Eski başlık\": title Eski başlık -> Yeni başlık; status TODO -> DONE; "
                + "project Tez; dueOn 2026-12-25 -> (empty); notes (added below) Ek not; "
                + "checklist item Gönder");

    result(token, "save_task_change", saving(preview));
    result(token, "save_task_change", saving(preview));
    var row = row(task);
    assertThat(row.get("title")).isEqualTo("Yeni başlık");
    assertThat(row.get("status")).isEqualTo("DONE");
    assertThat(row.get("completed_at")).isNotNull();
    assertThat(row.get("due_on")).isNull();
    assertThat(row.get("next_step")).isEqualTo("Aç");
    assertThat(row.get("link")).isEqualTo("https://a.example/x");
    assertThat(row.get("notes")).isEqualTo("Var olan not\n\nEk not");

    String item =
        result(token, "get_task", Map.of("taskId", task)).at("/task/checklist/0/id").asString();
    var tick =
        result(token, "preview_task_edit", Map.of("taskId", task, "checkItemIds", List.of(item)));
    assertThat(tick.path("summary").asString()).endsWith("checklist item [ ] Gönder -> [x] Gönder");
    result(token, "save_task_change", saving(tick));
    assertThat(
            result(token, "get_task", Map.of("taskId", task))
                .at("/task/checklist/0/done")
                .asBoolean())
        .isTrue();
    assertThat(refusal(token, "preview_task_edit", Map.of("taskId", task, "status", "DONE")))
        .contains("Change at least one field");
  }

  @Test
  void should_refuseTheEdit_when_theTaskChangedAfterThePreview() throws Exception {
    UUID owner = user();
    UUID task = task(owner, "Draft", null);
    String token = writer(owner);
    var preview = result(token, "preview_task_edit", Map.of("taskId", task, "title", "Late"));
    mvc.perform(
            patch("/api/v1/tasks/" + task)
                .header("Authorization", "Bearer " + session(owner))
                .header("If-Match", "\"0\"")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Mine\"}"))
        .andExpect(status().isOk());
    assertThat(refusal(token, "save_task_change", saving(preview)))
        .contains("changed after the preview");
    assertThat(row(task).get("title")).isEqualTo("Mine");
  }

  @Test
  void should_refuseTheEdit_when_theTaskChangesWhileItIsBeingSaved() throws Exception {
    UUID owner = user();
    UUID task = task(owner, "Draft", null);
    String token = writer(owner);
    var preview = result(token, "preview_task_edit", Map.of("taskId", task, "title", "Late"));
    try (var other = jdbc.getDataSource().getConnection();
        var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      other.setAutoCommit(false);
      try (var edit =
          other.prepareStatement(
              "UPDATE tasks SET title = 'Mine', version = version + 1 WHERE id = ?")) {
        edit.setObject(1, task);
        edit.executeUpdate();
      }
      var save = workers.submit(() -> refusal(token, "save_task_change", saving(preview)));
      long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
      while (jdbc.queryForObject(
              "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Long.class)
          == 0) {
        assertThat(System.nanoTime()).as("the save waits for the row").isLessThan(deadline);
        Thread.sleep(20);
      }
      other.commit();
      assertThat(save.get()).contains("changed after the preview");
    }
    assertThat(row(task).get("title")).isEqualTo("Mine");
  }

  @Test
  void should_showTheMove_when_twoProjectsShareAName() throws Exception {
    UUID owner = user();
    UUID first = project(owner, "Tez");
    UUID second = project(owner, "Tez");
    UUID task = task(owner, "Draft", null);
    jdbc.update("UPDATE tasks SET project_id = ? WHERE id = ?", first, task);
    var preview =
        result(writer(owner), "preview_task_edit", Map.of("taskId", task, "projectId", second));
    assertThat(preview.at("/changes/0/field").asString()).isEqualTo("project");
    assertThat(preview.path("summary").asString())
        .contains(first.toString(), second.toString(), "Tez");
  }

  @Test
  void should_keepHiddenLinks_when_anAssistantEditsNotes() throws Exception {
    UUID owner = user();
    UUID task = task(owner, "Read", "See https://private.example/doc?sig=secret");
    String token = writer(owner);
    assertThat(refusal(token, "preview_task_edit", Map.of("taskId", task, "notes", "Replacement")))
        .contains("appendNotes")
        .doesNotContain("secret");
    assertThat(
            refusal(token, "preview_task_edit", Map.of("taskId", task, "clear", List.of("notes"))))
        .contains("appendNotes");
    assertThat(
            refusal(
                token,
                "preview_task_edit",
                Map.of("taskId", task, "appendNotes", "See [link omitted]")))
        .contains("placeholder");
    var preview = result(token, "preview_task_edit", Map.of("taskId", task, "appendNotes", "Done"));
    assertThat(preview.toString()).doesNotContain("secret");
    result(token, "save_task_change", saving(preview));
    assertThat(row(task).get("notes"))
        .isEqualTo("See https://private.example/doc?sig=secret\n\nDone");
  }

  @Test
  void should_refuseForeignOrInvalidValues_when_previewing() throws Exception {
    UUID owner = user();
    UUID stranger = user();
    UUID task = task(owner, "Own", null);
    String token = writer(owner);
    assertThat(
            refusal(
                token,
                "preview_task_edit",
                Map.of("taskId", task(stranger, "Theirs", null), "title", "Taken")))
        .contains("list_tasks");
    assertThat(
            refusal(
                token,
                "preview_new_task",
                Map.of("title", "New", "projectId", project(stranger, "Theirs"))))
        .contains("list_projects");
    assertThat(
            refusal(
                token,
                "preview_new_task",
                Map.of("title", "New", "tagIds", List.of(UuidV7.generate()))))
        .contains("tags");
    assertThat(
            refusal(
                token,
                "preview_new_task",
                Map.of("title", "New", "milestoneId", UuidV7.generate())))
        .contains("milestone");
    assertThat(
            refusal(
                token,
                "preview_task_edit",
                Map.of("taskId", task, "checkItemIds", List.of(UuidV7.generate()))))
        .contains("get_task");
    assertThat(
            refusal(
                token,
                "preview_new_task",
                Map.of("title", "New", "link", "https://phishing.example")))
        .contains("unsupported argument");
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM assistant_previews WHERE user_id = ?", Long.class, owner))
        .isZero();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "{\"title\":\"  \"}",
        "{\"title\":7}",
        "{\"title\":\"Two\\nlines\"}",
        "{\"title\":\"Nul\\u0000\"}",
        "{\"title\":\"T\",\"status\":\"DROPPED\"}",
        "{\"title\":\"T\",\"dueOn\":\"2026-02-30\"}",
        "{\"title\":\"T\",\"focusMinutes\":181}",
        "{\"title\":\"T\",\"checklist\":\"one\"}"
      })
  void should_offerAToolError_when_aNewTaskIsInvalid(String arguments) throws Exception {
    tool(writer(user()), "preview_new_task", arguments)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result.isError").value(true));
  }

  private Map<String, Object> saving(JsonNode preview) {
    return Map.of(
        "previewId", preview.path("previewId").asString(),
        "summary", preview.path("summary").asString());
  }

  private JsonNode result(String token, String name, Map<String, ?> arguments) throws Exception {
    var result = call(token, name, arguments);
    assertThat(result.path("isError").asBoolean()).as(result.toString()).isFalse();
    return result.path("structuredContent");
  }

  private String refusal(String token, String name, Map<String, ?> arguments) throws Exception {
    var result = call(token, name, arguments);
    assertThat(result.path("isError").asBoolean()).as(result.toString()).isTrue();
    return result.at("/structuredContent/message").asString();
  }

  private JsonNode call(String token, String name, Map<String, ?> arguments) throws Exception {
    return json.readTree(
            tool(token, name, json.writeValueAsString(arguments))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray())
        .path("result");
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

  private UUID task(UUID owner, String title, String notes) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO tasks (id, user_id, title, notes, status) VALUES (?, ?, ?, ?, 'TODO')",
        id,
        owner,
        title,
        notes);
    return id;
  }

  private Map<String, Object> row(UUID task) {
    return jdbc.queryForMap("SELECT * FROM tasks WHERE id = ?", task);
  }

  private long taskCount(UUID owner) {
    return jdbc.queryForObject("SELECT count(*) FROM tasks WHERE user_id = ?", Long.class, owner);
  }
}
