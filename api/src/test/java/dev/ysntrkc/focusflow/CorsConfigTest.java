package dev.ysntrkc.focusflow;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(HealthController.class)
@WithApiSecurity
@TestPropertySource(
    properties =
        "app.cors.allowed-origins=https://focusflow.ysntrkc.dev,tauri://localhost,https://tauri.localhost")
class CorsConfigTest {
  @Autowired private MockMvc mvc;
  @MockitoBean private JwtService jwt;

  @Test
  void should_allowPreflightWithoutCredentials_when_macosTauriOriginIsConfigured()
      throws Exception {
    // Given / When
    var result =
        mvc.perform(
            options("/api/v1/auth/login")
                .header(HttpHeaders.ORIGIN, "tauri://localhost")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(
                    HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                    "Content-Type, X-Interface-Language, X-Refresh-Transport"));

    // Then
    result
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "tauri://localhost"))
        .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
  }

  @Test
  void should_allowPreflightWithoutCredentials_when_windowsTauriOriginIsConfigured()
      throws Exception {
    // Given / When
    var result =
        mvc.perform(
            options("/api/v1/timer")
                .header(HttpHeaders.ORIGIN, "https://tauri.localhost")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization"));

    // Then
    result
        .andExpect(status().isOk())
        .andExpect(
            header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://tauri.localhost"))
        .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
  }

  @Test
  void should_rejectPreflight_when_originIsNotAllowed() throws Exception {
    // Given / When
    var result =
        mvc.perform(
            options("/api/v1/health")
                .header(HttpHeaders.ORIGIN, "https://evil.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"));

    // Then
    result
        .andExpect(status().isForbidden())
        .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
        .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
  }
}
