package dev.ysntrkc.focusflow;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class HealthController {
  @GetMapping(value = "/api/v1/health", produces = MediaType.APPLICATION_JSON_VALUE)
  HealthResponse health() {
    return new HealthResponse("ok");
  }

  private record HealthResponse(String status) {}
}
