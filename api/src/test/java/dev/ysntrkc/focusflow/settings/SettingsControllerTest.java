package dev.ysntrkc.focusflow.settings;

import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.BEARER;
import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.signIn;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(SettingsController.class)
@WithApiSecurity
class SettingsControllerTest {
  private static final String PATH = "/api/v1/settings";
  @Autowired private MockMvc mvc;
  @MockitoBean private SettingsService settings;
  @MockitoBean private JwtService jwt;

  @Test
  void should_readSettings_when_authenticated() throws Exception {
    // Given
    var user = signIn(jwt);
    given(settings.get(user)).willReturn(new SettingsResponse(25, 5, 15, 4, 10, "Europe/Istanbul"));

    // When / Then
    mvc.perform(get(PATH).header("Authorization", BEARER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.timeZone").value("Europe/Istanbul"))
        .andExpect(jsonPath("$.weeklyGoalHours").value(10));
  }

  @Test
  void should_rejectAnOutOfRangeDuration_when_replacingSettings() throws Exception {
    // Given / When / Then
    signIn(jwt);
    mvc.perform(
            put(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
            {"focusMinutes":0,"shortBreakMinutes":5,"longBreakMinutes":15,"longBreakEvery":4,
             "weeklyGoalHours":10,"timeZone":"Europe/Istanbul"}
            """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("focusMinutes"));
  }
}
