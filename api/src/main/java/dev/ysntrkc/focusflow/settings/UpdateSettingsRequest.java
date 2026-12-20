package dev.ysntrkc.focusflow.settings;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

record UpdateSettingsRequest(
    @NotNull @Min(1) @Max(180) Integer focusMinutes,
    @NotNull @Min(1) @Max(60) Integer shortBreakMinutes,
    @NotNull @Min(1) @Max(120) Integer longBreakMinutes,
    @NotNull @Min(1) @Max(12) Integer longBreakEvery,
    @NotNull @Min(1) @Max(168) Integer weeklyGoalHours,
    @NotBlank @Size(max = 100) String timeZone) {}
