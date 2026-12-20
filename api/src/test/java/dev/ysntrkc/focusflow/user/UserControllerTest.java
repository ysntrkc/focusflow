package dev.ysntrkc.focusflow.user;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.security.CurrentUser;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(UserController.class)
@WithApiSecurity
class UserControllerTest {
  private static final String ME = "/api/v1/users/me";
  @Autowired private MockMvc mvc;
  @MockitoBean private UserService users;
  @MockitoBean private JwtService jwt;

  @Test
  void should_serveTheCallersProfile_when_bearerAuthenticationSucceeds() throws Exception {
    // Given
    var user = signIn();
    given(users.profile(user.userId()))
        .willReturn(new UserResponse(user.userId(), user.email(), "Ada", Role.USER));

    // When / Then
    mvc.perform(get(ME).header("Authorization", "Bearer access"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.displayName").value("Ada"))
        .andExpect(jsonPath("$.passwordHash").doesNotExist());
  }

  @Test
  void should_reportTheFieldViolation_when_displayNameIsBlank() throws Exception {
    // Given
    signIn();

    // When / Then
    mvc.perform(
            patch(ME)
                .header("Authorization", "Bearer access")
                .contentType("application/json")
                .content(
                    """
            {"displayName":" "}
            """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("displayName"));
  }

  @Test
  void should_returnNoContent_when_thePasswordChangeIsAccepted() throws Exception {
    // Given
    signIn();

    // When / Then
    mvc.perform(
            post(ME + "/password")
                .header("Authorization", "Bearer access")
                .contentType("application/json")
                .content(
                    """
            {"currentPassword":"current password","newPassword":"a replacement password"}
            """))
        .andExpect(status().isNoContent());
  }

  @Test
  void should_requireAuthentication_when_readingTheProfileAnonymously() throws Exception {
    // Given / When
    var result = mvc.perform(get(ME));

    // Then
    result.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.traceId").isString());
  }

  private CurrentUser signIn() {
    var user =
        new CurrentUser(
            UUID.randomUUID(),
            "ada@example.com",
            Role.USER,
            UUID.randomUUID(),
            java.time.Instant.parse("2099-12-15T09:15:00Z"));
    given(jwt.parse("access")).willReturn(user);
    return user;
  }
}
