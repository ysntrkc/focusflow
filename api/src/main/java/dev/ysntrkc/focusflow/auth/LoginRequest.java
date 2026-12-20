package dev.ysntrkc.focusflow.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

record LoginRequest(@NotBlank @Size(max = 255) String email, @NotBlank String password) {}
