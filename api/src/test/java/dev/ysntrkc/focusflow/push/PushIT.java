package dev.ysntrkc.focusflow.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import dev.ysntrkc.focusflow.assistants.AssistantIntegrationTest;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.push.FcmClient.Outcome;
import dev.ysntrkc.focusflow.user.Role;

class PushIT extends AssistantIntegrationTest {
  private static final String REGISTRATION = "/api/v1/push/registration";
  @MockitoBean private FcmClient fcm;
  private UUID user;
  private UUID phoneFamily;
  private String phone;
  private String laptop;
  private String fid;

  @BeforeEach
  void signInOnTwoDevices() throws Exception {
    given(fcm.clientConfig())
        .willReturn(Optional.of(new PushConfigResponse("focus-test", "app", "key", "42")));
    given(fcm.send(any(), any())).willReturn(Outcome.SENT);
    user = user();
    phoneFamily = UuidV7.generate();
    phone = device(phoneFamily);
    laptop = device(UuidV7.generate());
    fid = "fid-" + phoneFamily;
    register(phone, fid);
  }

  @Test
  void should_handOutTheProject_when_messagesAreSetUp() throws Exception {
    mvc.perform(get("/api/v1/push").header("Authorization", phone))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projectId").value("focus-test"));

    given(fcm.clientConfig()).willReturn(Optional.empty());
    mvc.perform(get("/api/v1/push").header("Authorization", phone))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/push")).andExpect(status().isUnauthorized());
  }

  @Test
  void should_tellThePhone_when_theTimerStartsOnAnotherDevice() throws Exception {
    start(laptop);

    then(fcm)
        .should(timeout(5_000))
        .send(
            eq(fid),
            argThat(
                message ->
                    message.data().get("active").equals("true")
                        && message.data().get("userId").equals(user.toString())
                        && message.data().get("version").equals("1")
                        && message.ttl().compareTo(Duration.ofMinutes(24)) > 0));
  }

  @Test
  void should_notTellThePhone_when_itStartedTheTimerItself() throws Exception {
    start(phone);

    then(fcm).should(after(500).never()).send(any(), any());
  }

  @Test
  void should_announceTheEndToEveryPhone_when_aPhaseRunsOut() throws Exception {
    UUID session = start(phone);
    jdbc.update(
        """
        UPDATE timer_states SET started_at = started_at - interval '25 minutes',
          segment_started_at = segment_started_at - interval '25 minutes',
          ends_at = ends_at - interval '25 minutes' WHERE user_id = ?
        """,
        user);

    mvc.perform(get("/api/v1/timer").header("Authorization", phone)).andExpect(status().isOk());

    then(fcm)
        .should(timeout(5_000))
        .send(
            eq(fid),
            argThat(
                message ->
                    session.toString().equals(message.data().get("endedSessionId"))
                        && message.data().get("endedPhase").equals("FOCUS")
                        && message.data().get("active").equals("false")
                        && message.collapseKey().equals("ended")));
  }

  @Test
  void should_notAnnounceAnEnd_when_theUserFinishedByHand() throws Exception {
    start(laptop);
    command(laptop, "{\"type\":\"DISCARD\",\"expectedVersion\":1,\"commandId\":\"%s\"}");

    then(fcm)
        .should(timeout(5_000))
        .send(eq(fid), argThat(message -> message.data().get("active").equals("false")));
    then(fcm)
        .should(never())
        .send(any(), argThat(message -> message.data().containsKey("endedSessionId")));
  }

  @Test
  void should_stopTheMessages_when_theSessionEndsOrTheUserTurnsThemOff() throws Exception {
    jdbc.update("UPDATE refresh_tokens SET revoked_at = now() WHERE family_id = ?", phoneFamily);
    UUID other = UuidV7.generate();
    String tablet = device(other);
    register(tablet, "fid-" + other);
    mvc.perform(delete(REGISTRATION).header("Authorization", tablet))
        .andExpect(status().isNoContent());

    start(laptop);

    then(fcm).should(after(500).never()).send(any(), any());
  }

  @Test
  void should_forgetThePhone_when_fcmSaysItIsGone() throws Exception {
    given(fcm.send(any(), any())).willReturn(Outcome.GONE);

    start(laptop);

    then(fcm).should(timeout(5_000)).send(eq(fid), any());
    await().untilAsserted(() -> assertThat(registrations()).isZero());
  }

  @Test
  void should_keepOneRow_when_theSamePhoneSignsInAgain() throws Exception {
    register(device(UuidV7.generate()), fid);

    assertThat(registrations()).isEqualTo(1);
  }

  @Test
  void should_refuseAnAddress_when_itIsNotAnInstallationId() throws Exception {
    mvc.perform(
            put(REGISTRATION)
                .header("Authorization", phone)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"installationId\":\"a b\"}"))
        .andExpect(status().isBadRequest());
  }

  private int registrations() {
    return jdbc.queryForObject(
        "SELECT count(*) FROM push_registrations WHERE user_id = ?", Integer.class, user);
  }

  private String device(UUID family) {
    jdbc.update(
        """
        INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, expires_at)
        VALUES (?, ?, ?, ?, now() + interval '30 days')
        """,
        UuidV7.generate(),
        user,
        (family.toString() + family).replace("-", "").substring(0, 64),
        family);
    return "Bearer " + jwt.issueAccessToken(user, user + "@example.com", Role.USER, family);
  }

  private void register(String device, String installation) throws Exception {
    mvc.perform(
            put(REGISTRATION)
                .header("Authorization", device)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"installationId\":\"" + installation + "\"}"))
        .andExpect(status().isNoContent());
  }

  private UUID start(String device) throws Exception {
    UUID session = UuidV7.generate();
    command(
        device,
        "{\"type\":\"START\",\"phase\":\"FOCUS\",\"durationSeconds\":1500,\"expectedVersion\":0,\"sessionId\":\""
            + session
            + "\",\"commandId\":\"%s\"}");
    return session;
  }

  private void command(String device, String body) throws Exception {
    mvc.perform(
            post("/api/v1/timer/commands")
                .header("Authorization", device)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted(UuidV7.generate())))
        .andExpect(status().isOk());
  }
}
