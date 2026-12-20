package dev.ysntrkc.focusflow.project;

import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.BEARER;
import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.signIn;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(ProjectController.class)
@WithApiSecurity
class ProjectControllerTest {
  private static final String PATH = "/api/v1/projects";
  @Autowired private MockMvc mvc;
  @MockitoBean private ProjectService projects;
  @MockitoBean private JwtService jwt;

  @Test
  void should_returnLocation_when_creatingAProject() throws Exception {
    // Given
    var user = signIn(jwt);
    var id = UuidV7.generate();
    var at = Instant.parse("2026-12-15T09:00:00Z");
    given(projects.create(eq(user), any()))
        .willReturn(new ProjectResponse(id, "Thesis", "#3366AA", false, 0, at, at));

    // When / Then
    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
            {"id":"%s","name":"Thesis","color":"#3366AA"}
            """
                        .formatted(id)))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", PATH + "/" + id));
  }

  @Test
  void should_rejectAnInvalidColor_when_creatingAProject() throws Exception {
    // Given / When / Then
    signIn(jwt);
    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
            {"id":"%s","name":"Thesis","color":"purple"}
            """
                        .formatted(UuidV7.generate())))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("color"));
  }

  @Test
  void should_returnTheServerVersion_when_aPatchIsStale() throws Exception {
    // Given
    var user = signIn(jwt);
    var id = UuidV7.generate();
    given(projects.update(eq(user), eq(id), eq("1"), any()))
        .willThrow(
            new ConflictException("The resource version has changed", Map.of("serverVersion", 2)));

    // When / Then
    mvc.perform(
            patch(PATH + "/" + id)
                .header("Authorization", BEARER)
                .header("If-Match", "1")
                .contentType("application/json")
                .content("{\"archived\":true}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(2));
  }

  @Test
  void should_hideForeignProjectsAndRejectProjectsWithTasks_when_deleting() throws Exception {
    // Given
    var user = signIn(jwt);
    var foreign = UuidV7.generate();
    var inUse = UuidV7.generate();
    willThrow(new ResourceNotFoundException("No such project"))
        .given(projects)
        .delete(user, foreign, "0");
    willThrow(new BusinessRuleException("Project has tasks"))
        .given(projects)
        .delete(user, inUse, "0");

    // When / Then
    mvc.perform(
            delete(PATH + "/" + foreign).header("Authorization", BEARER).header("If-Match", "0"))
        .andExpect(status().isNotFound());
    mvc.perform(delete(PATH + "/" + inUse).header("Authorization", BEARER).header("If-Match", "0"))
        .andExpect(status().isUnprocessableContent());
  }
}
