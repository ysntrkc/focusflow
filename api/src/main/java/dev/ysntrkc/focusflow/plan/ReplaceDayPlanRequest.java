package dev.ysntrkc.focusflow.plan;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;

record ReplaceDayPlanRequest(@NotNull List<@NotNull UUID> taskIds) {}
