package dev.ysntrkc.focusflow.run;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

public record RunResponse(
    UUID id,
    String name,
    RunStatus status,
    Instant startedAt,
    @Schema(
            implementation = Instant.class,
            types = {"string", "null"})
        Instant finishedAt,
    @Schema(
            implementation = Instant.class,
            types = {"string", "null"})
        Instant lastHeartbeatAt,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID projectId,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID taskId,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String host,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String note,
    Map<String, Object> metrics,
    long version,
    Instant createdAt,
    Instant updatedAt) {}
