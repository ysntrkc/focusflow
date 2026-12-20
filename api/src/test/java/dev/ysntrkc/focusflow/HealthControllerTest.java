package dev.ysntrkc.focusflow;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(HealthController.class)
@WithApiSecurity
class HealthControllerTest {
  @Autowired private MockMvc mvc;
  @MockitoBean private JwtService jwt;

  @Test
  void should_returnOk_when_theDeploymentSmokeTestCallsWithoutAuth() throws Exception {
    // Given / When
    var result = mvc.perform(get("/api/v1/health"));

    // Then
    result
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
        {"status":"ok"}
        """));
  }
}
