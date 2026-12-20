package dev.ysntrkc.focusflow.assistants;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;

import dev.ysntrkc.focusflow.common.HexDigest;

class AssistantsIT extends AssistantIntegrationTest {
  @Test
  void should_publishMetadata_when_discoveringMcp() throws Exception {
    mvc.perform(get("/.well-known/oauth-authorization-server"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.issuer").value(ORIGIN))
        .andExpect(jsonPath("$.client_id_metadata_document_supported").value(true))
        .andExpect(jsonPath("$.authorization_response_iss_parameter_supported").value(true))
        .andExpect(jsonPath("$.token_endpoint_auth_methods_supported[0]").value("none"))
        .andExpect(jsonPath("$.code_challenge_methods_supported[0]").value("S256"));
    for (String suffix : new String[] {"", "/mcp"}) {
      mvc.perform(get("/.well-known/oauth-protected-resource" + suffix))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.resource").value(ORIGIN + MCP))
          .andExpect(jsonPath("$.authorization_servers[0]").value(ORIGIN));
    }
  }

  @Test
  void should_enforceAudience_when_usingTheWrongBearer() throws Exception {
    UUID owner = user();
    rpc(session(owner), PING)
        .andExpect(status().isUnauthorized())
        .andExpect(header().string("WWW-Authenticate", CHALLENGE));
    for (String token : new String[] {personal(owner), "ff_oat_unrecognized"}) {
      mvc.perform(get("/api/v1/tasks").header("Authorization", "Bearer " + token))
          .andExpect(status().isUnauthorized());
    }
  }

  @Test
  void should_exposeTheRawTokenOnce_when_managingPersonalTokens() throws Exception {
    UUID owner = user();
    var created =
        json.readTree(
            create(owner, 30)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsByteArray());
    String token = created.path("token").asString();
    String id = created.path("id").asString();
    assertThat(token).startsWith("ff_pat_");
    assertThat(
            jdbc.queryForObject(
                "SELECT token_hash FROM api_tokens WHERE id = ?",
                String.class,
                UUID.fromString(id)))
        .isEqualTo(HexDigest.sha256Hex(token));
    rpc(token, PING).andExpect(status().isOk());
    var firstTouch =
        jdbc.queryForObject(
            "SELECT last_used_at FROM api_tokens WHERE id = ?",
            Timestamp.class,
            UUID.fromString(id));
    rpc(token, PING).andExpect(status().isOk());
    assertThat(
            jdbc.queryForObject(
                "SELECT last_used_at FROM api_tokens WHERE id = ?",
                Timestamp.class,
                UUID.fromString(id)))
        .isEqualTo(firstTouch);
    mvc.perform(get(TOKENS).header("Authorization", "Bearer " + session(owner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(id))
        .andExpect(jsonPath("$[0].token").doesNotExist());
    mvc.perform(delete(TOKENS + "/" + id).header("Authorization", "Bearer " + session(user())))
        .andExpect(status().isNotFound());
    mvc.perform(delete(TOKENS + "/" + id).header("Authorization", "Bearer " + session(owner)))
        .andExpect(status().isNoContent());
    rpc(token, PING)
        .andExpect(status().isUnauthorized())
        .andExpect(header().string("WWW-Authenticate", CHALLENGE));
  }

  @Test
  void should_freeAnActiveSlot_when_aPersonalTokenExpires() throws Exception {
    UUID owner = user();
    String token = personal(owner);
    for (int i = 1; i < 10; i++) {
      create(owner, 90).andExpect(status().isCreated());
    }
    create(owner, 365).andExpect(status().isUnprocessableContent());
    jdbc.update(
        "UPDATE api_tokens SET expires_at = ? WHERE token_hash = ?",
        Timestamp.from(Instant.EPOCH),
        HexDigest.sha256Hex(token));
    rpc(token, PING).andExpect(status().isUnauthorized());
    create(owner, 365).andExpect(status().isCreated());
    create(owner, 31).andExpect(status().isBadRequest());
  }

  @Test
  void should_serializePersonalTokenCreation_when_onlyOneActiveSlotRemains() throws Exception {
    UUID owner = user();
    for (int i = 0; i < 9; i++) {
      create(owner, 30).andExpect(status().isCreated());
    }
    var start = new CountDownLatch(1);
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var first =
          workers.submit(
              () -> {
                start.await();
                return create(owner, 30).andReturn().getResponse().getStatus();
              });
      var second =
          workers.submit(
              () -> {
                start.await();
                return create(owner, 30).andReturn().getResponse().getStatus();
              });
      start.countDown();
      assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(201, 422);
    }
  }

  @ParameterizedTest
  @CsvSource({"2025-11-25,2025-11-25", "2025-06-18,2025-06-18", "2025-03-26,2025-11-25"})
  void should_negotiateTheProtocol_when_initializing(String requested, String expected)
      throws Exception {
    rpc(
            personal(user()),
            """
        {"jsonrpc":"2.0","id":"init","method":"initialize","params":{"protocolVersion":"%s"}}
        """
                .formatted(requested))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("init"))
        .andExpect(jsonPath("$.result.protocolVersion").value(expected))
        .andExpect(jsonPath("$.result.serverInfo.name").value("FocusFlow"))
        .andExpect(jsonPath("$.result.capabilities.tools").isMap())
        .andExpect(header().doesNotExist("Mcp-Session-Id"));
  }

  @Test
  void should_applyJsonRpcSemantics_when_receivingMessages() throws Exception {
    String token = personal(user());
    rpc(token, PING).andExpect(status().isOk());
    postMcp(token, PING, "Accept", "text/event-stream")
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
    postMcp(token, PING, "MCP-Protocol-Version", "2025-03-26").andExpect(status().isBadRequest());
    postMcp(token, PING, "MCP-Protocol-Version", "2025-06-18").andExpect(status().isOk());
    for (String body :
        new String[] {
          "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}",
          "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}"
        }) {
      rpc(token, body)
          .andExpect(status().isAccepted())
          .andExpect(content().string(""))
          .andExpect(header().doesNotExist("Content-Type"));
    }
    rpc(token, "[]")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value(-32600));
    rpc(token, "{}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value(-32600));
    rpc(token, PING.replace("ping", "resources/list"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.error.code").value(-32601));
    mvc.perform(
            post(MCP)
                .header("Authorization", "Bearer " + token)
                .header("MCP-Protocol-Version", "2025-11-25", "2025-03-26")
                .contentType(MediaType.APPLICATION_JSON)
                .content(PING))
        .andExpect(status().isBadRequest());
    tool(token, "missing", "{}").andExpect(jsonPath("$.error.code").value(-32602));
    tool(token, "get_task", "{\"taskId\":7}").andExpect(jsonPath("$.result.isError").value(true));
    tool(token, "list_sessions", "{\"from\":\"2026-01-01\",\"to\":\"2026-02-01\"}")
        .andExpect(jsonPath("$.result.isError").value(true));
    rpc(token, PING.replace("ping", "tools/list"))
        .andExpect(jsonPath("$.result.tools.length()").value(8))
        .andExpect(
            jsonPath(
                "$.result.tools[*].inputSchema.type",
                org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("object"))));
    mvc.perform(get(MCP)).andExpect(status().isMethodNotAllowed());
    mvc.perform(delete(MCP)).andExpect(status().isMethodNotAllowed());
  }

  @Test
  void should_refuseAnAddress_when_itKeepsGuessingBearers() throws Exception {
    String guess = "ff_pat_" + "A".repeat(43);
    for (int i = 0; i < 100; i++) {
      mvc.perform(fromAddress("10.0.0.9", guess)).andExpect(status().isUnauthorized());
    }
    mvc.perform(fromAddress("10.0.0.9", guess))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists("Retry-After"));
    mvc.perform(fromAddress("10.0.0.10", personal(user()))).andExpect(status().isOk());
  }

  private static org.springframework.test.web.servlet.RequestBuilder fromAddress(
      String address, String token) {
    return post(MCP)
        .with(
            request -> {
              request.setRemoteAddr(address);
              return request;
            })
        .header("Authorization", "Bearer " + token)
        .contentType(MediaType.APPLICATION_JSON)
        .content(PING);
  }

  @Test
  void should_guardTransport_when_requestsExceedBoundaries() throws Exception {
    String token = personal(user());
    postMcp(token, PING, "Origin", "https://another.example").andExpect(status().isForbidden());
    mvc.perform(
            post(MCP)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.TEXT_PLAIN)
                .content(PING))
        .andExpect(status().isUnsupportedMediaType());
    rpc(token, " ".repeat(1024 * 1024) + PING).andExpect(status().is(413));
    String limited = personal(user());
    for (int i = 0; i < 60; i++) {
      rpc(limited, PING).andExpect(status().isOk());
    }
    rpc(limited, PING)
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists("Retry-After"));
    rpc(token, PING).andExpect(status().isOk());
  }
}
