package dev.ysntrkc.focusflow.auth;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.exception.RateLimitedException;
import dev.ysntrkc.focusflow.security.AuthRateLimiter;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(AuthController.class)
@WithApiSecurity
class AuthControllerTest {
  private static final String LOGIN = "/api/v1/auth/login";
  private static final String VALID_LOGIN =
      """
      {"email":"user@example.com","password":"a long test password"}
      """;

  @Autowired private MockMvc mvc;
  @MockitoBean private AuthService service;
  @MockitoBean private RefreshRotationService rotation;
  @MockitoBean private AuthRateLimiter limiter;
  @MockitoBean private JwtService jwt;

  @Test
  void should_returnACookieAndAccessToken_when_loggingInWithDefaultTransport() throws Exception {
    // Given
    given(service.login(any())).willReturn(new TokenPairResponse("access", "refresh", 900, null));

    // When / Then
    mvc.perform(post(LOGIN).contentType("application/json").content(VALID_LOGIN))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accessToken").value("access"))
        .andExpect(jsonPath("$.refreshToken").doesNotExist())
        .andExpect(cookie().httpOnly("ff_refresh", true));
  }

  @Test
  void should_returnProblemDetailsWithFieldViolations_when_credentialsAreMissing()
      throws Exception {
    // Given / When
    var result =
        mvc.perform(
            post(LOGIN)
                .contentType("application/json")
                .content("{}")
                .header("X-Request-Id", "client-trace"));

    // Then
    result
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").exists())
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.traceId").value("client-trace"))
        .andExpect(jsonPath("$.errors[*].field", hasItem("email")));
  }

  @Test
  void should_returnRetryAfter_when_theClientBudgetIsSpent() throws Exception {
    // Given
    org.mockito.BDDMockito.willThrow(new RateLimitedException(42))
        .given(limiter)
        .checkClient(any());

    // When / Then
    mvc.perform(post(LOGIN).contentType("application/json").content(VALID_LOGIN))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "42"))
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
  }

  @Test
  void should_refuse_when_refreshHasNoToken() throws Exception {
    // Given / When
    var result = mvc.perform(post("/api/v1/auth/refresh"));

    // Then
    result.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.traceId").isString());
  }
}
