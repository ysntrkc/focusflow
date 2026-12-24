package dev.ysntrkc.focusflow.week;

import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.BEARER;
import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.signIn;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(WeekController.class)
@WithApiSecurity
class WeekControllerTest {
  private static final String PATH = "/api/v1/weeks/";
  @Autowired private MockMvc mvc;
  @MockitoBean private WeekService weeks;
  @MockitoBean private JwtService jwt;

  @Test
  void should_bindTheDateAndReturnASummary_when_requestingAMonday() throws Exception {
    var user = signIn(jwt);
    var monday = LocalDate.parse("2026-12-14");
    given(weeks.get(user, monday, Language.TR))
        .willReturn(
            new WeekResponse(
                monday,
                0,
                36000,
                List.of(new WeekResponse.Day(monday, 0)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                "## Hafta 51"));

    mvc.perform(get(PATH + monday)).andExpect(status().isUnauthorized());
    mvc.perform(get(PATH + monday).header("Authorization", BEARER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.weekStart").value(monday.toString()))
        .andExpect(jsonPath("$.days[0].focusedSeconds").value(0))
        .andExpect(jsonPath("$.markdown").value("## Hafta 51"));
  }

  @Test
  void should_returnValidationProblems_when_theWeekStartIsMalformedOrNotMonday() throws Exception {
    var user = signIn(jwt);
    var tuesday = LocalDate.parse("2026-12-15");
    given(weeks.get(user, tuesday, Language.TR))
        .willThrow(new BusinessRuleException("Week start must be a Monday"));

    mvc.perform(get(PATH + "bad-date").header("Authorization", BEARER))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("weekStart"));
    mvc.perform(get(PATH + tuesday).header("Authorization", BEARER))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.detail").value("Week start must be a Monday"));
  }
}
