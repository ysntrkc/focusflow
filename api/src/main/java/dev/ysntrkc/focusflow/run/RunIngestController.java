package dev.ysntrkc.focusflow.run;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;

@Hidden
@RestController
@RequestMapping(value = "/api/v1/ingest/runs", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
class RunIngestController {
  private final RunService runs;

  @PutMapping("/{id}")
  RunResponse upsertRun(
      @AuthenticationPrincipal UUID owner,
      @PathVariable UUID id,
      @Valid @RequestBody IngestRunRequest request) {
    return runs.ingestUpsert(owner, id, request);
  }

  @PostMapping("/{id}/heartbeat")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void heartbeat(@AuthenticationPrincipal UUID owner, @PathVariable UUID id) {
    runs.heartbeat(owner, id);
  }
}
