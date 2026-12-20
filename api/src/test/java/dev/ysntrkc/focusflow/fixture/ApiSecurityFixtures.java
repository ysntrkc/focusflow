package dev.ysntrkc.focusflow.fixture;

import static org.mockito.BDDMockito.given;

import java.time.Instant;
import java.util.UUID;

import dev.ysntrkc.focusflow.security.CurrentUser;
import dev.ysntrkc.focusflow.security.JwtService;
import dev.ysntrkc.focusflow.user.Role;

public final class ApiSecurityFixtures {
  public static final String BEARER = "Bearer access";

  private ApiSecurityFixtures() {}

  public static UUID signIn(JwtService jwt) {
    var user =
        new CurrentUser(
            UUID.randomUUID(),
            "ada@example.com",
            Role.USER,
            UUID.randomUUID(),
            Instant.parse("2099-12-15T09:15:00Z"));
    given(jwt.parse("access")).willReturn(user);
    return user.userId();
  }
}
