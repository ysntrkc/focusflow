package dev.ysntrkc.focusflow.wordcount;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

public record WordCountResponse(
    UUID id,
    UUID projectId,
    Instant countedAt,
    int words,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String source) {}
