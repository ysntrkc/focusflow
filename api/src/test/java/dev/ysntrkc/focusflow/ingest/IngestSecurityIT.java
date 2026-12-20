package dev.ysntrkc.focusflow.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import dev.ysntrkc.focusflow.assistants.AssistantIntegrationTest;
import dev.ysntrkc.focusflow.common.UuidV7;

class IngestSecurityIT extends AssistantIntegrationTest {
  private static final String INGEST_RUNS = "/api/v1/ingest/runs/";
  private static final String INGEST_WORDS = "/api/v1/ingest/word-counts";

  @Test
  void should_createScopedPersonalTokensAndRejectWriteOnlyTokenOnMcp_when_enforcingScopes()
      throws Exception {
    UUID owner = user();

    // Invalid or empty scopes -> 400
    createScoped(owner, 30, List.of()).andExpect(status().isBadRequest());
    createScoped(owner, 30, List.of("admin")).andExpect(status().isBadRequest());

    // Write-only token succeeds on create and lists its scopes
    var created =
        json.readTree(
            createScoped(owner, 30, List.of("runs:write", "words:write"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.scopes[0]").value("runs:write"))
                .andExpect(jsonPath("$.scopes[1]").value("words:write"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray());
    String writeOnly = created.path("token").asString();

    mvc.perform(get(TOKENS).header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].scopes[0]").value("runs:write"))
        .andExpect(jsonPath("$[0].scopes[1]").value("words:write"));

    // Write-only token on /mcp -> 403 with WWW-Authenticate insufficient_scope
    rpc(writeOnly, PING)
        .andExpect(status().isForbidden())
        .andExpect(
            header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"insufficient_scope\""));

    // Personal token still refused on general /api/** endpoints
    mvc.perform(get("/api/v1/tasks").header(HttpHeaders.AUTHORIZATION, "Bearer " + writeOnly))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void should_enforceIngestChainOrderAuthScopesAndRouteAllowlist_when_callingIngest()
      throws Exception {
    UUID owner = user();
    String jwtToken = session(owner);
    String readOnly = personalScoped(owner, List.of("read"));
    String runsToken = personalScoped(owner, List.of("runs:write"));
    String wordsToken = personalScoped(owner, List.of("words:write"));
    UUID runId = UuidV7.generate();

    // Missing token -> 401
    mvc.perform(
            put(INGEST_RUNS + runId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"exp\",\"status\":\"RUNNING\"}"))
        .andExpect(status().isUnauthorized());

    // JWT refused by ingest chain (never falls through to general chain)
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"exp\",\"status\":\"RUNNING\"}"))
        .andExpect(status().isUnauthorized());

    // OAuth token format refused by ingest chain
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer ff_oat_" + "A".repeat(43))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"exp\",\"status\":\"RUNNING\"}"))
        .andExpect(status().isUnauthorized());

    // Missing scope -> 403
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + readOnly)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"exp\",\"status\":\"RUNNING\"}"))
        .andExpect(status().isForbidden());
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wordsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"exp\",\"status\":\"RUNNING\"}"))
        .andExpect(status().isForbidden());
    mvc.perform(
            post(INGEST_WORDS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"words\":100}"))
        .andExpect(status().isForbidden());

    // Unlisted route or method under /api/v1/ingest/** -> 404
    mvc.perform(
            get("/api/v1/ingest/unknown").header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken))
        .andExpect(status().isNotFound());
    mvc.perform(get(INGEST_WORDS).header(HttpHeaders.AUTHORIZATION, "Bearer " + wordsToken))
        .andExpect(status().isNotFound());

    // Body > 64 KiB -> 413
    String oversized =
        "{\"name\":\"exp\",\"status\":\"RUNNING\",\"note\":\"" + "x".repeat(66_000) + "\"}";
    mvc.perform(
            put(INGEST_RUNS + runId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(oversized))
        .andExpect(status().is(413));
  }

  @Test
  void should_enforceIngestRateLimits_when_exceedingFailedAuthOrTokenBudget() throws Exception {
    UUID owner = user();
    String runsToken = personalScoped(owner, List.of("runs:write"));
    String badToken = "ff_pat_" + "Z".repeat(43);
    UUID runId = UuidV7.generate();

    // 30 failed authentications per minute per address
    for (int i = 0; i < 30; i++) {
      mvc.perform(
              put(INGEST_RUNS + runId)
                  .with(
                      req -> {
                        req.setRemoteAddr("10.0.5.1");
                        return req;
                      })
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + badToken)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"name\":\"exp\",\"status\":\"RUNNING\"}"))
          .andExpect(status().isUnauthorized());
    }
    mvc.perform(
            put(INGEST_RUNS + runId)
                .with(
                    req -> {
                      req.setRemoteAddr("10.0.5.1");
                      return req;
                    })
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + badToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"exp\",\"status\":\"RUNNING\"}"))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists(HttpHeaders.RETRY_AFTER));

    // 120 requests per minute per token
    String limited = personalScoped(owner, List.of("runs:write"));
    for (int i = 0; i < 120; i++) {
      int code =
          mvc.perform(
                  post(INGEST_RUNS + runId + "/heartbeat")
                      .with(
                          req -> {
                            req.setRemoteAddr("10.0.5.2");
                            return req;
                          })
                      .header(HttpHeaders.AUTHORIZATION, "Bearer " + limited))
              .andReturn()
              .getResponse()
              .getStatus();
      assertThat(code).isNotEqualTo(429);
    }
    mvc.perform(
            post(INGEST_RUNS + runId + "/heartbeat")
                .with(
                    req -> {
                      req.setRemoteAddr("10.0.5.2");
                      return req;
                    })
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + limited))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists(HttpHeaders.RETRY_AFTER));

    // A different token from another address is unaffected
    int otherCode =
        mvc.perform(
                post(INGEST_RUNS + runId + "/heartbeat")
                    .with(
                        req -> {
                          req.setRemoteAddr("10.0.5.3");
                          return req;
                        })
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + runsToken))
            .andReturn()
            .getResponse()
            .getStatus();
    assertThat(otherCode).isNotEqualTo(429);
  }

  private org.springframework.test.web.servlet.ResultActions createScoped(
      UUID owner, int days, List<String> scopes) throws Exception {
    return mvc.perform(
        post(TOKENS)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + session(owner))
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                json.writeValueAsString(
                    Map.of("name", "Scoped", "expiresInDays", days, "scopes", scopes))));
  }

  private String personalScoped(UUID owner, List<String> scopes) throws Exception {
    return json.readTree(
            createScoped(owner, 30, scopes)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsByteArray())
        .path("token")
        .asString();
  }
}
