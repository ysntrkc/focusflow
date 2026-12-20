package dev.ysntrkc.focusflow.run;

import java.util.Map;
import java.util.UUID;

public record RunFinished(
    UUID userId,
    UUID runId,
    String name,
    RunStatus status,
    long durationSeconds,
    Map<String, Number> metrics) {}
