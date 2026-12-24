package dev.ysntrkc.focusflow.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.ResultActions;

import dev.ysntrkc.focusflow.assistants.AssistantIntegrationTest;
import dev.ysntrkc.focusflow.common.HexDigest;
import tools.jackson.databind.JsonNode;

class OAuthIT extends AssistantIntegrationTest {
  private static final String OAUTH = "/api/v1/oauth";
  private static final String CODE_CLIENT = "https://claude.ai/oauth/claude-code-client-metadata";
  private static final String CHATGPT = "https://chatgpt.com/oauth/client.json";
  private static final String REDIRECT = "http://localhost:51744/callback";
  private static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
  private static final String S256 = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

  @Autowired TokenCleanupJob cleanup;

  @TestBean ClientMetadataFetcher fetcher;

  static ClientMetadataFetcher fetcher() {
    return id ->
        switch (id) {
          case CODE_CLIENT ->
              new ClientDocument(
                  id,
                  List.of("http://localhost/callback", "http://127.0.0.1/callback"),
                  "none",
                  null,
                  List.of("code"));
          case CHATGPT ->
              new ClientDocument(
                  id,
                  List.of("https://chatgpt.com/connector_platform_oauth_redirect"),
                  "private_key_jwt",
                  List.of("private_key_jwt", "none"),
                  null);
          default -> throw new AssertionError("Unexpected CIMD fetch");
        };
  }

  @Test
  void should_rejectUntrustedRedirects_when_authorizing() throws Exception {
    authorize("https://claude.ai/oauth/unknown", REDIRECT, "S256", null)
        .andExpect(status().isBadRequest())
        .andExpect(header().doesNotExist("Location"));
    for (String bad :
        List.of(
            "http://localhost:1234/other",
            REDIRECT + "?x=y",
            "http://user@localhost:51744/callback",
            "http://localhost:51744/callback#fragment")) {
      authorize(CODE_CLIENT, bad, "S256", null)
          .andExpect(status().isBadRequest())
          .andExpect(header().doesNotExist("Location"));
    }
  }

  @Test
  void should_sendIss_when_aTrustedAuthorizationIsRefused() throws Exception {
    var mode =
        authorize(CODE_CLIENT, REDIRECT, "plain", null)
            .andExpect(status().isFound())
            .andReturn()
            .getResponse()
            .getHeader("Location");
    assertThat(mode)
        .contains(
            "error=invalid_request", "state=state%20value", "iss=https%3A%2F%2Ffocusflow.example");
    var resource =
        authorize(CODE_CLIENT, REDIRECT, "S256", ORIGIN + "/elsewhere")
            .andExpect(status().isFound())
            .andReturn()
            .getResponse()
            .getHeader("Location");
    assertThat(resource).contains("error=invalid_target", "iss=https%3A%2F%2Ffocusflow.example");
  }

