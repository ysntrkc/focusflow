package dev.ysntrkc.focusflow.auth;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"id", "email", "expiresAt", "status"})
record InviteSummaryResponse(
    UUID id,
    @Schema(types = {"string", "null"}) String email,
    Instant expiresAt,
    Invite.Status status) {}
