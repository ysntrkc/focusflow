package dev.ysntrkc.focusflow.run;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import dev.ysntrkc.focusflow.security.CurrentUser;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(value = "/api/v1/runs", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class RunController {
  private final RunService runs;

  @GetMapping
  List<RunResponse> listRuns(
      @AuthenticationPrincipal CurrentUser principal,
      @RequestParam(required = false) Instant from,
      @RequestParam(required = false) Instant to,
      @RequestParam(required = false) Instant finishedSince,
      @RequestParam(required = false) RunStatus status) {
    return runs.list(CurrentUser.require(principal).userId(), from, to, finishedSince, status);
  }

  @GetMapping("/{id}")
  RunResponse getRun(@AuthenticationPrincipal CurrentUser principal, @PathVariable UUID id) {
    return runs.get(CurrentUser.require(principal).userId(), id);
  }

  @PatchMapping("/{id}")
  RunResponse updateRun(
      @AuthenticationPrincipal CurrentUser principal,
      @PathVariable UUID id,
      @RequestHeader(HttpHeaders.IF_MATCH) String version,
      @Valid @RequestBody UpdateRunRequest request) {
    return runs.update(CurrentUser.require(principal).userId(), id, version, request);
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void deleteRun(
      @AuthenticationPrincipal CurrentUser principal,
      @PathVariable UUID id,
      @RequestHeader(HttpHeaders.IF_MATCH) String version) {
    runs.delete(CurrentUser.require(principal).userId(), id, version);
  }
}
