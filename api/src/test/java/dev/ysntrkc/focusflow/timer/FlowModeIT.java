package dev.ysntrkc.focusflow.timer;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.AbstractIntegrationTest;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.security.JwtService;
import dev.ysntrkc.focusflow.user.Role;

class FlowModeIT extends AbstractIntegrationTest {
  private static final Instant START = Instant.parse("2099-12-15T09:00:00Z");
  private static final AtomicReference<Instant> TIME = new AtomicReference<>(START);

  @TestBean(name = "clock")
  private Clock clock;

  static Clock clock() {
    return ((InstantSource) TIME::get).withZone(ZoneOffset.UTC);
  }

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwt;

  private UUID userId;

  @BeforeEach
  void setUp() {
    TIME.set(START);
    userId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name, role) VALUES (?, ?, 'hash', 'User', 'USER')",
        userId,
        userId + "@example.com");
    jdbc.update("INSERT INTO user_settings (user_id) VALUES (?)", userId);
  }

  private String bearer() {
    return "Bearer "
        + jwt.issueAccessToken(userId, userId + "@example.com", Role.USER, UUID.randomUUID());
  }

  @Test
  void should_completeFlowWithSuggestedBreakAndAllowRatingAndDistractionsPatch() throws Exception {
    UUID sessionId = UuidV7.generate();
    mvc.perform(
            post("/api/v1/timer/commands")
                .header("Authorization", bearer())
                .contentType("application/json")
                .content(
                    """
                    {"commandId":"%s","type":"START","expectedVersion":0,"sessionId":"%s","phase":"FOCUS","mode":"FLOW"}
                    """
                        .formatted(UuidV7.generate(), sessionId)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.mode").value("FLOW"))
        .andExpect(jsonPath("$.endsAt").value("2099-12-15T12:00:00Z"));

    TIME.set(START.plusSeconds(3000)); // 50 minutes
    mvc.perform(
            post("/api/v1/timer/commands")
                .header("Authorization", bearer())
                .contentType("application/json")
                .content(
                    """
                    {"commandId":"%s","type":"FINISH","expectedVersion":1}
                    """
                        .formatted(UuidV7.generate())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("IDLE"))
        .andExpect(jsonPath("$.mode").value("TIMED"))
        .andExpect(jsonPath("$.suggestedNextPhase").value("SHORT_BREAK"))
        .andExpect(jsonPath("$.suggestedBreakSeconds").value(600));

    mvc.perform(get("/api/v1/sessions/" + sessionId).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.outcome").value("COMPLETED"))
        .andExpect(jsonPath("$.mode").value("FLOW"))
        .andExpect(jsonPath("$.rating").isEmpty())
        .andExpect(jsonPath("$.distractions").isEmpty());

    // Patch rating and distractions.
    mvc.perform(
            patch("/api/v1/sessions/" + sessionId)
                .header("Authorization", bearer())
                .header("If-Match", "0")
                .contentType("application/json")
                .content("{\"rating\":4,\"distractions\":2}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rating").value(4))
        .andExpect(jsonPath("$.distractions").value(2));

    // Reject out-of-range rating and distractions.
    mvc.perform(
            patch("/api/v1/sessions/" + sessionId)
                .header("Authorization", bearer())
                .header("If-Match", "1")
                .contentType("application/json")
                .content("{\"rating\":6}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("rating"));
    mvc.perform(
            patch("/api/v1/sessions/" + sessionId)
                .header("Authorization", bearer())
                .header("If-Match", "1")
                .contentType("application/json")
                .content("{\"distractions\":100}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("distractions"));
  }

  @Test
  void should_autoCompleteFlowAtCapWithLastCommandCutoffEvenWithPresencePings() throws Exception {
    UUID sessionId = UuidV7.generate();
    mvc.perform(
            post("/api/v1/timer/commands")
                .header("Authorization", bearer())
                .contentType("application/json")
                .content(
                    """
                    {"commandId":"%s","type":"START","expectedVersion":0,"sessionId":"%s","phase":"FOCUS","mode":"FLOW"}
                    """
                        .formatted(UuidV7.generate(), sessionId)))
        .andExpect(status().isOk());

    TIME.set(START.plusSeconds(10_740)); // 1 minute before cap: presence ping arrives
    mvc.perform(post("/api/v1/timer/presence").header("Authorization", bearer()))
        .andExpect(status().isNoContent());

    TIME.set(START.plusSeconds(10_800)); // 3h cap reached
    mvc.perform(get("/api/v1/timer").header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("IDLE"))
        .andExpect(jsonPath("$.suggestedBreakSeconds").value(1800))
        .andExpect(jsonPath("$.lastCompletedSessionId").value(sessionId.toString()));

    mvc.perform(get("/api/v1/sessions/" + sessionId).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.outcome").value("AUTO_COMPLETED"))
        .andExpect(jsonPath("$.mode").value("FLOW"))
        .andExpect(jsonPath("$.attendedUntil").value(START.toString()));
  }

  @Test
  void should_storeSeparately_when_offlineUploadOmitsModeForServerFlowSession() throws Exception {
    UUID sessionId = UuidV7.generate();
    mvc.perform(
            post("/api/v1/timer/commands")
                .header("Authorization", bearer())
                .contentType("application/json")
                .content(
                    """
                    {"commandId":"%s","type":"START","expectedVersion":0,"sessionId":"%s","phase":"FOCUS","mode":"FLOW"}
                    """
                        .formatted(UuidV7.generate(), sessionId)))
        .andExpect(status().isOk());

    TIME.set(START.plusSeconds(600));
    // Older client uploads without `mode` for the server's active FLOW session -> stored
    // separately.
    mvc.perform(
            post("/api/v1/timer/offline-sync")
                .header("Authorization", bearer())
                .contentType("application/json")
                .content(
                    """
                    {
                      "syncId": "%s",
                      "baseVersion": 1,
                      "appliedCommandIds": [],
                      "deviceNow": "%s",
                      "sessions": [
                        {
                          "id": "%s",
                          "startedAt": "%s",
                          "endedAt": "%s",
                          "outcome": "INTERRUPTED",
                          "intent": null,
                          "segments": [{"taskId": null, "startedAt": "%s", "endedAt": "%s"}]
                        }
                      ],
                      "live": {
                        "status": "IDLE",
                        "phase": "FOCUS",
                        "sessionId": null,
                        "taskId": null,
                        "startedAt": null,
                        "endsAt": null,
                        "pausedRemainingSeconds": null,
                        "pausedRemainingMillis": null,
                        "segments": [],
                        "segmentStartedAt": null,
                        "intent": null,
                        "longBreakEvery": null,
                        "cycleIndex": 1,
                        "suggestedNextPhase": "SHORT_BREAK"
                      }
                    }
                    """
                        .formatted(
                            UuidV7.generate(),
                            START.plusSeconds(600),
                            sessionId,
                            START,
                            START.plusSeconds(600),
                            START,
                            START.plusSeconds(600))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("STORED_SEPARATELY"))
        .andExpect(jsonPath("$.snapshot.status").value("RUNNING"))
        .andExpect(jsonPath("$.snapshot.mode").value("FLOW"));
  }
}