  @Test
  void should_acceptChatGpt_when_noneIsAnAdvertisedAuthMethod() throws Exception {
    authorize(
            CHATGPT, "https://chatgpt.com/connector_platform_oauth_redirect", "S256", ORIGIN + MCP)
        .andExpect(status().isFound())
        .andExpect(
            header()
                .string("Location", org.hamcrest.Matchers.startsWith("/oauth/consent?request=")))
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().string("Referrer-Policy", "no-referrer"));
  }

  @Test
  void should_bindConsentToTheFirstViewer_when_otherAccountsTryToUseIt() throws Exception {
    UUID first = user();
    UUID second = user();
    String pending = pending();
    approve(first, pending, "[\"read\"]").andExpect(status().isNotFound());
    mvc.perform(get(OAUTH + "/requests/" + pending)).andExpect(status().isUnauthorized());
    describe(first, pending);
    mvc.perform(
            get(OAUTH + "/requests/" + pending)
                .header("Authorization", "Bearer " + session(second)))
        .andExpect(status().isNotFound());
    approve(second, pending, "[\"read\"]").andExpect(status().isNotFound());
    approve(first, pending, "[\"write\"]").andExpect(status().isBadRequest());
    var denied =
        mvc.perform(
                post(OAUTH + "/requests/" + pending + "/deny")
                    .header("Authorization", "Bearer " + session(first)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(json.readTree(denied).path("redirectTo").asString())
        .contains(
            "error=access_denied", "state=state%20value", "iss=https%3A%2F%2Ffocusflow.example");
    approve(first, pending, "[\"read\"]").andExpect(status().isNotFound());
  }

  @Test
  void should_requireTheBoundRedirectVerifierAndResource_when_exchangingCodes() throws Exception {
    UUID owner = user();
    String code = code(owner);
    exchange(code, "a".repeat(43), REDIRECT, null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_grant"));
    exchange(code(owner), VERIFIER, "http://localhost:1111/callback", null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_grant"));
    exchange(code(owner), VERIFIER, REDIRECT, ORIGIN + "/wrong")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_target"));
  }

  @Test
  void should_revokeTheGrant_when_aRedeemedCodeIsReused() throws Exception {
    UUID owner = user();
    String code = code(owner);
    JsonNode pair = tokens(exchange(code, VERIFIER, REDIRECT, ORIGIN + MCP));
    String access = pair.path("access_token").asString();
    assertThat(access).startsWith("ff_oat_");
    rpc(access, PING).andExpect(status().isOk());
    mvc.perform(get("/api/v1/tasks").header("Authorization", "Bearer " + access))
        .andExpect(status().isUnauthorized());
    exchange(code, VERIFIER, REDIRECT, null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_grant"));
    rpc(access, PING).andExpect(status().isUnauthorized());
  }

  @Test
  void should_commitRevocation_when_aSpentRefreshTokenIsRefused() throws Exception {
    UUID owner = user();
    JsonNode initial = tokens(exchange(code(owner), VERIFIER, REDIRECT, null));
    String refresh = initial.path("refresh_token").asString();
    assertThat(refresh).startsWith("ff_ort_");
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM oauth_tokens WHERE token_hash = ?",
                Long.class,
                HexDigest.sha256Hex(refresh)))
        .isEqualTo(1L);
    refresh(refresh, ORIGIN + "/wrong", null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_target"));
    refresh(refresh, null, "write")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_scope"));
    JsonNode rotated = tokens(refresh(refresh, null, "offline_access"));
    String live = rotated.path("access_token").asString();
    assertThat(rotated.path("refresh_token").asString()).isNotEqualTo(refresh);
    assertThat(rotated.path("scope").asString()).isEqualTo("read");
    rpc(initial.path("access_token").asString(), PING).andExpect(status().isOk());
    rpc(live, PING).andExpect(status().isOk());
    refresh(refresh, null, null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_grant"));
    rpc(live, PING)
        .andExpect(status().isUnauthorized())
        .andExpect(header().string("WWW-Authenticate", CHALLENGE));
    refresh(rotated.path("refresh_token").asString(), null, null)
        .andExpect(status().isBadRequest());
  }

  @Test
  void should_refuseExpiredAndWrongAudienceTokens_when_authenticatingMcp() throws Exception {
    var first = tokens(exchange(code(user()), VERIFIER, REDIRECT, null));
    var second = tokens(exchange(code(user()), VERIFIER, REDIRECT, null));
    String wrongResource = first.path("access_token").asString();
    String expired = second.path("access_token").asString();
    jdbc.update(
        "UPDATE oauth_grants SET resource = ? WHERE id = (SELECT grant_id FROM oauth_tokens WHERE token_hash = ?)",
        ORIGIN + "/other",
        HexDigest.sha256Hex(wrongResource));
    jdbc.update(
        "UPDATE oauth_tokens SET expires_at = ? WHERE token_hash = ?",
        Timestamp.from(Instant.EPOCH),
        HexDigest.sha256Hex(expired));
    rpc(wrongResource, PING).andExpect(status().isUnauthorized());
    rpc(expired, PING).andExpect(status().isUnauthorized());
    rpc(second.path("refresh_token").asString(), PING).andExpect(status().isUnauthorized());
  }

  @Test
  void should_scopeGrantManagementToTheOwner_when_listingAndRevoking() throws Exception {
    UUID owner = user();
    UUID other = user();
    var pair = tokens(exchange(code(owner), VERIFIER, REDIRECT, null));
    String ownerAuth = "Bearer " + session(owner);
    String otherAuth = "Bearer " + session(other);
    var response =
        mvc.perform(get(OAUTH + "/grants").header("Authorization", ownerAuth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].clientName").value("Claude Code"))
            .andReturn()
            .getResponse();
    String id = json.readTree(response.getContentAsByteArray()).get(0).path("id").asString();
    mvc.perform(get(OAUTH + "/grants").header("Authorization", otherAuth))
        .andExpect(jsonPath("$.length()").value(0));
    mvc.perform(delete(OAUTH + "/grants/" + id).header("Authorization", otherAuth))
        .andExpect(status().isNotFound());
    mvc.perform(delete(OAUTH + "/grants/" + id).header("Authorization", ownerAuth))
        .andExpect(status().isNoContent());
    rpc(pair.path("access_token").asString(), PING).andExpect(status().isUnauthorized());
  }

  @Test
  void should_serializeRotationAndRevokeTheGrant_when_twoRefreshesRace() throws Exception {
    var initial = tokens(exchange(code(user()), VERIFIER, REDIRECT, null));
    String raw = initial.path("refresh_token").asString();
    var start = new CountDownLatch(1);
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var first =
          workers.submit(
              () -> {
                start.await();
                return refresh(raw, null, null).andReturn().getResponse().getStatus();
              });
      var second =
          workers.submit(
              () -> {
                start.await();
                return refresh(raw, null, null).andReturn().getResponse().getStatus();
              });
      start.countDown();
      assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 400);
    }
    assertThat(
            jdbc.queryForObject(
                """
        SELECT count(*) FROM oauth_tokens t JOIN oauth_tokens prior
          ON t.grant_id = prior.grant_id AND t.parent_id = prior.id
        WHERE prior.token_hash = ?
        """,
                Long.class,
                HexDigest.sha256Hex(raw)))
        .isEqualTo(2L);
    rpc(initial.path("access_token").asString(), PING).andExpect(status().isUnauthorized());
  }

  @Test
  void should_rateLimitIndependentlyByAddress_when_anOAuthEndpointIsOverBudget() throws Exception {
    String address = "192.0.2.10";
    for (int i = 0; i < 60; i++) {
      mvc.perform(
              get(OAUTH + "/authorize")
                  .with(
                      request -> {
                        request.setRemoteAddr(address);
                        return request;
                      }))
          .andExpect(status().isBadRequest());
    }
    mvc.perform(
            get(OAUTH + "/authorize")
                .with(
                    request -> {
                      request.setRemoteAddr(address);
                      return request;
                    }))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists("Retry-After"));
    for (int i = 0; i < 60; i++) {
      mvc.perform(
              post(OAUTH + "/token")
                  .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                  .with(
                      request -> {
                        request.setRemoteAddr(address);
                        return request;
                      }))
          .andExpect(status().isBadRequest());
    }
    mvc.perform(
            post(OAUTH + "/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .with(
                    request -> {
                      request.setRemoteAddr(address);
                      return request;
                    }))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists("Retry-After"));
    mvc.perform(get(OAUTH + "/authorize")).andExpect(status().isBadRequest());
  }

  @Test
  void should_refuseAmbiguousOrCredentialedExchanges_when_theTokenFormIsInvalid() throws Exception {
    mvc.perform(
            post(OAUTH + "/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .queryParam("grant_type", "authorization_code"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_request"));
    mvc.perform(
            post(OAUTH + "/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .formField("client_id", CODE_CLIENT, CHATGPT))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_request"));
    mvc.perform(
            post(OAUTH + "/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .formField("grant_type", "authorization_code")
                .formField("client_id", CODE_CLIENT)
                .formField("client_secret", "confidential"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.error").value("invalid_client"));
    mvc.perform(post(OAUTH + "/token").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isUnsupportedMediaType());
  }

  @Test
  void should_omitGrants_when_theRefreshHasLapsed() throws Exception {
    UUID owner = user();
    var issued = tokens(exchange(code(owner), VERIFIER, REDIRECT, null));
    String refresh = issued.path("refresh_token").asString();
    jdbc.update(
        "UPDATE oauth_tokens SET expires_at = ? WHERE token_hash = ?",
        Timestamp.from(Instant.EPOCH),
        HexDigest.sha256Hex(refresh));
    refresh(refresh, null, null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_grant"));
    mvc.perform(get(OAUTH + "/grants").header("Authorization", "Bearer " + session(owner)))
        .andExpect(jsonPath("$.length()").value(0));
  }

  @Test
  void should_keepSpentRefreshTokens_when_theirGrantStillHasALiveOne() throws Exception {
    UUID owner = user();
    String first =
        tokens(exchange(code(owner), VERIFIER, REDIRECT, null)).path("refresh_token").asString();
    String second = tokens(refresh(first, null, null)).path("refresh_token").asString();
    jdbc.update(
        "UPDATE oauth_tokens SET expires_at = now() - interval '31 days' WHERE token_hash = ?",
        HexDigest.sha256Hex(first));
    cleanup.sweep();
    // Replaying the stolen first generation must still revoke the grant.
    refresh(first, null, null).andExpect(status().isBadRequest());
    refresh(second, null, null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_grant"));
  }

  @Test
  void should_shareOneBudget_when_aGrantHoldsSeveralAccessTokens() throws Exception {
    JsonNode initial = tokens(exchange(code(user()), VERIFIER, REDIRECT, null));
    String older = initial.path("access_token").asString();
    String newer =
        tokens(refresh(initial.path("refresh_token").asString(), null, null))
            .path("access_token")
            .asString();
    for (int i = 0; i < 30; i++) {
      rpc(older, PING).andExpect(status().isOk());
      rpc(newer, PING).andExpect(status().isOk());
    }
    rpc(older, PING).andExpect(status().isTooManyRequests());
  }

  @Test
  void should_retireExpiredGenerations_when_theSharedTokenSweepRuns() throws Exception {
    UUID owner = user();
    JsonNode issued = tokens(exchange(code(owner), VERIFIER, REDIRECT, null));
    String accessHash = HexDigest.sha256Hex(issued.path("access_token").asString());
    String refreshHash = HexDigest.sha256Hex(issued.path("refresh_token").asString());
    String personalHash = HexDigest.sha256Hex(personal(owner));
    jdbc.update(
        "UPDATE oauth_tokens SET expires_at = now() - interval '8 days' WHERE token_hash IN (?, ?)",
        accessHash,
        refreshHash);
    jdbc.update(
        "UPDATE api_tokens SET expires_at = now() - interval '31 days' WHERE token_hash = ?",
        personalHash);
    cleanup.sweep();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM oauth_tokens WHERE token_hash = ?", Long.class, accessHash))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM oauth_tokens WHERE token_hash = ?", Long.class, refreshHash))
        .isEqualTo(1L);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM api_tokens WHERE token_hash = ?", Long.class, personalHash))
        .isZero();

    jdbc.update(
        "UPDATE oauth_tokens SET expires_at = now() - interval '31 days' WHERE token_hash = ?",
        refreshHash);
    jdbc.update(
        "UPDATE oauth_grants SET created_at = now() - interval '62 days' WHERE user_id = ?", owner);
    cleanup.sweep();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM oauth_grants WHERE user_id = ?", Long.class, owner))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM oauth_tokens WHERE token_hash = ?", Long.class, refreshHash))
        .isZero();
  }

  @Test
  void should_letAGrantChangeTasks_when_theUserAllowsItOnTheConsentPage() throws Exception {
    UUID owner = user();
    String pending = pending();
    describe(owner, pending);
    for (String refused :
        List.of("[]", "[\"tasks:write\"]", "[\"read\",\"runs:write\"]", "[\"read\",\"read\"]")) {
      approve(owner, pending, refused).andExpect(status().isBadRequest());
    }
    var approved =
        approve(owner, pending, "[\"read\",\"tasks:write\"]")
            .andExpect(status().isOk())
            .andReturn()
            .getResponse();
    String location = json.readTree(approved.getContentAsByteArray()).path("redirectTo").asString();
    String code = URI.create(location).getRawQuery().split("&")[0].substring("code=".length());
    JsonNode issued = tokens(exchange(code, VERIFIER, REDIRECT, null));
    assertThat(issued.path("scope").asString()).isEqualTo("read tasks:write");
    JsonNode rotated =
        tokens(refresh(issued.path("refresh_token").asString(), null, "read tasks:write"));
    assertThat(rotated.path("scope").asString()).isEqualTo("read tasks:write");
    tool(rotated.path("access_token").asString(), "preview_new_task", "{\"title\":\"From chat\"}")
        .andExpect(jsonPath("$.result.isError").value(false));
    mvc.perform(get(OAUTH + "/grants").header("Authorization", "Bearer " + session(owner)))
        .andExpect(jsonPath("$[0].scopes[1]").value("tasks:write"));
  }

  @Test
  void should_keepAGrantReadOnly_when_itsClientAsksForTaskWritesOnRefresh() throws Exception {
    UUID owner = user();
    JsonNode issued = tokens(exchange(code(owner), VERIFIER, REDIRECT, null));
    assertThat(issued.path("scope").asString()).isEqualTo("read");
    refresh(issued.path("refresh_token").asString(), null, "read tasks:write")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_scope"));
    JsonNode rotated = tokens(refresh(issued.path("refresh_token").asString(), null, null));
    assertThat(rotated.path("scope").asString()).isEqualTo("read");
    tool(rotated.path("access_token").asString(), "preview_new_task", "{\"title\":\"From chat\"}")
        .andExpect(jsonPath("$.result.isError").value(true));
  }

  private ResultActions authorize(String client, String redirect, String method, String resource)
      throws Exception {
    var request =
        get(OAUTH + "/authorize")
            .param("client_id", client)
            .param("redirect_uri", redirect)
            .param("response_type", "code")
            .param("code_challenge_method", method)
            .param("code_challenge", S256)
            .param("state", "state value")
            .param("scope", "offline_access read");
    if (resource != null) request.param("resource", resource);
    return mvc.perform(request);
  }

  private String pending() throws Exception {
    String redirect =
        authorize(CODE_CLIENT, REDIRECT, "S256", null)
            .andExpect(status().isFound())
            .andReturn()
            .getResponse()
            .getHeader("Location");
    return URI.create(redirect).getQuery().substring("request=".length());
  }

  private void describe(UUID owner, String pending) throws Exception {
    mvc.perform(
            get(OAUTH + "/requests/" + pending).header("Authorization", "Bearer " + session(owner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.clientName").value("Claude Code"))
        .andExpect(jsonPath("$.loopback").value(true))
        .andExpect(jsonPath("$.requestedScopes[0]").value("read"));
  }

  private ResultActions approve(UUID owner, String pending, String scopes) throws Exception {
    return mvc.perform(
        post(OAUTH + "/requests/" + pending + "/approve")
            .header("Authorization", "Bearer " + session(owner))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"scopes\":" + scopes + "}"));
  }

  private String code(UUID owner) throws Exception {
    String pending = pending();
    describe(owner, pending);
    var approved =
        approve(owner, pending, "[\"read\"]").andExpect(status().isOk()).andReturn().getResponse();
    String redirect = json.readTree(approved.getContentAsByteArray()).path("redirectTo").asString();
    assertThat(redirect)
        .startsWith(REDIRECT + "?code=")
        .contains("iss=https%3A%2F%2Ffocusflow.example");
    assertThat(approve(owner, pending, "[\"read\"]").andReturn().getResponse().getStatus())
        .isEqualTo(404);
    return URI.create(redirect).getRawQuery().split("&")[0].substring("code=".length());
  }

  private ResultActions exchange(String code, String verifier, String redirect, String resource)
      throws Exception {
    return form(
        Map.of(
            "grant_type",
            "authorization_code",
            "code",
            code,
            "code_verifier",
            verifier,
            "redirect_uri",
            redirect),
        resource,
        null);
  }

  private ResultActions refresh(String token, String resource, String scope) throws Exception {
    return form(Map.of("grant_type", "refresh_token", "refresh_token", token), resource, scope);
  }

  private ResultActions form(Map<String, String> values, String resource, String scope)
      throws Exception {
    var request =
        post(OAUTH + "/token")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .formField("client_id", CODE_CLIENT);
    values.forEach((key, value) -> request.formField(key, value));
    if (resource != null) request.formField("resource", resource);
    if (scope != null) request.formField("scope", scope);
    return mvc.perform(request);
  }

  private JsonNode tokens(ResultActions request) throws Exception {
    return json.readTree(
        request
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andReturn()
            .getResponse()
            .getContentAsByteArray());
  }
}
