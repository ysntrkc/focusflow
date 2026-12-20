package dev.ysntrkc.focusflow.session;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import dev.ysntrkc.focusflow.common.ClientId;

record CreateSessionRequest(
    @NotNull @ClientId UUID id,
    @NotNull Instant startedAt,
    @NotNull Instant endedAt,
    @NotEmpty @Size(max = 100) List<@Valid @NotNull SegmentResponse> segments,
    String intent,
    String resumeNote,
    String returnLink) {}
