package dev.ysntrkc.focusflow.tag;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

record UpdateTagRequest(
    @OptionalTagName @Size(max = 40) String name,
    @Pattern(regexp = "#[0-9a-fA-F]{6}") String color) {}
