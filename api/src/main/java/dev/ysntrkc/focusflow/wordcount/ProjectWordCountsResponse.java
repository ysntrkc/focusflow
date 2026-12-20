package dev.ysntrkc.focusflow.wordcount;

import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

public record ProjectWordCountsResponse(
    UUID projectId,
    List<WordCountResponse> points,
    @Schema(implementation = WordCountResponse.class, nullable = true)
        WordCountResponse baselineBeforeFrom,
    @Schema(implementation = WordCountChange.class, nullable = true) WordCountChange change) {}
