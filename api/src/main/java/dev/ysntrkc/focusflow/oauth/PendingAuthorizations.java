package dev.ysntrkc.focusflow.oauth;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import dev.ysntrkc.focusflow.apitoken.ApiTokenService;
import dev.ysntrkc.focusflow.auth.TokenHasher;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.oauth.ClientRegistry.VerifiedClient;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
class PendingAuthorizations {
  static final List<String> READ = List.of(ApiTokenService.SCOPE_READ);
  static final List<String> READ_AND_TASKS =
      List.of(ApiTokenService.SCOPE_READ, ApiTokenService.SCOPE_TASKS_WRITE);
  private static final SecureRandom RANDOM = new SecureRandom();

  private final Clock clock;
  private final OAuthProperties properties;
  private final OAuthTokenStore tokens;
  private final LinkedHashMap<String, Pending> pending = new LinkedHashMap<>();
  private final LinkedHashMap<String, Code> codes = new LinkedHashMap<>();
  private final LinkedHashMap<String, Spent> spent = new LinkedHashMap<>();

  synchronized String open(VerifiedClient client, String state, String challenge) {
    byte[] random = new byte[16];
    RANDOM.nextBytes(random);
    String id = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    Instant now = clock.instant();
    trim(pending, now, 1000);
    pending.put(
        id,
        new Pending(client, properties.resource(), state, challenge, null, now.plusSeconds(600)));
    return id;
  }

  synchronized Pending describe(String id, UUID user) {
    Pending request = require(id, user, false);
    if (request.user() == null) {
      request =
          new Pending(
              request.client(),
              request.resource(),
              request.state(),
              request.challenge(),
              user,
              request.expiresAt());
      pending.put(id, request);
    }
    return request;
  }

  synchronized String approve(String id, UUID user, List<String> scopes) {
    Pending request = require(id, user, true);
    if (!READ.equals(scopes) && !READ_AND_TASKS.equals(scopes)) {
      throw new FieldViolationException("scopes", "must be read, optionally with tasks:write");
    }
    pending.remove(id);
    String raw = TokenHasher.newRawToken();
    Instant now = clock.instant();
    trim(codes, now, 1000);
    codes.put(
        TokenHasher.sha256Hex(raw), new Code(request, List.copyOf(scopes), now.plusSeconds(60)));
    return Redirects.success(
        request.client().redirectUri(), raw, request.state(), properties.issuer());
  }

  synchronized String deny(String id, UUID user) {
    Pending request = require(id, user, true);
    pending.remove(id);
    return Redirects.error(
        request.client().redirectUri(),
        "access_denied",
        null,
        request.state(),
        properties.issuer());
  }

  // The transaction creating or revoking a grant commits under this lock. A concurrent replay
  // can neither issue a second grant nor observe a spent entry before its grant exists.
  synchronized OAuthTokenStore.TokenResponse redeem(
      String raw, String client, String redirect, String verifier, String resource) {
    String digest = TokenHasher.sha256Hex(raw);
    Instant now = clock.instant();
    Spent replay = spent.get(digest);
    if (replay != null && replay.expiresAt().isAfter(now)) {
      tokens.revokeReplay(replay.grant());
      throw OAuthError.invalidGrant("The authorization code has already been used");
    }
    Code code = codes.remove(digest);
    if (code == null || !code.expiresAt().isAfter(now)) {
      throw OAuthError.invalidGrant("The authorization code is invalid or has expired");
    }
    Pending request = code.request();
    if (!client.equals(request.client().id())
        || !request.client().redirectUri().equals(redirect)
        || !Pkce.verifies(verifier, request.challenge())) {
      throw OAuthError.invalidGrant(
          "The client, redirect or PKCE verifier does not match the code");
    }
    if (resource != null && !resource.equals(request.resource())) {
      throw OAuthError.invalidTarget();
    }
    var issued = tokens.issueGrant(request, code.scopes());
    trim(spent, now, 10_000);
    spent.put(digest, new Spent(issued.grantId(), now.plusSeconds(600)));
    return issued.tokens();
  }

  synchronized void revoke(UUID user, UUID id) {
    tokens.revoke(user, id);
    pending.values().removeIf(request -> user.equals(request.user()));
    codes.values().removeIf(code -> user.equals(code.request().user()));
  }

  synchronized void sweep() {
    Instant now = clock.instant();
    pending.values().removeIf(entry -> !entry.expiresAt().isAfter(now));
    codes.values().removeIf(entry -> !entry.expiresAt().isAfter(now));
    spent.values().removeIf(entry -> !entry.expiresAt().isAfter(now));
  }

  private Pending require(String id, UUID user, boolean bound) {
    Pending request = pending.get(id);
    if (request == null
        || !request.expiresAt().isAfter(clock.instant())
        || ((bound || request.user() != null) && !user.equals(request.user()))) {
      throw new ResourceNotFoundException("No such authorization request");
    }
    return request;
  }

  private static void trim(
      LinkedHashMap<String, ? extends Expiring> entries, Instant now, int max) {
    while (!entries.isEmpty()
        && (entries.size() >= max || !entries.firstEntry().getValue().expiresAt().isAfter(now))) {
      entries.pollFirstEntry();
    }
  }

  private interface Expiring {
    Instant expiresAt();
  }

  record Pending(
      VerifiedClient client,
      String resource,
      String state,
      String challenge,
      UUID user,
      Instant expiresAt)
      implements Expiring {}

  private record Code(Pending request, List<String> scopes, Instant expiresAt)
      implements Expiring {}

  private record Spent(UUID grant, Instant expiresAt) implements Expiring {}
}
