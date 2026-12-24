package dev.ysntrkc.focusflow.insights;

import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.BEARER;
import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.signIn;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(InsightsController.class)
@WithApiSecurity
class InsightsControllerTest {
  private static final String PATH = "/api/v1/insights";
  @Autowired private MockMvc mvc;
  @MockitoBean private InsightsService insights;
  @MockitoBean private JwtService jwt;

  @Test
  void should_requireAuthAndDefaultToTwelveWeeks_when_fetchingInsights() throws Exception {
    var user = signIn(jwt);
    given(insights.get(user, 12, Language.TR))
        .willReturn(new InsightsResponse(List.of(), List.of(), List.of(), null));

    mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    mvc.perform(get(PATH).header("Authorization", BEARER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.heatmap").isArray())
        .andExpect(jsonPath("$.weeks").isArray())
        .andExpect(jsonPath("$.byProject").isArray())
        .andExpect(jsonPath("$.estimateAccuracy").isEmpty());
  }

  @Test
  void should_returnBadRequest_when_weeksOutOfRange() throws Exception {
    var user = signIn(jwt);
    given(insights.get(user, 3, Language.TR))
        .willThrow(new FieldViolationException("weeks", "must be between 4 and 52"));
    given(insights.get(user, 53, Language.TR))
        .willThrow(new FieldViolationException("weeks", "must be between 4 and 52"));

    mvc.perform(get(PATH).header("Authorization", BEARER).param("weeks", "3"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("weeks"));
    mvc.perform(get(PATH).header("Authorization", BEARER).param("weeks", "53"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("weeks"));
  }
}
