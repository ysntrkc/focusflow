package dev.ysntrkc.focusflow.apitoken;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import dev.ysntrkc.focusflow.security.CurrentUser;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(ApiTokenController.PATH)
@RequiredArgsConstructor
class ApiTokenController {
  static final String PATH = "/api/v1/api-tokens";
  private final ApiTokenService tokens;

  @GetMapping
  List<ApiTokenService.ApiToken> listApiTokens(@AuthenticationPrincipal CurrentUser user) {
    return tokens.list(CurrentUser.require(user).userId());
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  ResponseEntity<ApiTokenService.CreatedApiToken> createApiToken(
      @AuthenticationPrincipal CurrentUser user,
      @Valid @RequestBody CreateApiTokenRequest request) {
    var token =
        tokens.create(
            CurrentUser.require(user).userId(),
            request.name(),
            request.expiresInDays(),
            request.scopes());
    return ResponseEntity.created(URI.create(PATH + "/" + token.id()))
        .cacheControl(CacheControl.noStore())
        .body(token);
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void revokeApiToken(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
    tokens.revoke(CurrentUser.require(user).userId(), id);
  }

  record CreateApiTokenRequest(
      @NotBlank @Size(max = 60) String name, @NotNull Integer expiresInDays, List<String> scopes) {}
}
