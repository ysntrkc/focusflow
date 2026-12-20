package dev.ysntrkc.focusflow.settings;

import jakarta.validation.Valid;

import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.ysntrkc.focusflow.security.CurrentUser;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(value = "/api/v1/settings", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class SettingsController {
  private final SettingsService settings;

  @GetMapping
  SettingsResponse getSettings(@AuthenticationPrincipal CurrentUser principal) {
    return settings.get(CurrentUser.require(principal).userId());
  }

  @PutMapping
  SettingsResponse replaceSettings(
      @AuthenticationPrincipal CurrentUser principal,
      @Valid @RequestBody UpdateSettingsRequest request) {
    return settings.replace(CurrentUser.require(principal).userId(), request);
  }
}
