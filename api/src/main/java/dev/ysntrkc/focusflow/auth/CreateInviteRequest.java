package dev.ysntrkc.focusflow.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import dev.ysntrkc.focusflow.exception.FieldViolationException;

record CreateInviteRequest(
    @Email @Size(max = 255) @Pattern(regexp = ".*\\S.*", message = "must not be blank")
        String email,
    @NotNull Integer expiresInDays) {

  void checkExpiry() {
    if (expiresInDays != 1 && expiresInDays != 7 && expiresInDays != 30) {
      throw new FieldViolationException("expiresInDays", "must be 1, 7, or 30");
    }
  }
}
