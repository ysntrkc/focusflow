package dev.ysntrkc.focusflow.tag;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import dev.ysntrkc.focusflow.common.ClientId;

record CreateTagRequest(
    @NotNull @ClientId UUID id,
    @NotBlank @Size(max = 40) String name,
    @NotNull @Pattern(regexp = "#[0-9a-fA-F]{6}") String color) {}
