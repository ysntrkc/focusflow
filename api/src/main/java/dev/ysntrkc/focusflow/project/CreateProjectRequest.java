package dev.ysntrkc.focusflow.project;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import dev.ysntrkc.focusflow.common.ClientId;

record CreateProjectRequest(
    @NotNull @ClientId UUID id,
    @NotBlank @Size(max = 120) String name,
    @NotNull @Pattern(regexp = "#[0-9a-fA-F]{6}") String color) {}
