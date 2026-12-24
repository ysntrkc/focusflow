package dev.ysntrkc.focusflow.push;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import dev.ysntrkc.focusflow.exception.ApiProblem;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.security.CurrentUser;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(value = "/api/v1/push", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class PushController {
  private final FcmClient fcm;
  private final PushRegistrations registrations;

  @GetMapping
  @ApiResponse(
      responseCode = "200",
      description = "The Firebase project that sends the messages",
      useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "404",
      description = "This server sends no phone messages",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ApiProblem.class)))
  PushConfigResponse pushConfig(@AuthenticationPrincipal CurrentUser principal) {
    CurrentUser.require(principal);
    return fcm.clientConfig()
        .orElseThrow(() -> new ResourceNotFoundException("Phone messages are not set up"));
  }

  /** Repeated by the app at every start; the last installation of a session counts. */
  @PutMapping("/registration")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void registerPush(
      @AuthenticationPrincipal CurrentUser principal,
      @Valid @RequestBody PushRegistrationRequest request) {
    CurrentUser user = CurrentUser.require(principal);
    registrations.save(user.userId(), user.familyId(), request.installationId());
  }

  @DeleteMapping("/registration")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void unregisterPush(@AuthenticationPrincipal CurrentUser principal) {
    registrations.remove(CurrentUser.require(principal).familyId());
  }
}
