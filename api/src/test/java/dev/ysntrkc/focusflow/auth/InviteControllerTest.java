package dev.ysntrkc.focusflow.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.security.JwtService;

@WebMvcTest(InviteController.class)
@WithApiSecurity
class InviteControllerTest {
  private static final String INVITES = "/api/v1/invites";
  @Autowired private MockMvc mvc;
  @MockitoBean private InviteService invites;
  @MockitoBean private JwtService jwt;

  @Test
  @WithMockUser
  void should_refuseAllInviteOperations_when_theCallerIsNotAnAdmin() throws Exception {
    // Given / When / Then
    for (var request :
        java.util.List.of(get(INVITES), post(INVITES), delete(INVITES + "/unknown"))) {
      mvc.perform(request)
          .andExpect(status().isForbidden())
          .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
          .andExpect(jsonPath("$.traceId").isString());
    }
  }

  @Test
  @WithMockUser(roles = "ADMIN")
  void should_reportTheExpiryField_when_daysAreOutsideTheAllowedSet() throws Exception {
    // Given / When
    var result =
        mvc.perform(
            post(INVITES)
                .contentType("application/json")
                .content(
                    """
        {"expiresInDays":2}
        """));

    // Then
    result
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("expiresInDays"));
  }

  @Test
  @WithMockUser(roles = "ADMIN")
  void should_returnNoContent_when_anAdminRevokesAnInvite() throws Exception {
    // Given / When
    var result = mvc.perform(delete(INVITES + "/a4ab18a5-79c4-4a36-b486-d155e19b9263"));

    // Then
    result.andExpect(status().isNoContent());
  }
}
