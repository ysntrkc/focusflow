package dev.ysntrkc.focusflow.push;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * @param installationId the Firebase installation ID of the app on this phone
 */
public record PushRegistrationRequest(
    @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,200}") String installationId) {}
