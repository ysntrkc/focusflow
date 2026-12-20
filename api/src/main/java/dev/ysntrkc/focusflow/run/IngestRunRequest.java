package dev.ysntrkc.focusflow.run;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.media.Schema;

public record IngestRunRequest(
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID projectId,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        @Size(max = 80)
        String project,
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID taskId,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        @Size(max = 120)
        String name,
    @Schema(
            implementation = RunStatus.class,
            types = {"string", "null"})
        RunStatus status,
    @Schema(
            implementation = Instant.class,
            types = {"string", "null"})
        Instant startedAt,
    @Schema(
            implementation = Instant.class,
            types = {"string", "null"})
        Instant finishedAt,
    Map<String, Object> metrics,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        @Size(max = 500)
        String note,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        @Size(max = 60)
        String host) {}
