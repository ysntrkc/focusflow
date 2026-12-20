package dev.ysntrkc.focusflow.timer;

import dev.ysntrkc.focusflow.exception.ApiProblem;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(
    allOf = ApiProblem.class,
    requiredProperties = {"snapshot"})
record TimerConflictProblem(TimerSnapshot snapshot) {}
