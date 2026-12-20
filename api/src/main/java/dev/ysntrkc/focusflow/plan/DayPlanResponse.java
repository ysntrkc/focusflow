package dev.ysntrkc.focusflow.plan;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record DayPlanResponse(LocalDate date, List<UUID> taskIds) {}
