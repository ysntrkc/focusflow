package dev.ysntrkc.focusflow.user;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

record UpdateProfileRequest(
    @Size(max = 80) @Pattern(regexp = "[\\s\\S]*\\S[\\s\\S]*", message = "must not be blank")
        String displayName) {}
