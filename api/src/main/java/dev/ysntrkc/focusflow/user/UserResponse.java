package dev.ysntrkc.focusflow.user;

import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"id", "email", "displayName", "role"})
public record UserResponse(UUID id, String email, String displayName, Role role) {
  public static UserResponse from(User user) {
    return new UserResponse(user.getId(), user.getEmail(), user.getDisplayName(), user.getRole());
  }
}
