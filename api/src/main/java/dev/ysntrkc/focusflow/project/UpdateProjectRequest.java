package dev.ysntrkc.focusflow.project;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

record UpdateProjectRequest(
    @Size(max = 120) @Pattern(regexp = "[\\s\\S]*\\S[\\s\\S]*", message = "must not be blank")
        String name,
    @Pattern(regexp = "#[0-9a-fA-F]{6}") String color,
    Boolean archived) {}
