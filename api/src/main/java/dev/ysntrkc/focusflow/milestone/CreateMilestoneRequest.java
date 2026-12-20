package dev.ysntrkc.focusflow.milestone;

import java.time.LocalDate;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import dev.ysntrkc.focusflow.common.ClientId;
import io.swagger.v3.oas.annotations.media.Schema;

record CreateMilestoneRequest(
    @NotNull @ClientId UUID id,
    @NotNull UUID projectId,
    @NotBlank @Size(max = 120) String title,
    @NotNull LocalDate dueOn,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"},
            minimum = "1",
            maximum = "2000")
        @Min(1)
        @Max(2000)
        Integer estimateHours,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"},
            minimum = "1",
            maximum = "1000000")
        @Min(1)
        @Max(1_000_000)
        Integer targetWords) {}
