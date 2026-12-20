package dev.ysntrkc.focusflow.task;

import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.BEARER;
import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.signIn;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(TaskController.class)
@WithApiSecurity
class TaskControllerTest {
  private static final String PATH = "/api/v1/tasks";
  @Autowired private MockMvc mvc;
  @MockitoBean private TaskService tasks;
  @MockitoBean private JwtService jwt;

  @Test
  void should_bindFilters_when_statusIsRepeatedAndSinceIsProvided() throws Exception {
    // Given
    var user = signIn(jwt);
    var since = Instant.parse("2026-12-15T09:00:00Z");
    var filters = List.of(TaskStatus.TODO, TaskStatus.DOING, TaskStatus.WAITING);
    given(tasks.list(user, filters, since)).willReturn(List.of());

    // When / Then
    mvc.perform(
            get(PATH)
                .header("Authorization", BEARER)
                .param("status", "TODO", "DOING", "WAITING")
                .param("since", since.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isEmpty());
    then(tasks).should().list(user, filters, since);
  }

  @Test
  void should_rejectNonV7Ids_when_creatingATask() throws Exception {
    // Given / When / Then
    signIn(jwt);
    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
            {"id":"%s","title":"Draft","status":"INBOX"}
            """
                        .formatted(UUID.randomUUID())))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("id"));
  }

  @Test
  void should_returnWaitingDetails_when_creatingATask() throws Exception {
    var user = signIn(jwt);
    var id = UuidV7.generate();
    var itemId = UUID.randomUUID();
    var task = new Task();
    task.setId(id);
    task.setTitle("Draft");
    task.setStatus(TaskStatus.WAITING);
    task.setWaitingOn("Feedback");
    task.setChecklist(List.of(new ChecklistItem(itemId, "Send draft", true)));
    given(tasks.create(eq(user), any())).willReturn(TaskResponse.from(task, 0));

    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
                    {"id":"%s","title":"Draft","status":"WAITING","waitingOn":"Feedback",
                    "checklist":[{"id":"%s","text":"Send draft","done":true}]}
                    """
                        .formatted(id, itemId)))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", PATH + "/" + id))
        .andExpect(jsonPath("$.status").value("WAITING"))
        .andExpect(jsonPath("$.waitingOn").value("Feedback"))
        .andExpect(jsonPath("$.checklist[0].done").value(true))
        .andExpect(jsonPath("$.tagIds").isEmpty());
  }

  @Test
  void should_validateChecklistAndWaitingOn_when_writingTasks() throws Exception {
    signIn(jwt);
    var id = UuidV7.generate();
    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
                {"id":"%s","title":"Draft","waitingOn":"%s"}
                """
                        .formatted(id, "a".repeat(201))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("waitingOn"));
    mvc.perform(
            patch(PATH + "/" + id)
                .header("Authorization", BEARER)
                .header("If-Match", "0")
                .contentType("application/json")
                .content(
                    """
                {"checklist":[{"id":"%s","text":"%s","done":true}]}
                """
                        .formatted(UUID.randomUUID(), "a".repeat(201))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("checklist[0].text"));
    var oversized =
        java.util.Collections.nCopies(
            51,
            """
        {"id":"%s","text":"Draft","done":false}
        """
                .formatted(UUID.randomUUID()));
    mvc.perform(
            patch(PATH + "/" + id)
                .header("Authorization", BEARER)
                .header("If-Match", "0")
                .contentType("application/json")
                .content(
                    """
                {"checklist":[%s]}
                """
                        .formatted(String.join(",", oversized))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("checklist"));
  }

  @Test
  void should_returnTheDomainProblem_when_patchingTagsOnATask() throws Exception {
    var user = signIn(jwt);
    var id = UuidV7.generate();
    var foreign = UuidV7.generate();
    given(tasks.update(eq(user), eq(id), eq("0"), any()))
        .willThrow(new BusinessRuleException("Invalid tag ids"));
    given(tasks.update(eq(user), eq(foreign), eq("0"), any()))
        .willThrow(new ResourceNotFoundException("No such task"));

    mvc.perform(
            patch(PATH + "/" + id)
                .header("Authorization", BEARER)
                .header("If-Match", "0")
                .contentType("application/json")
                .content(
                    """
                {"tagIds":["%s"]}
                """
                        .formatted(UuidV7.generate())))
        .andExpect(status().isUnprocessableContent());
    mvc.perform(
            patch(PATH + "/" + foreign)
                .header("Authorization", BEARER)
                .header("If-Match", "0")
                .contentType("application/json")
                .content("{}"))
        .andExpect(status().isNotFound());
  }

  @ParameterizedTest
  @ValueSource(strings = {"2", "0", "\"true\"", "2.0", "[]", "{}", "null"})
  void should_rejectNonBooleanChecklistState_when_patchingATask(String done) throws Exception {
    signIn(jwt);
    mvc.perform(
            patch(PATH + "/" + UuidV7.generate())
                .header("Authorization", BEARER)
                .header("If-Match", "0")
                .contentType("application/json")
                .content(
                    """
                    {"checklist":[{"id":"%s","text":"Draft","done":%s}]}
                    """
                        .formatted(UUID.randomUUID(), done)))
        .andExpect(status().isBadRequest());
  }

  @Test
  void should_preserveExplicitNullAndReturnConflict_when_theTaskVersionIsStale() throws Exception {
    // Given
    var user = signIn(jwt);
    var id = UuidV7.generate();
    given(tasks.update(eq(user), eq(id), eq("1"), any()))
        .willThrow(
            new ConflictException("The resource version has changed", Map.of("serverVersion", 2)));

    // When / Then
    mvc.perform(
            patch(PATH + "/" + id)
                .header("Authorization", BEARER)
                .header("If-Match", "1")
                .contentType("application/json")
                .content("{\"projectId\":null}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(2));
    then(tasks)
        .should()
        .update(
            user,
            id,
            "1",
            new UpdateTaskRequest(
                null,
                null,
                new PatchValue<>(null),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null));
  }

  @Test
  void should_requireIfMatchAndHideForeignIds_when_deletingATask() throws Exception {
    // Given
    var user = signIn(jwt);
    var id = UuidV7.generate();
    willThrow(new ResourceNotFoundException("No such task")).given(tasks).delete(user, id, "0");

    // When / Then
    mvc.perform(delete(PATH + "/" + id).header("Authorization", BEARER))
        .andExpect(status().isBadRequest());
    mvc.perform(delete(PATH + "/" + id).header("Authorization", BEARER).header("If-Match", "0"))
        .andExpect(status().isNotFound());
  }
}
