package dev.ysntrkc.focusflow.auth;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"id", "code", "link", "email", "expiresAt"})
record InviteResponse(
    UUID id,
    String code,
    String link,
    @Schema(types = {"string", "null"}) String email,
    Instant expiresAt) {}
