package dev.ysntrkc.focusflow.user;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import dev.ysntrkc.focusflow.security.BcryptLength;

record ChangePasswordRequest(
    @NotBlank String currentPassword,
    @NotBlank @Size(min = 12, max = 72) @BcryptLength String newPassword) {}
