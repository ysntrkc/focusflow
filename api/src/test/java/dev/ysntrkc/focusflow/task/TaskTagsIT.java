package dev.ysntrkc.focusflow.task;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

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

class TaskTagsIT extends AbstractIntegrationTest {
  private static final String TASKS = "/api/v1/tasks";
  private static final String TAGS = "/api/v1/tags";
  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper mapper;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwt;
  private String owner;
  private String other;

  @BeforeEach
  void createUsers() {
    owner = createUser();
    other = createUser();
  }

  @Test
  void should_enforceTagOwnershipAndUniqueness_when_mutatingTags() throws Exception {
    UUID tag = UuidV7.generate();
    UUID second = UuidV7.generate();
    createTag(owner, tag, "Yazım").andExpect(status().isCreated());
    createTag(owner, second, "Kod").andExpect(status().isCreated());
    createTag(other, UuidV7.generate(), "Yazım").andExpect(status().isCreated());
    createTag(owner, UuidV7.generate(), "Yazım").andExpect(status().isConflict());

    mvc.perform(get(TAGS).header("Authorization", other))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value(org.hamcrest.Matchers.not(tag.toString())));
    var path = TAGS + "/" + tag;
    var renamed = Map.of("name", "İdari", "color", "#5B5E72");
    body(patch(path).header("If-Match", "0"), other, renamed).andExpect(status().isNotFound());
    body(patch(path).header("If-Match", "0"), owner, Map.of("name", "Kod"))
        .andExpect(status().isConflict());
    body(patch(path).header("If-Match", "0"), owner, renamed)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("İdari"))
        .andExpect(jsonPath("$.color").value("#5B5E72"))
        .andExpect(jsonPath("$.version").value(1));
    mvc.perform(delete(path).header("Authorization", other).header("If-Match", "1"))
        .andExpect(status().isNotFound());
    mvc.perform(delete(path).header("Authorization", owner).header("If-Match", "0"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(1));
    mvc.perform(delete(path).header("Authorization", owner).header("If-Match", "1"))
        .andExpect(status().isNoContent());

    createTag(owner, UuidV7.generate(), "İdari").andExpect(status().isCreated());
    mvc.perform(get(TAGS).header("Authorization", owner))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[*].name", containsInAnyOrder("Kod", "İdari")));
  }

  @Test
  void should_roundTripAndReplaceTaskFields_when_checklistAndTagsChange() throws Exception {
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    UUID foreign = UuidV7.generate();
    createTag(owner, first, "Yazım").andExpect(status().isCreated());
    createTag(owner, second, "Kod").andExpect(status().isCreated());
    createTag(other, foreign, "Deney").andExpect(status().isCreated());
    var task = UuidV7.generate();
    var checklistId = UUID.randomUUID();
    var checklist = List.of(Map.of("id", checklistId, "text", "Read", "done", false));
    var request =
        Map.of(
            "id",
            task,
            "title",
            "Draft",
            "status",
            "WAITING",
            "waitingOn",
            "Feedback",
            "followUpOn",
            "2026-12-21",
            "checklist",
            checklist,
            "tagIds",
            List.of(first, second));

    body(post(TASKS), owner, request)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.checklist[0].id").value(checklistId.toString()))
        .andExpect(jsonPath("$.tagIds", containsInAnyOrder(first.toString(), second.toString())));
    mvc.perform(get(TASKS).header("Authorization", owner))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].status").value("WAITING"))
        .andExpect(jsonPath("$[0].waitingOn").value("Feedback"))
        .andExpect(jsonPath("$[0].followUpOn").value("2026-12-21"))
        .andExpect(jsonPath("$[0].checklist[0].text").value("Read"))
        .andExpect(jsonPath("$[0].checklist[0].done").value(false));

    var path = TASKS + "/" + task;
    for (UUID invalid : List.of(foreign, UuidV7.generate())) {
      body(
              post(TASKS),
              owner,
              Map.of("id", UuidV7.generate(), "title", "Draft", "tagIds", List.of(invalid)))
          .andExpect(status().isUnprocessableContent());
      body(patch(path).header("If-Match", "0"), owner, Map.of("tagIds", List.of(invalid)))
          .andExpect(status().isUnprocessableContent());
    }
    body(patch(path).header("If-Match", "0"), other, Map.of("tagIds", List.of(first)))
        .andExpect(status().isNotFound());
    body(patch(path).header("If-Match", "0"), owner, Map.of("waitingOn", "a".repeat(201)))
        .andExpect(status().isBadRequest());
    var replaced =
        Map.of(
            "checklist",
            List.of(Map.of("id", UUID.randomUUID(), "text", "Write", "done", true)),
            "tagIds",
            List.of(second));
    body(patch(path).header("If-Match", "0"), owner, replaced)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.tagIds.length()").value(1))
        .andExpect(jsonPath("$.tagIds[0]").value(second.toString()))
        .andExpect(jsonPath("$.checklist.length()").value(1))
        .andExpect(jsonPath("$.checklist[0].text").value("Write"))
        .andExpect(jsonPath("$.checklist[0].done").value(true));

    mvc.perform(delete(TAGS + "/" + second).header("Authorization", owner).header("If-Match", "0"))
        .andExpect(status().isNoContent());
    body(patch(path).header("If-Match", "1"), owner, Map.of("checklist", List.of()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(2));
    var cleared =
        patch(path)
            .header("Authorization", owner)
            .header("If-Match", "2")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                """
            {"waitingOn": null, "followUpOn": null, "checklist": []}
            """);
    mvc.perform(cleared)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.waitingOn").isEmpty())
        .andExpect(jsonPath("$.followUpOn").isEmpty())
        .andExpect(jsonPath("$.tagIds").isEmpty())
        .andExpect(jsonPath("$.checklist").isEmpty());
  }

  private ResultActions createTag(String token, UUID id, String name) throws Exception {
    return body(post(TAGS), token, Map.of("id", id, "name", name, "color", "#3D3A8C"));
  }

  private ResultActions body(MockHttpServletRequestBuilder request, String token, Object payload)
      throws Exception {
    return mvc.perform(
        request
            .header("Authorization", token)
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsBytes(payload)));
  }

  private String createUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?, 'unused', 'Task owner')",
        id,
        id + "@example.com");
    return "Bearer " + jwt.issueAccessToken(id, id + "@example.com", Role.USER, UuidV7.generate());
  }
}
