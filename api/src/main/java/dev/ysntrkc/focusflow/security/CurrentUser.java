package dev.ysntrkc.focusflow.security;

import java.time.Instant;
import java.util.UUID;

import dev.ysntrkc.focusflow.exception.ForbiddenOperationException;
import dev.ysntrkc.focusflow.user.Role;

public record CurrentUser(
    UUID userId, String email, Role role, UUID familyId, Instant accessExpiresAt) {
  public static CurrentUser require(CurrentUser principal) {
    if (principal == null) {
      throw new ForbiddenOperationException("Operation is not permitted");
    }
    return principal;
  }
}
