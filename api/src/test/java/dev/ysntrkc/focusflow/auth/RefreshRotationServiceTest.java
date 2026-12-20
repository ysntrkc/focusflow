package dev.ysntrkc.focusflow.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.ysntrkc.focusflow.exception.UnauthenticatedException;
import dev.ysntrkc.focusflow.user.User;
import dev.ysntrkc.focusflow.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class RefreshRotationServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  private static final String RAW = "first-opaque-token";
  @Mock private UserRepository users;
  @Mock private RefreshTokenRepository tokens;
  @Mock private TokenPairIssuer issuer;
  private RefreshRotationService service;
  private RefreshToken stored;
  private User user;

  @BeforeEach
  void setUp() {
    service = new RefreshRotationService(users, tokens, issuer, Clock.fixed(NOW, ZoneOffset.UTC));
    stored = new RefreshToken();
    stored.setId(UUID.randomUUID());
    stored.setUserId(UUID.randomUUID());
    stored.setFamilyId(UUID.randomUUID());
    stored.setExpiresAt(NOW.plusSeconds(3600));
    user = new User();
    user.setId(stored.getUserId());
    user.setEmail("member@example.com");
    given(tokens.findByTokenHash(TokenHasher.sha256Hex(RAW))).willReturn(Optional.of(stored));
    given(users.findById(user.getId())).willReturn(Optional.of(user));
  }

  @Test
  void should_issueASuccessorInTheSameFamily_when_aLiveGenerationIsSpent() {
    // Given
    var next = new TokenPairResponse("access", "next-opaque-token", 900, null);
    given(tokens.revokeGeneration(stored.getId(), NOW)).willReturn(1);
    given(issuer.issue(user, stored.getFamilyId())).willReturn(next);

    // When
    var result = service.refresh(RAW);

    // Then
    assertThat(result.refreshToken()).isEqualTo("next-opaque-token");
    var order = inOrder(tokens, issuer);
    order.verify(tokens).lockUser(user.getId());
    order.verify(tokens).lockFamily(stored.getFamilyId());
    order.verify(tokens).revokeGeneration(stored.getId(), NOW);
    order.verify(issuer).issue(user, stored.getFamilyId());
  }

  @Test
  void should_revokeTheFamilyAndRefuse_when_aGenerationWasSpentConcurrently() {
    // Given
    given(tokens.revokeGeneration(stored.getId(), NOW)).willReturn(0);

    // When / Then
    assertThatThrownBy(() -> service.refresh(RAW))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage("Session is no longer valid");
    verify(tokens).revokeFamily(stored.getFamilyId(), NOW);
    verifyNoInteractions(issuer);
  }
}
