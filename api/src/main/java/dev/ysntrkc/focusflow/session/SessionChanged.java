package dev.ysntrkc.focusflow.session;

import java.util.UUID;

public record SessionChanged(UUID userId, UUID sessionId) {}
