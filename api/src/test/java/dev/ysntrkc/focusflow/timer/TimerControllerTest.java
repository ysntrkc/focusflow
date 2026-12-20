package dev.ysntrkc.focusflow.timer;

import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.BEARER;
import static dev.ysntrkc.focusflow.fixture.ApiSecurityFixtures.signIn;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.config.WithApiSecurity;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.DurationRequiredException;
import dev.ysntrkc.focusflow.exception.FlowDurationException;
import dev.ysntrkc.focusflow.exception.FlowExtendException;
import dev.ysntrkc.focusflow.exception.OfflineSyncRejectedException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.security.JwtService;
import tools.jackson.databind.ObjectMapper;

@WebMvcTest({TimerController.class, EventController.class})
@WithApiSecurity
class TimerControllerTest {
  private static final String COMMANDS = "/api/v1/timer/commands";
  private static final String EVENTS = "/api/v1/events";
  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper mapper;
  @MockitoBean private TimerService timer;
  @MockitoBean private OfflineSyncService offline;
  @MockitoBean private EventBroadcaster events;
  @MockitoBean private JwtService jwt;

  @Test
  void should_sendTheSnapshotInProblemDetails_when_theTimerVersionConflicts() throws Exception {
    // Given
    var user = signIn(jwt);
    var snapshot = TimerState.initial().snapshot(Instant.parse("2026-12-15T09:00:00Z"));
    given(timer.command(eq(user), any()))
        .willThrow(new ConflictException("Stale timer", Map.of("snapshot", snapshot)));

    // When / Then
    mvc.perform(
            post(COMMANDS)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
            {"type":"DISCARD","expectedVersion":1,"commandId":"%s"}
            """
                        .formatted(UuidV7.generate())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.snapshot.version").value(0));
  }

  @Test
  void should_returnUnprocessableWithValidationCodes_when_flowOrTimedDurationRulesFail()
      throws Exception {
    // Given
    var user = signIn(jwt);
    given(timer.command(eq(user), any()))
        .willThrow(new DurationRequiredException("Duration is required"))
        .willThrow(new FlowDurationException("Flow mode does not accept a duration"))
        .willThrow(new FlowExtendException("Flow sessions cannot be extended"));

    // When / Then
    mvc.perform(
            post(COMMANDS)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
            {"type":"START","phase":"FOCUS","expectedVersion":0,"commandId":"%s","sessionId":"%s"}
            """
                        .formatted(UuidV7.generate(), UuidV7.generate())))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.code").value("DURATION_REQUIRED"));
    mvc.perform(
            post(COMMANDS)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
            {"type":"START","phase":"FOCUS","mode":"FLOW","durationSeconds":1500,"expectedVersion":0,"commandId":"%s","sessionId":"%s"}
            """
                        .formatted(UuidV7.generate(), UuidV7.generate())))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.code").value("FLOW_DURATION"));
    mvc.perform(
            post(COMMANDS)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
            {"type":"EXTEND","extendSeconds":300,"expectedVersion":1,"commandId":"%s"}
            """
                        .formatted(UuidV7.generate())))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.code").value("FLOW_EXTEND"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"sessionId", "from", "to"})
  void should_requireTheSessionAndBothInstants_when_excluding(String missingField)
      throws Exception {
    signIn(jwt);
    var fields =
        new HashMap<String, Object>(
            Map.of(
                "sessionId", UuidV7.generate().toString(),
                "from", "2026-12-15T09:00:00Z",
                "to", "2026-12-15T09:01:00Z"));
    fields.remove(missingField);
    fields.put("commandId", UuidV7.generate());
    fields.put("type", "EXCLUDE");
    fields.put("expectedVersion", 1);
    mvc.perform(
            post(COMMANDS)
                .header("Authorization", BEARER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(fields)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value(missingField));
  }

  @Test
  void should_hideForeignTasks_when_switchingAttribution() throws Exception {
    // Given
    var user = signIn(jwt);
    given(timer.command(eq(user), any())).willThrow(new ResourceNotFoundException("No such task"));

    // When / Then
    mvc.perform(
            post(COMMANDS)
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content(
                    """
            {"type":"SWITCH_TASK","expectedVersion":1,"commandId":"%s","taskId":"%s"}
            """
                        .formatted(UuidV7.generate(), UuidV7.generate())))
        .andExpect(status().isNotFound());
  }

  @Test
  void should_requireBearerAndReturnNoContent_when_recordingPresence() throws Exception {
    signIn(jwt);
    mvc.perform(post("/api/v1/timer/presence")).andExpect(status().isUnauthorized());
    mvc.perform(post("/api/v1/timer/presence").header("Authorization", BEARER))
        .andExpect(status().isNoContent());
  }

  @Test
  void should_returnTheResultAndSnapshot_when_syncingOffline() throws Exception {
    var user = signIn(jwt);
    var snapshot = TimerState.initial().snapshot(Instant.parse("2026-12-15T09:00:00Z"));
    given(offline.sync(eq(user), any()))
        .willReturn(new OfflineSyncResponse(snapshot, OfflineSyncResponse.Result.ADOPTED))
        .willThrow(new OfflineSyncRejectedException("Invalid offline times"));

    var request =
        post("/api/v1/timer/offline-sync")
            .header("Authorization", BEARER)
            .contentType("application/json")
            .content("{}");
    mvc.perform(request)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("ADOPTED"));
    mvc.perform(request)
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.code").value("OFFLINE_SYNC_REJECTED"));
    mvc.perform(
            post("/api/v1/timer/offline-sync")
                .header("Authorization", BEARER)
                .contentType("application/json")
                .content("{"))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.code").value("OFFLINE_SYNC_REJECTED"));
  }

  @Test
  void should_requireBearerOnConnect_when_openingTheEventStream() throws Exception {
    // Given
    var user = signIn(jwt);
    given(events.open(eq(user), any(), any(), any())).willReturn(new SseEmitter());

    // When / Then
    mvc.perform(get(EVENTS).accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(status().isUnauthorized());
    mvc.perform(get(EVENTS).accept(MediaType.TEXT_EVENT_STREAM).header("Authorization", BEARER))
        .andExpect(status().isOk())
        .andExpect(request().asyncStarted());
  }
}
