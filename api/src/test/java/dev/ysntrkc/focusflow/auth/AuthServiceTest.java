package dev.ysntrkc.focusflow.auth;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import dev.ysntrkc.focusflow.exception.UnauthenticatedException;
import dev.ysntrkc.focusflow.tag.DefaultTags;
import dev.ysntrkc.focusflow.user.User;
import dev.ysntrkc.focusflow.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {
  @Mock private UserRepository users;
  @Mock private RefreshTokenRepository tokens;
  @Mock private InviteService invites;
  @Mock private PasswordEncoder passwords;
  @Mock private TokenPairIssuer issuer;
  @Mock private DefaultTags defaultTags;
  @InjectMocks private AuthService service;

  @Test
  void should_refuseIdentically_when_emailIsUnknownOrPasswordIsWrong() {
    // Given
    String hash = "stored-hash";
    User user = new User();
    user.setPasswordHash(hash);
    given(users.findByEmail("unknown@example.com")).willReturn(Optional.empty());
    given(users.findByEmail("known@example.com")).willReturn(Optional.of(user));

    // When / Then
    for (String email : new String[] {"unknown@example.com", "known@example.com"}) {
      assertThatThrownBy(() -> service.login(new LoginRequest(email, "wrong-password")))
          .isInstanceOf(UnauthenticatedException.class)
          .hasMessage("Email or password is incorrect");
    }
    verify(passwords).matches(eq("wrong-password"), startsWith("$2a$12$"));
    verify(passwords).matches("wrong-password", hash);
    verifyNoInteractions(tokens, issuer);
  }

  @Test
  void should_refuseToMintASession_when_thePasswordChangedDuringLogin() {
    // Given
    User user = new User();
    user.setId(java.util.UUID.randomUUID());
    user.setPasswordHash("old-hash");
    given(users.findByEmail("known@example.com")).willReturn(Optional.of(user));
    given(passwords.matches("old-password", "old-hash")).willReturn(true);
    given(users.findPasswordHashById(user.getId())).willReturn(Optional.of("new-hash"));

    // When / Then
    assertThatThrownBy(() -> service.login(new LoginRequest("known@example.com", "old-password")))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage("Email or password is incorrect");
    var order = inOrder(tokens, users);
    order.verify(tokens).lockUser(user.getId());
    order.verify(users).findPasswordHashById(user.getId());
    verifyNoInteractions(issuer);
  }
}
