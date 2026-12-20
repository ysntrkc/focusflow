package dev.ysntrkc.focusflow.wordcount;

import java.time.Instant;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.ysntrkc.focusflow.security.CurrentUser;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(value = "/api/v1/projects", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class ProjectWordCountController {
  private final WordCountService wordCounts;

  @GetMapping("/{id}/word-counts")
  ProjectWordCountsResponse listProjectWordCounts(
      @AuthenticationPrincipal CurrentUser principal,
      @PathVariable UUID id,
      @RequestParam Instant from,
      @RequestParam Instant to) {
    return wordCounts.listForProject(CurrentUser.require(principal).userId(), id, from, to);
  }
}
