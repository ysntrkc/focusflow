package dev.ysntrkc.focusflow.plan;

import java.time.LocalDate;

import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.ysntrkc.focusflow.exception.ApiProblem;
import dev.ysntrkc.focusflow.security.CurrentUser;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(value = "/api/v1/day-plans/{date}", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class DayPlanController {
  private final DayPlanService plans;

  @GetMapping
  DayPlanResponse getDayPlan(
      @AuthenticationPrincipal CurrentUser principal,
      @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
    return plans.get(CurrentUser.require(principal).userId(), date);
  }

  @PutMapping
  @ApiResponse(responseCode = "200", description = "Replaced day plan", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "422",
      description = "Invalid task list",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ApiProblem.class)))
  DayPlanResponse replaceDayPlan(
      @AuthenticationPrincipal CurrentUser principal,
      @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
      @Valid @RequestBody ReplaceDayPlanRequest request) {
    return plans.replace(CurrentUser.require(principal).userId(), date, request.taskIds());
  }
}
