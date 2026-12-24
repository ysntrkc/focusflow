package dev.ysntrkc.focusflow.assistants;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import dev.ysntrkc.focusflow.AbstractIntegrationTest;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.security.JwtService;
import dev.ysntrkc.focusflow.user.Role;
import tools.jackson.databind.ObjectMapper;

public abstract class AssistantIntegrationTest extends AbstractIntegrationTest {
  protected static final String TOKENS = "/api/v1/api-tokens";
  protected static final String MCP = "/mcp";
  protected static final String ORIGIN = "https://focusflow.example";
  protected static final String CHALLENGE =
      "Bearer resource_metadata=\"" + ORIGIN + "/.well-known/oauth-protected-resource/mcp\"";
  protected static final String PING =
      """
      {"jsonrpc":"2.0","id":1,"method":"ping"}
      """;

  @Autowired protected MockMvc mvc;
  @Autowired protected JdbcTemplate jdbc;
  @Autowired protected JwtService jwt;
  @Autowired protected ObjectMapper json;

  protected ResultActions create(UUID user, int days) throws Exception {
    return mvc.perform(
        post(TOKENS)
            .header("Authorization", "Bearer " + session(user))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Assistant\",\"expiresInDays\":" + days + "}"));
  }

  protected String personal(UUID owner) throws Exception {
    return json.readTree(
            create(owner, 30)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsByteArray())
        .path("token")
        .asString();
  }

  protected ResultActions createScoped(UUID owner, String scopes) throws Exception {
    return mvc.perform(
        post(TOKENS)
            .header("Authorization", "Bearer " + session(owner))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Writer\",\"expiresInDays\":30,\"scopes\":" + scopes + "}"));
  }

  protected String writer(UUID owner) throws Exception {
    return json.readTree(
            createScoped(owner, "[\"read\",\"tasks:write\"]")
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsByteArray())
        .path("token")
        .asString();
  }

  protected ResultActions rpc(String token, String body) throws Exception {
    return postMcp(token, body, "Accept", "application/json");
  }

  protected ResultActions postMcp(String token, String body, String header, String value)
      throws Exception {
    return mvc.perform(
        post(MCP)
            .header("Authorization", "Bearer " + token)
            .header(header, value)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  protected ResultActions tool(String token, String name, String args) throws Exception {
    return rpc(
        token,
        """
        {"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"%s","arguments":%s}}
        """
            .formatted(name, args));
  }

  protected UUID user() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, display_name, password_hash, role) VALUES (?, ?, ?, ?, ?)",
        id,
        id + "@example.com",
        "Assistant tester",
        "unused",
        "USER");
    return id;
  }

  protected String session(UUID user) {
    return jwt.issueAccessToken(user, user + "@example.com", Role.USER, UuidV7.generate());
  }
}
