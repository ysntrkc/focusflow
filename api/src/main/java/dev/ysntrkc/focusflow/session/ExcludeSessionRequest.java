package dev.ysntrkc.focusflow.session;

import java.time.Instant;

import jakarta.validation.constraints.NotNull;

record ExcludeSessionRequest(@NotNull Instant from, @NotNull Instant to) {}
