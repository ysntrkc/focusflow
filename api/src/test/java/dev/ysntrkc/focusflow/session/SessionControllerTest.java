package dev.ysntrkc.focusflow.session;

import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.BEARER;
import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.signIn;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.security.JwtService;
import dev.ysntrkc.focusflow.timer.TimerMode;

@WebMvcTest(SessionController.class)
@WithApiSecurity
class SessionControllerTest {
  private static final String PATH = "/api/v1/sessions";
  @Autowired private MockMvc mvc;
  @MockitoBean private SessionService sessions;
  @MockitoBean private JwtService jwt;

  @Test
  void should_requireBothWindowBounds_when_listingHistory() throws Exception {
    // Given
    var user = signIn(jwt);
    var from = Instant.parse("2026-12-15T09:00:00Z");
    var to = from.plusSeconds(3600);
    given(sessions.list(user, from, to)).willReturn(List.of());

    // When / Then
    mvc.perform(get(PATH).header("Authorization", BEARER).param("from", from.toString()))
        .andExpect(status().isBadRequest());
    mvc.perform(
            get(PATH)
                .header("Authorization", BEARER)
                .param("from", from.toString())
                .param("to", to.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isEmpty());
  }

  @Test
  void should_returnSessionOrNotFound_when_gettingById() throws Exception {
    var user = signIn(jwt);
    var id = UuidV7.generate();
    var missing = UuidV7.generate();
    var started = Instant.parse("2026-12-15T09:00:00Z");
    var ended = started.plusSeconds(120);
    given(sessions.get(user, id))
        .willReturn(
            new SessionResponse(
                id,
                started,
                ended,
                SessionOutcome.COMPLETED,
                TimerMode.TIMED,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                SessionSource.LIVE,
                120,
                List.of(new SegmentResponse(null, started, ended)),
                3));
    given(sessions.get(user, missing)).willThrow(new ResourceNotFoundException("No such session"));

    mvc.perform(get(PATH + "/" + id).header("Authorization", BEARER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(id.toString()))
        .andExpect(jsonPath("$.version").value(3))
        .andExpect(jsonPath("$.source").value("LIVE"));
    mvc.perform(get(PATH + "/" + missing).header("Authorization", BEARER))
        .andExpect(status().isNotFound());
  }

  @Test
  void should_returnTheServerVersion_when_editingWithAStaleVersion() throws Exception {
    // Given
    var user = signIn(jwt);
    var id = UuidV7.generate();
    given(sessions.update(eq(user), eq(id), eq("1"), any()))
        .willThrow(
            new ConflictException("The resource version has changed", Map.of("serverVersion", 2)));

    // When / Then
    mvc.perform(
            patch(PATH + "/" + id)
                .header("Authorization", BEARER)
                .header("If-Match", "1")
                .contentType("application/json")
                .content("{\"resumeNote\":\"Continue here\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(2));
  }

  @Test
  void should_requireSessionTimesAndSegments_when_creatingManualHistory() throws Exception {
    var user = signIn(jwt);
    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content("{}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
            {"id":"%s","startedAt":"2026-12-15T09:00:00Z","endedAt":"2026-12-15T09:02:00Z",
             "segments":[{"startedAt":"2026-12-15T09:00:00Z","endedAt":"2026-12-15T09:02:00Z"}]}
            """
                        .formatted(UuidV7.generate())))
        .andExpect(status().isCreated());
    given(sessions.create(eq(user), any()))
        .willThrow(new ResourceNotFoundException("No such task"));
    mvc.perform(
            post(PATH)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
            {"id":"%s","startedAt":"2026-12-15T09:00:00Z","endedAt":"2026-12-15T09:02:00Z",
             "segments":[{"taskId":"%s","startedAt":"2026-12-15T09:00:00Z",
                          "endedAt":"2026-12-15T09:02:00Z"}]}
            """
                        .formatted(UuidV7.generate(), UuidV7.generate())))
        .andExpect(status().isNotFound());
  }

  @Test
  void should_requireAVersionAndHideForeignSessions_when_trimming() throws Exception {
    var user = signIn(jwt);
    var id = UuidV7.generate();
    var path = PATH + "/" + id + "/trim";
    willThrow(new ResourceNotFoundException("No such session")).given(sessions).trim(user, id, "0");
    willThrow(new ConflictException("The resource version has changed", Map.of("serverVersion", 1)))
        .given(sessions)
        .trim(user, id, "2");
    mvc.perform(post(path).header("Authorization", BEARER)).andExpect(status().isBadRequest());
    mvc.perform(post(path).header("Authorization", BEARER).header("If-Match", "0"))
        .andExpect(status().isNotFound());
    mvc.perform(post(path).header("Authorization", BEARER).header("If-Match", "1"))
        .andExpect(status().isNoContent());
    mvc.perform(post(path).header("Authorization", BEARER).header("If-Match", "2"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(1));
  }

  @Test
  void should_requireRangeAndVersion_when_excludingSessionTime() throws Exception {
    var user = signIn(jwt);
    var id = UuidV7.generate();
    var path = PATH + "/" + id + "/exclude";
    var body =
        """
        {"from":"2026-12-15T09:00:00Z","to":"2026-12-15T09:01:00Z"}
        """;
    mvc.perform(
            post(path)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(body))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post(path)
                .header("Authorization", BEARER)
                .header("If-Match", "0")
                .contentType("application/json")
                .content(
                    """
                {"from":"2026-12-15T09:00:00Z"}
                """))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post(path)
                .header("Authorization", BEARER)
                .header("If-Match", "2")
                .contentType("application/json")
                .content(body))
        .andExpect(status().isNoContent());
    then(sessions)
        .should()
        .exclude(
            user,
            id,
            "2",
            new ExcludeSessionRequest(
                Instant.parse("2026-12-15T09:00:00Z"), Instant.parse("2026-12-15T09:01:00Z")));
  }

  @Test
  void should_requireAVersionAndAction_when_resolvingAnOverlap() throws Exception {
    var user = signIn(jwt);
    var id = UuidV7.generate();
    var path = PATH + "/" + id + "/resolve";
    willThrow(new ConflictException("Timer still overlaps"))
        .given(sessions)
        .resolve(
            user,
            id,
            "0",
            new ResolveSessionRequest(ResolveSessionRequest.Action.KEEP),
            Language.TR);
    willThrow(new ResourceNotFoundException("No such session"))
        .given(sessions)
        .resolve(
            user,
            id,
            "1",
            new ResolveSessionRequest(ResolveSessionRequest.Action.KEEP),
            Language.TR);
    mvc.perform(
            post(path)
                .header("Authorization", BEARER)
                .header("If-Match", "0")
                .contentType("application/json")
                .content("{}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post(path)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content("{\"action\":\"KEEP\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post(path)
                .header("Authorization", BEARER)
                .header("If-Match", "0")
                .contentType("application/json")
                .content("{\"action\":\"KEEP\"}"))
        .andExpect(status().isConflict());
    mvc.perform(
            post(path)
                .header("Authorization", BEARER)
                .header("If-Match", "1")
                .contentType("application/json")
                .content("{\"action\":\"KEEP\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(
            post(path)
                .header("Authorization", BEARER)
                .header("If-Match", "0")
                .contentType("application/json")
                .content("{\"action\":\"DISCARD\"}"))
        .andExpect(status().isNoContent());
  }

  @Test
  void should_hideForeignSessions_when_deletingHistory() throws Exception {
    // Given
    var user = signIn(jwt);
    var id = UuidV7.generate();
    willThrow(new ResourceNotFoundException("No such session"))
        .given(sessions)
        .delete(user, id, "0");

    // When / Then
    mvc.perform(delete(PATH + "/" + id).header("Authorization", BEARER).header("If-Match", "0"))
        .andExpect(status().isNotFound());
  }
}
