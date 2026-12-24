package dev.ysntrkc.focusflow.week;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.exception.ApiProblem;
import dev.ysntrkc.focusflow.security.CurrentUser;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(value = "/api/v1/weeks/{weekStart}", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class WeekController {
  private final WeekService weeks;

  @GetMapping
  @ApiResponse(responseCode = "200", description = "Weekly summary", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "422",
      description = "Week start is not a Monday",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ApiProblem.class)))
  WeekResponse getWeek(
      @AuthenticationPrincipal CurrentUser principal,
      @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart,
      @RequestHeader(name = Language.HEADER, required = false) String language) {
    return weeks.get(
        CurrentUser.require(principal).userId(), weekStart, Language.fromHeader(language));
  }
}
