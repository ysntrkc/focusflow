package dev.ysntrkc.focusflow.fixture;

import lombok.Builder;

public final class AuthFixtures {
  public static final String PASSWORD = "a long test password";
  public static final String BOOTSTRAP = "integration-bootstrap";

  private AuthFixtures() {}

  @Builder
  public record Registration(String inviteCode, String email, String password, String displayName) {
    public static RegistrationBuilder registration() {
      return builder()
          .inviteCode(BOOTSTRAP)
          .email("owner@example.com")
          .password(PASSWORD)
          .displayName("Focus Tester");
    }
  }

  @Builder
  public record Invitation(String email, int expiresInDays) {
    public static InvitationBuilder invitation() {
      return builder().expiresInDays(7);
    }
  }
}
