package dev.ysntrkc.focusflow.oauth;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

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
@RequestMapping("/api/v1/oauth")
@RequiredArgsConstructor
class OAuthManagementController {
  private final PendingAuthorizations pending;
  private final OAuthTokenStore tokens;

  @GetMapping("/requests/{id}")
  ResponseEntity<AuthorizationRequestResponse> describeOAuthRequest(
      @AuthenticationPrincipal CurrentUser user, @PathVariable String id) {
    var request = pending.describe(id, CurrentUser.require(user).userId());
    var client = request.client();
    return noStore(
        new AuthorizationRequestResponse(
            client.name(),
            client.host(),
            client.redirectHost(),
            client.loopback(),
            PendingAuthorizations.READ,
            List.of(),
            request.expiresAt()));
  }

  @PostMapping("/requests/{id}/approve")
  ResponseEntity<ConsentRedirectResponse> approveOAuthRequest(
      @AuthenticationPrincipal CurrentUser user,
      @PathVariable String id,
      @Valid @RequestBody ApproveRequest body) {
    var redirect = pending.approve(id, CurrentUser.require(user).userId(), body.scopes());
    return noStore(new ConsentRedirectResponse(redirect));
  }

  @PostMapping("/requests/{id}/deny")
  ResponseEntity<ConsentRedirectResponse> denyOAuthRequest(
      @AuthenticationPrincipal CurrentUser user, @PathVariable String id) {
    return noStore(
        new ConsentRedirectResponse(pending.deny(id, CurrentUser.require(user).userId())));
  }

  @GetMapping("/grants")
  List<OAuthTokenStore.GrantResponse> listOAuthGrants(@AuthenticationPrincipal CurrentUser user) {
    return tokens.list(CurrentUser.require(user).userId());
  }

  @DeleteMapping("/grants/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void revokeOAuthGrant(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
    pending.revoke(CurrentUser.require(user).userId(), id);
  }

  private static <T> ResponseEntity<T> noStore(T body) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header("Referrer-Policy", "no-referrer")
        .body(body);
  }

  record AuthorizationRequestResponse(
      String clientName,
      String clientHost,
      String redirectHost,
      boolean loopback,
      List<String> requestedScopes,
      List<String> unavailableScopes,
      Instant expiresAt) {}

  record ConsentRedirectResponse(String redirectTo) {}

  record ApproveRequest(@NotNull List<String> scopes) {}
}
