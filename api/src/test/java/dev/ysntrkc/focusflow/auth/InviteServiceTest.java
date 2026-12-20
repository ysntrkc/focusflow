package dev.ysntrkc.focusflow.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.ysntrkc.focusflow.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class InviteServiceTest {
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC);
  @Mock private InviteRepository invites;
  @Mock private UserRepository users;

  @Test
  void should_storeOnlyTheCodeDigest_when_anInviteIsIssued() {
    // Given
    var service =
        new InviteService(invites, users, CLOCK, "bootstrap", "https://focusflow.example/");
    given(invites.save(any(Invite.class))).willAnswer(call -> call.getArgument(0));
    UUID admin = UUID.randomUUID();

    // When
    var response = service.issue(admin, new CreateInviteRequest("guest@example.com", 7));

    // Then
    var saved = ArgumentCaptor.forClass(Invite.class);
    verify(invites).save(saved.capture());
    assertThat(Base64.getUrlDecoder().decode(response.code()).length).isGreaterThanOrEqualTo(16);
    assertThat(saved.getValue().getCodeHash())
        .matches("[a-f0-9]{64}")
        .isNotEqualTo(response.code());
    assertThat(response.link())
        .isEqualTo("https://focusflow.example/register#code=" + response.code());
    assertThat(response.expiresAt()).isEqualTo(Instant.parse("2026-12-08T12:00:00Z"));
  }

  @Test
  void should_checkForExistingUsersUnderTheBootstrapLock_when_theCodeMatches() {
    // Given
    var service =
        new InviteService(invites, users, CLOCK, "bootstrap", "https://focusflow.example");
    given(users.existsBy()).willReturn(true);

    // When
    boolean accepted = service.isBootstrapCode("bootstrap");

    // Then
    assertThat(accepted).isFalse();
    var order = inOrder(users);
    order.verify(users).lockBootstrap();
    order.verify(users).existsBy();
  }
}
