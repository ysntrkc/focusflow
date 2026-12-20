package dev.ysntrkc.focusflow.milestone;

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
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(MilestoneController.class)
@WithApiSecurity
class MilestoneControllerTest {
  private static final String PATH = "/api/v1/milestones";
  @Autowired private MockMvc mvc;
  @MockitoBean private MilestoneService milestones;
  @MockitoBean private JwtService jwt;

  @Test
  void should_bindFiltersAndRejectInvalidState_when_listingMilestones() throws Exception {
    var user = signIn(jwt);
    var projectId = UuidV7.generate();
    given(milestones.list(user, projectId, MilestoneState.ALL)).willReturn(List.of());
    given(milestones.list(user, null, MilestoneState.OPEN)).willReturn(List.of());

    mvc.perform(get(PATH).header("Authorization", BEARER)).andExpect(status().isOk());
    then(milestones).should().list(user, null, MilestoneState.OPEN);

    mvc.perform(
            get(PATH)
                .header("Authorization", BEARER)
                .param("projectId", projectId.toString())
                .param("state", "all"))
        .andExpect(status().isOk());
    then(milestones).should().list(user, projectId, MilestoneState.ALL);

    mvc.perform(get(PATH).header("Authorization", BEARER).param("state", "done"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("state"));
  }

  @Test
  void should_validateFieldsAndReturnLocation_when_creatingAMilestone() throws Exception {
    var user = signIn(jwt);
    var id = UuidV7.generate();
    var projectId = UuidV7.generate();
    var now = Instant.parse("2026-12-16T09:00:00Z");
    var forecast =
        new MilestoneForecast(
            ForecastStatus.ON_TRACK,
            ForecastBasis.MILESTONE,
            false,
            0,
            36000L,
            36000L,
            40000L,
            4000L,
            36000L,
            PaceSource.GOAL,
            10,
            0,
            0,
            0,
            0);
    given(milestones.create(eq(user), any()))
        .willReturn(
            new MilestoneResponse(
                id,
                projectId,
                "Bölüm 3",
                LocalDate.parse("2026-12-26"),
                10,
                null,
                null,
                0,
                now,
                now,
                forecast));

    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
                    {"id":"%s","projectId":"%s","title":"Bölüm 3","dueOn":"2026-12-26","estimateHours":10}
                    """
                        .formatted(id, projectId)))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", PATH + "/" + id))
        .andExpect(jsonPath("$.forecast.status").value("ON_TRACK"));

    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
                    {"id":"%s","projectId":"%s","title":"Bölüm 3","dueOn":"2026-12-26","estimateHours":2001}
                    """
                        .formatted(UuidV7.generate(), projectId)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("estimateHours"));

    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
                    {"id":"%s","projectId":"%s","title":"Bölüm 3","dueOn":"2026-12-26"}
                    """
                        .formatted(UUID.randomUUID(), projectId)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("id"));
  }

  @Test
  void should_preserveExplicitNullAndReturnConflict_when_patchingAMilestone() throws Exception {
    var user = signIn(jwt);
    var id = UuidV7.generate();
    given(milestones.update(eq(user), eq(id), eq("1"), any()))
        .willThrow(
            new ConflictException("The resource version has changed", Map.of("serverVersion", 2)));

    mvc.perform(
            patch(PATH + "/" + id)
                .header("Authorization", BEARER)
                .header("If-Match", "1")
                .contentType("application/json")
                .content("{\"estimateHours\":null,\"done\":true}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(2));
    then(milestones)
        .should()
        .update(
            user,
            id,
            "1",
            new UpdateMilestoneRequest(null, null, new PatchValue<>(null), null, true));
  }

  @Test
  void should_requireIfMatchAndHideForeignIds_when_deletingAMilestone() throws Exception {
    var user = signIn(jwt);
    var id = UuidV7.generate();
    willThrow(new ResourceNotFoundException("No such milestone"))
        .given(milestones)
        .delete(user, id, "0");

    mvc.perform(delete(PATH + "/" + id).header("Authorization", BEARER))
        .andExpect(status().isBadRequest());
    mvc.perform(delete(PATH + "/" + id).header("Authorization", BEARER).header("If-Match", "0"))
        .andExpect(status().isNotFound());
  }
}
