package dev.ysntrkc.focusflow.wordcount;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;

@Hidden
@RestController
@RequestMapping(value = "/api/v1/ingest/word-counts", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
class WordCountIngestController {
  private final WordCountService wordCounts;

  @PostMapping
  WordCountResponse ingestWordCount(
      @AuthenticationPrincipal UUID owner, @Valid @RequestBody IngestWordCountRequest request) {
    return wordCounts.ingest(owner, request);
  }
}
