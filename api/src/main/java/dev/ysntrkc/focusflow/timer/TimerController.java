package dev.ysntrkc.focusflow.timer;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import dev.ysntrkc.focusflow.exception.ApiProblem;
import dev.ysntrkc.focusflow.security.CurrentUser;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(value = "/api/v1/timer", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class TimerController {
  private final TimerService timers;
  private final OfflineSyncService offline;

  @PostMapping("/presence")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void recordPresence(@AuthenticationPrincipal CurrentUser principal) {
    timers.presence(CurrentUser.require(principal).userId());
  }

  @PostMapping("/offline-sync")
  @ApiResponse(
      responseCode = "200",
      description = "Offline sync result",
      useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "422",
      description = "Offline sync rejected",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ApiProblem.class)))
  OfflineSyncResponse syncOffline(
      @AuthenticationPrincipal CurrentUser principal, @RequestBody OfflineSyncRequest request) {
    return offline.sync(CurrentUser.require(principal).userId(), request);
  }

  @GetMapping
  TimerSnapshot getTimer(@AuthenticationPrincipal CurrentUser principal) {
    return timers.read(CurrentUser.require(principal).userId());
  }

  @PostMapping("/commands")
  @ApiResponse(responseCode = "200", description = "Current timer", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "409",
      description = "Timer conflict with the current snapshot",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = TimerConflictProblem.class)))
  @ApiResponse(
      responseCode = "422",
      description =
          "Invalid exclusion, segment limit exceeded or command ID belongs to an offline sync",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ApiProblem.class)))
  TimerSnapshot applyTimerCommand(
      @AuthenticationPrincipal CurrentUser principal, @Valid @RequestBody TimerCommand command) {
    command.validateArguments();
    return timers.command(CurrentUser.require(principal).userId(), command);
  }
}
