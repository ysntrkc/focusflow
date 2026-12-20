package dev.ysntrkc.focusflow.auth;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(value = "/api/v1/invites", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class InviteController {
  private final InviteService invites;

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  ResponseEntity<InviteResponse> create(
      @AuthenticationPrincipal CurrentUser principal,
      @Valid @RequestBody CreateInviteRequest request) {
    request.checkExpiry();
    InviteResponse invite = invites.issue(CurrentUser.require(principal).userId(), request);
    return ResponseEntity.created(URI.create("/api/v1/invites/" + invite.id())).body(invite);
  }

  @GetMapping
  List<InviteSummaryResponse> list() {
    return invites.list();
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void revoke(@PathVariable UUID id) {
    invites.revoke(id);
  }
}
