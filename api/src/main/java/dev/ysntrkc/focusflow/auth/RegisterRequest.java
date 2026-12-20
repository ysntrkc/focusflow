package dev.ysntrkc.focusflow.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import dev.ysntrkc.focusflow.security.BcryptLength;

record RegisterRequest(
    @NotBlank @Size(max = 120) String inviteCode,
    @NotBlank @Email @Size(max = 255) String email,
    @NotBlank @Size(min = 12, max = 72) @BcryptLength String password,
    @NotBlank @Size(max = 80) String displayName) {}
