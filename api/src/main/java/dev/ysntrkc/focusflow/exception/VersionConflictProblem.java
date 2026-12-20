package dev.ysntrkc.focusflow.exception;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(
    allOf = ApiProblem.class,
    requiredProperties = {"serverVersion"})
public record VersionConflictProblem(long serverVersion) {}
