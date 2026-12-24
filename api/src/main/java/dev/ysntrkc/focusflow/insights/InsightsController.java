package dev.ysntrkc.focusflow.insights;

import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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
@RequestMapping(value = "/api/v1/insights", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class InsightsController {
  private final InsightsService insights;

  @GetMapping
  @ApiResponse(responseCode = "200", description = "Focus insights", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "400",
      description = "Invalid weeks parameter",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ApiProblem.class)))
  InsightsResponse getInsights(
      @AuthenticationPrincipal CurrentUser principal,
      @RequestParam(defaultValue = "12") @Schema(minimum = "4", maximum = "52", defaultValue = "12")
          int weeks,
      @RequestHeader(name = Language.HEADER, required = false) String language) {
    return insights.get(
        CurrentUser.require(principal).userId(), weeks, Language.fromHeader(language));
  }
}
