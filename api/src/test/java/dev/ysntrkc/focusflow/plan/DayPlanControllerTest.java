package dev.ysntrkc.focusflow.plan;

import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.BEARER;
import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.signIn;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(DayPlanController.class)
@WithApiSecurity
class DayPlanControllerTest {
  private static final String PATH = "/api/v1/day-plans/2026-12-15";
  private static final LocalDate DAY = LocalDate.parse("2026-12-15");

  @Autowired private MockMvc mvc;
  @MockitoBean private DayPlanService plans;
  @MockitoBean private JwtService jwt;

  @Test
  void should_serveAnEmptyList_when_nothingIsPlanned() throws Exception {
    // Given
    var user = signIn(jwt);
    given(plans.get(user, DAY)).willReturn(new DayPlanResponse(DAY, List.of()));

    // When / Then
    mvc.perform(get(PATH).header("Authorization", BEARER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.date").value(DAY.toString()))
        .andExpect(jsonPath("$.taskIds").isEmpty());
  }

  @Test
  void should_rejectForeignTasks_when_replacingThePlan() throws Exception {
    // Given
    var user = signIn(jwt);
    var foreign = UuidV7.generate();
    given(plans.replace(user, DAY, List.of(foreign)))
        .willThrow(new BusinessRuleException("Invalid tasks"));

    // When / Then
    mvc.perform(
            put(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content("{\"taskIds\":[\"%s\"]}".formatted(foreign)))
        .andExpect(status().isUnprocessableContent());
  }

  @Test
  void should_rejectMissingTaskIds_when_replacingThePlan() throws Exception {
    // Given / When / Then
    signIn(jwt);
    mvc.perform(
            put(PATH).header("Authorization", BEARER).contentType("application/json").content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("taskIds"));
  }
}
