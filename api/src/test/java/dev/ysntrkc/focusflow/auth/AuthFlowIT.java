package dev.ysntrkc.focusflow.auth;

import static dev.ysntrkc.focusflow.fixture.AuthFixtures.Invitation.invitation;
import static dev.ysntrkc.focusflow.fixture.AuthFixtures.PASSWORD;
import static dev.ysntrkc.focusflow.fixture.AuthFixtures.Registration.registration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import dev.ysntrkc.focusflow.AbstractIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class AuthFlowIT extends AbstractIntegrationTest {
  private static final String AUTH = "/api/v1/auth/";
  private static final String INVITES = "/api/v1/invites";
  private static final String ME = "/api/v1/users/me";
  private static final String TRANSPORT = "X-Refresh-Transport";
  private static final AtomicInteger CLIENT = new AtomicInteger();

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper mapper;
  private String address;

  @BeforeEach
  void reset() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    address = "192.0.2." + CLIENT.incrementAndGet();
  }

  @Test
  void should_endReplayedAndLoggedOutSessions_when_walkingTheAuthJourney() throws Exception {
    // Given
    JsonNode admin = bootstrap();
    JsonNode invite = createInvite(admin, invitation().build());
    String code = invite.path("code").asString();
    assertThat(invite.path("link").asString())
        .isEqualTo("https://focusflow.example/register#code=" + code);
    assertThat(jdbc.queryForObject("SELECT code_hash FROM invites", String.class))
        .matches("[0-9a-f]{64}")
        .isNotEqualTo(code);
    JsonNode guest =
        json(
            register(registration().inviteCode(code).email("guest@example.com").build())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.role").value("USER")));
    perform(get(ME).header("Authorization", bearer(guest))).andExpect(status().isOk());
    perform(get(INVITES).header("Authorization", bearer(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].status").value("ACCEPTED"))
        .andExpect(jsonPath("$[0].code").doesNotExist());

    // When
    JsonNode login = login("GUEST@example.com");
    String first = refreshToken(login);
    JsonNode rotated = json(refresh(first).andExpect(status().isOk()));
    assertThat(refreshToken(rotated)).isNotBlank().isNotEqualTo(first);

    // Then
    refresh(first).andExpect(status().isUnauthorized());
    refresh(refreshToken(rotated)).andExpect(status().isUnauthorized());
    perform(
            body(
                post(AUTH + "logout").header("Authorization", bearer(guest)),
                Map.of("refreshToken", refreshToken(guest))))
        .andExpect(status().isNoContent());
    refresh(refreshToken(guest)).andExpect(status().isUnauthorized());
  }

  @Test
  void should_refuseAnEmailMismatch_when_inviteIsBound() throws Exception {
    // Given
    String code =
        createInvite(bootstrap(), invitation().email("guest@example.com").build())
            .path("code")
            .asString();

    // When / Then
    register(registration().inviteCode(code).email("someone@example.com").build())
        .andExpect(status().isUnauthorized());
    register(registration().inviteCode(code).email("GUEST@example.com").build())
        .andExpect(status().isCreated());
  }

  @Test
  void should_seedDefaultTags_when_registeringAnInvitedUser() throws Exception {
    // Given
    String code = createInvite(bootstrap(), invitation().build()).path("code").asString();

    // When
    var guest =
        json(
            register(registration().inviteCode(code).email("guest@example.com").build())
                .andExpect(status().isCreated()));

    // Then
    perform(get("/api/v1/tags").header("Authorization", bearer(guest)))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$[*].name", containsInAnyOrder("Yazım", "Deney", "Okuma", "Kod", "İdari")))
        .andExpect(
            jsonPath(
                "$[*].color",
                containsInAnyOrder("#3D3A8C", "#C2486F", "#8C5A2E", "#9C98F0", "#5B5E72")));
  }

  @Test
  void should_seedEnglishTags_when_registeringFromTheEnglishInterface() throws Exception {
    // Given
    String code = createInvite(bootstrap(), invitation().build()).path("code").asString();
    var request = registration().inviteCode(code).email("guest@example.com").build();

    // When
    var guest =
        json(
            perform(body(post(AUTH + "register"), request).header("X-Interface-Language", "en"))
                .andExpect(status().isCreated()));

    // Then
    perform(get("/api/v1/tags").header("Authorization", bearer(guest)))
        .andExpect(
            jsonPath(
                "$[*].name",
                containsInAnyOrder("Writing", "Experiment", "Reading", "Code", "Admin")));
  }

  @Test
  void should_refuseAnExpiredInvite_when_presented() throws Exception {
    // Given
    JsonNode admin = bootstrap();
    JsonNode invite = createInvite(admin, invitation().build());
    jdbc.update(
        "UPDATE invites SET expires_at = now() - interval '1 day' WHERE id = ?",
        UUID.fromString(invite.path("id").asString()));

    // When / Then
    register(
            registration()
                .inviteCode(invite.path("code").asString())
                .email("guest@example.com")
                .build())
        .andExpect(status().isUnauthorized());
    perform(get(INVITES).header("Authorization", bearer(admin)))
        .andExpect(jsonPath("$[0].status").value("EXPIRED"));
  }

  @Test
  void should_refuseARevokedInvite_when_presented() throws Exception {
    // Given
    JsonNode admin = bootstrap();
    JsonNode invite = createInvite(admin, invitation().build());
    perform(
            delete(INVITES + "/" + invite.path("id").asString())
                .header("Authorization", bearer(admin)))
        .andExpect(status().isNoContent());

    // When / Then
    register(
            registration()
                .inviteCode(invite.path("code").asString())
                .email("guest@example.com")
                .build())
        .andExpect(status().isUnauthorized());
    perform(get(INVITES).header("Authorization", bearer(admin)))
        .andExpect(jsonPath("$[0].status").value("REVOKED"));
  }

  @Test
  void should_refuseTheBootstrapCode_when_aUserExists() throws Exception {
    // Given
    bootstrap();

    // When / Then
    register(registration().email("other@example.com").build())
        .andExpect(status().isUnauthorized());
  }

  @Test
  void should_rotateAndClearTheCookie_when_noBodyTransportIsRequested() throws Exception {
    // Given
    var registered =
        perform(
                post(AUTH + "register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsBytes(registration().build())))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.refreshToken").doesNotExist())
            .andExpect(cookie().httpOnly("ff_refresh", true))
            .andExpect(cookie().path("ff_refresh", "/api/v1/auth"))
            .andExpect(cookie().sameSite("ff_refresh", "Strict"));
    Cookie original = registered.andReturn().getResponse().getCookie("ff_refresh");

    // When
    var result =
        perform(post(AUTH + "refresh").cookie(original))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.refreshToken").doesNotExist());
    Cookie rotated = result.andReturn().getResponse().getCookie("ff_refresh");

    // Then
    assertThat(rotated.getValue()).isNotEqualTo(original.getValue());
    perform(post(AUTH + "logout").cookie(rotated).header("Authorization", bearer(json(result))))
        .andExpect(status().isNoContent())
        .andExpect(cookie().maxAge("ff_refresh", 0));
    perform(post(AUTH + "refresh").cookie(rotated)).andExpect(status().isUnauthorized());
    assertThat(login("owner@example.com").path("refreshToken").asString()).isNotBlank();
  }

  @Test
  void should_keepOnlyTheCurrentSession_when_thePasswordChanges() throws Exception {
    // Given
    JsonNode current = bootstrap();
    JsonNode other = login("owner@example.com");

    // When
    perform(
            post(ME + "/password")
                .header("Authorization", bearer(current))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    mapper.writeValueAsBytes(
                        Map.of("currentPassword", PASSWORD, "newPassword", "a new long password"))))
        .andExpect(status().isNoContent());

    // Then
    refresh(refreshToken(other)).andExpect(status().isUnauthorized());
    refresh(refreshToken(current)).andExpect(status().isOk());
    perform(body(post(AUTH + "login"), Map.of("email", "owner@example.com", "password", PASSWORD)))
        .andExpect(status().isUnauthorized());
  }

  private JsonNode bootstrap() throws Exception {
    return json(
        register(registration().build())
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.user.role").value("ADMIN")));
  }

  private JsonNode createInvite(JsonNode admin, Object request) throws Exception {
    return json(
        perform(
                post(INVITES)
                    .header("Authorization", bearer(admin))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsBytes(request)))
            .andExpect(status().isCreated())
            .andExpect(header().exists("Location")));
  }

  private JsonNode login(String email) throws Exception {
    return json(
        perform(body(post(AUTH + "login"), Map.of("email", email, "password", PASSWORD)))
            .andExpect(status().isOk())
            .andExpect(cookie().doesNotExist("ff_refresh")));
  }

  private ResultActions register(Object request) throws Exception {
    return perform(body(post(AUTH + "register"), request));
  }

  private ResultActions refresh(String token) throws Exception {
    return perform(body(post(AUTH + "refresh"), Map.of("refreshToken", token)));
  }

  private MockHttpServletRequestBuilder body(
      MockHttpServletRequestBuilder request, Object payload) {
    return request
        .header(TRANSPORT, "body")
        .contentType(MediaType.APPLICATION_JSON)
        .content(mapper.writeValueAsBytes(payload));
  }

  private ResultActions perform(MockHttpServletRequestBuilder builder) throws Exception {
    return mvc.perform(
        builder.with(
            request -> {
              request.setRemoteAddr(address);
              return request;
            }));
  }

  private JsonNode json(ResultActions actions) throws Exception {
    return mapper.readTree(actions.andReturn().getResponse().getContentAsByteArray());
  }

  private static String bearer(JsonNode pair) {
    return "Bearer " + pair.path("accessToken").asString();
  }

  private static String refreshToken(JsonNode pair) {
    return pair.path("refreshToken").asString();
  }
}
