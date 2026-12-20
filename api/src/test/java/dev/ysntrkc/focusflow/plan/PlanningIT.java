package dev.ysntrkc.focusflow.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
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

class PlanningIT extends AbstractIntegrationTest {
  private static final String PROJECTS = "/api/v1/projects";
  private static final String TASKS = "/api/v1/tasks";
  private static final String TODAY = "/api/v1/day-plans/2026-12-15";
  private static final String SETTINGS = "/api/v1/settings";

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwt;
  @Autowired private ObjectMapper mapper;
  private String owner;
  private UUID ownerId;
  private String other;

  @BeforeEach
  void createUsers() {
    ownerId = UuidV7.generate();
    owner = createUser(ownerId);
    other = createUser(UuidV7.generate());
  }

  @Test
  void should_enforceProjectOwnershipAndVersions_when_aTaskReferencesAProject() throws Exception {
    // Given
    UUID project = UuidV7.generate();
    String path = PROJECTS + "/" + project;
    as(owner, post(PROJECTS), Map.of("id", project, "name", "Thesis", "color", "#3366AA"))
        .andExpect(status().isCreated());
    UUID task = UuidV7.generate();
    var request = Map.of("id", task, "title", "Draft", "projectId", project);
    as(other, post(TASKS), request).andExpect(status().isNotFound());
    as(owner, post(TASKS), request)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("INBOX"))
        .andExpect(jsonPath("$.version").value(0));

    // When / Then
    as(other, delete(path).header("If-Match", 0)).andExpect(status().isNotFound());
    as(owner, delete(path).header("If-Match", 0)).andExpect(status().isUnprocessableContent());
    as(owner, patch(path).header("If-Match", "\"0\""), Map.of("archived", true))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(1));
    as(owner, get(PROJECTS)).andExpect(jsonPath("$[0].archived").value(true));
    as(owner, delete(path).header("If-Match", 0))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(1));
    patchTask(task, 0, "{\"projectId\": null}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projectId").isEmpty());
    as(owner, delete(path).header("If-Match", 1)).andExpect(status().isNoContent());
    as(owner, get(PROJECTS)).andExpect(jsonPath("$").isEmpty());
  }

  @Test
  void should_filterAndClearCompletion_when_aDoneTaskReopens() throws Exception {
    // Given
    UUID task = createTask("Draft");
    var completed =
        patchTask(task, 0, "{\"status\":\"DONE\",\"notes\":\"Draft text\"}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.completedAt").isString());
    String stamp =
        mapper
            .readTree(completed.andReturn().getResponse().getContentAsByteArray())
            .path("completedAt")
            .asString();

    // When / Then
    as(owner, get(TASKS)).andExpect(jsonPath("$").isEmpty());
    as(
            owner,
            get(TASKS)
                .param("status", "DONE")
                .param("since", Instant.parse(stamp).minusSeconds(1).toString()))
        .andExpect(jsonPath("$[0].id").value(task.toString()));
    as(
            owner,
            get(TASKS)
                .param("status", "DONE")
                .param("since", Instant.parse(stamp).plusSeconds(1).toString()))
        .andExpect(jsonPath("$").isEmpty());
    patchTask(task, 0, "{\"status\":\"TODO\"}").andExpect(status().isConflict());
    patchTask(task, 1, "{\"status\":\"TODO\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.completedAt").isEmpty())
        .andExpect(jsonPath("$.notes").value("Draft text"));
  }

  @Test
  void should_preserveOrderingAndHideDeletedTasks_when_readingAReplacedDayPlan() throws Exception {
    // Given
    UUID first = createTask("Draft");
    UUID second = createTask("Review");
    as(owner, get(TODAY)).andExpect(jsonPath("$.taskIds").isEmpty());
    as(owner, put(TODAY), Map.of("taskIds", List.of(first, second))).andExpect(status().isOk());

    // When / Then
    as(owner, put(TODAY), Map.of("taskIds", List.of(second, first))).andExpect(status().isOk());
    as(owner, get(TODAY))
        .andExpect(jsonPath("$.taskIds[0]").value(second.toString()))
        .andExpect(jsonPath("$.taskIds[1]").value(first.toString()));
    as(other, get(TODAY)).andExpect(jsonPath("$.taskIds").isEmpty());
    as(owner, put(TODAY), Map.of("taskIds", List.of(second, second)))
        .andExpect(status().isUnprocessableContent());
    as(owner, delete(TASKS + "/" + second).header("If-Match", 0)).andExpect(status().isNoContent());
    as(owner, get(TODAY))
        .andExpect(jsonPath("$.taskIds[0]").value(first.toString()))
        .andExpect(jsonPath("$.taskIds.length()").value(1));
    as(owner, put(TODAY), Map.of("taskIds", List.of())).andExpect(status().isOk());
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM day_plan_items WHERE user_id = ? AND deleted_at IS NOT NULL",
                Long.class,
                ownerId))
        .isEqualTo(2);
  }

  @Test
  void should_createSettingsLazily_when_readingAndReplacingThem() throws Exception {
    // Given
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM user_settings WHERE user_id = ?", Long.class, ownerId))
        .isZero();

    // When / Then
    as(owner, get(SETTINGS))
        .andExpect(jsonPath("$.focusMinutes").value(25))
        .andExpect(jsonPath("$.shortBreakMinutes").value(5))
        .andExpect(jsonPath("$.longBreakMinutes").value(15))
        .andExpect(jsonPath("$.longBreakEvery").value(4))
        .andExpect(jsonPath("$.weeklyGoalHours").value(10))
        .andExpect(jsonPath("$.timeZone").value("Europe/Istanbul"));
    var changes =
        Map.of(
            "focusMinutes",
            50,
            "shortBreakMinutes",
            8,
            "longBreakMinutes",
            20,
            "longBreakEvery",
            3,
            "weeklyGoalHours",
            12,
            "timeZone",
            "Europe/Berlin");
    as(owner, put(SETTINGS), changes).andExpect(status().isOk());
    as(owner, get(SETTINGS))
        .andExpect(jsonPath("$.focusMinutes").value(50))
        .andExpect(jsonPath("$.timeZone").value("Europe/Berlin"));
    as(other, get(SETTINGS)).andExpect(jsonPath("$.focusMinutes").value(25));
  }

  private String createUser(UUID id) {
    String email = id + "@example.com";
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?, 'unused', 'Tester')",
        id,
        email);
    return jwt.issueAccessToken(id, email, Role.USER, UUID.randomUUID());
  }

  private UUID createTask(String title) throws Exception {
    UUID id = UuidV7.generate();
    as(owner, post(TASKS), Map.of("id", id, "title", title)).andExpect(status().isCreated());
    return id;
  }

  private ResultActions patchTask(UUID id, int version, String json) throws Exception {
    return as(
        owner,
        patch(TASKS + "/" + id)
            .header("If-Match", version)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json));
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
}
