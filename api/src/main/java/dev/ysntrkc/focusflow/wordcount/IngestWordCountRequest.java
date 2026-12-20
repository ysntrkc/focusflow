package dev.ysntrkc.focusflow.wordcount;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.media.Schema;

public record IngestWordCountRequest(
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID projectId,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        @Size(max = 80)
        String project,
    @NotNull @Min(0) @Max(10_000_000) Integer words,
    @Schema(
            implementation = Instant.class,
            types = {"string", "null"})
        Instant countedAt,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        @Size(max = 60)
        String source) {}
