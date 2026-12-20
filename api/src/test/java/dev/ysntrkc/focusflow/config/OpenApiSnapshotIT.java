package dev.ysntrkc.focusflow.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.AbstractIntegrationTest;
import tools.jackson.databind.ObjectMapper;

class OpenApiSnapshotIT extends AbstractIntegrationTest {
  private static final Path SNAPSHOT = Path.of("..", "docs", "openapi.json");

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper mapper;

  @Test
  void should_allowNullTaskId_when_describingTimerCommands() throws Exception {
    var response =
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
    var taskId =
        mapper
            .readTree(response.getContentAsByteArray())
            .at("/components/schemas/TimerCommand/properties/taskId");

    assertThat(
            StreamSupport.stream(taskId.path("type").spliterator(), false)
                .map(type -> type.asString()))
        .containsExactlyInAnyOrder("string", "null");
    assertThat(taskId.path("format").asString()).isEqualTo("uuid");
  }

  @Test
  void should_allowNullArrays_when_describingTaskWrites() throws Exception {
    var response =
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
    var schemas = mapper.readTree(response.getContentAsByteArray()).at("/components/schemas");

    for (String request : new String[] {"CreateTaskRequest", "UpdateTaskRequest"}) {
      var properties = schemas.path(request).path("properties");
      for (String field : new String[] {"checklist", "tagIds"}) {
        assertThat(
                StreamSupport.stream(properties.path(field).path("type").spliterator(), false)
                    .map(type -> type.asString()))
            .as("%s.%s type", request, field)
            .containsExactlyInAnyOrder("array", "null");
      }
      assertThat(properties.at("/checklist/items/$ref").asString())
          .isEqualTo("#/components/schemas/ChecklistItem");
      assertThat(properties.at("/checklist/maxItems").asInt()).isEqualTo(50);
      assertThat(properties.at("/tagIds/items/format").asString()).isEqualTo("uuid");
      assertThat(properties.at("/tagIds/uniqueItems").asBoolean()).isTrue();
    }
  }

  @Test
  void should_publishOnlyAssistantManagement_when_describingTheApplicationApi() throws Exception {
    var response =
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
    var paths = mapper.readTree(response.getContentAsByteArray()).path("paths");
    for (String path :
        new String[] {
          "/api/v1/api-tokens",
          "/api/v1/api-tokens/{id}",
          "/api/v1/oauth/requests/{id}",
          "/api/v1/oauth/requests/{id}/approve",
          "/api/v1/oauth/requests/{id}/deny",
          "/api/v1/oauth/grants",
          "/api/v1/oauth/grants/{id}"
        }) {
      assertThat(paths.has(path)).as(path).isTrue();
    }
    for (String path :
        new String[] {
          "/mcp",
          "/api/v1/oauth/authorize",
          "/api/v1/oauth/token",
          "/.well-known/oauth-authorization-server",
          "/.well-known/oauth-protected-resource",
          "/.well-known/oauth-protected-resource/mcp"
        }) {
      assertThat(paths.has(path)).as(path).isFalse();
    }
    assertThat(paths.path("/api/v1/invites/{id}").at("/delete/operationId").asString())
        .isEqualTo("revoke");
  }

  @Test
  void should_matchTheSnapshot_when_servingOpenApi() throws Exception {
    // Given / When
    var response =
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
    var document = mapper.readTree(response.getContentAsByteArray());

    // Then
    assertThat(document.path("openapi").asString()).startsWith("3.1.");
    var paths = document.path("paths");
    assertThat(paths.has("/api/v1/auth/refresh")).isTrue();
    for (String path :
        new String[] {"/projects/{id}", "/tasks/{id}", "/sessions/{id}", "/tags/{id}"}) {
      var responses = paths.path("/api/v1" + path).path("patch").path("responses");
      assertThat(responses.path("200").path("content").has("application/json")).isTrue();
      assertThat(responses.path("409").path("content").has("application/problem+json")).isTrue();
    }
    var timer = paths.path("/api/v1/timer/commands").path("post").path("responses");
    assertThat(timer.path("200").path("content").has("application/json")).isTrue();
    assertThat(timer.path("409").path("content").has("application/problem+json")).isTrue();
    var dayPlan = paths.path("/api/v1/day-plans/{date}").path("put").path("responses");
    assertThat(dayPlan.path("200").path("content").has("application/json")).isTrue();
    assertThat(dayPlan.path("422").path("content").has("application/problem+json")).isTrue();
    var week = paths.path("/api/v1/weeks/{weekStart}").path("get").path("responses");
    assertThat(week.path("200").path("content").has("application/json")).isTrue();
    assertThat(week.path("422").path("content").has("application/problem+json")).isTrue();
    assertThat(
            paths
                .path("/api/v1/events")
                .path("get")
                .path("responses")
                .path("200")
                .path("content")
                .has("text/event-stream"))
        .isTrue();
    var expiryOptions =
        document
            .path("components")
            .path("schemas")
            .path("CreateInviteRequest")
            .path("properties")
            .path("expiresInDays")
            .path("enum");
    assertThat(expiryOptions).hasSize(3).allMatch(option -> option.isIntegralNumber());
    assertThat(
            StreamSupport.stream(expiryOptions.spliterator(), false).map(option -> option.asInt()))
        .containsExactly(1, 7, 30);
    if (Boolean.getBoolean("openapi.write")) {
      Files.writeString(
          SNAPSHOT, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(document) + "\n");
    } else {
      assertThat(document)
          .as("Regenerate with -Dit.test=OpenApiSnapshotIT -Dopenapi.write=true verify")
          .isEqualTo(mapper.readTree(Files.readString(SNAPSHOT)));
    }
  }
}
