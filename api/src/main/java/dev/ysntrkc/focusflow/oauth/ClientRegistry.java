package dev.ysntrkc.focusflow.oauth;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
class ClientRegistry {
  private final OAuthProperties properties;
  private final ClientMetadataFetcher fetcher;
  private final Clock clock;
  private final ConcurrentHashMap<String, Cached> documents = new ConcurrentHashMap<>();

  boolean known(String id) {
    return properties.oauth().clients().stream().anyMatch(client -> client.id().equals(id));
  }

  VerifiedClient verify(String id, String redirectUri) {
    var client =
        properties.oauth().clients().stream()
            .filter(entry -> entry.id().equals(id))
            .findFirst()
            .orElseThrow(() -> new UntrustedClientException("This assistant is not supported"));
    Cached cached =
        documents.compute(
            id,
            (key, previous) ->
                previous != null && previous.expiresAt().isAfter(clock.instant())
                    ? previous
                    : fetch(key));
    if (cached.error() != null) {
      throw new UntrustedClientException(cached.error());
    }
    if (!RedirectUris.matches(redirectUri, cached.document().redirectUris())) {
      throw new UntrustedClientException("The return address is not one this assistant declared");
    }
    var redirect = URI.create(redirectUri);
    return new VerifiedClient(
        id,
        client.name(),
        URI.create(id).getHost(),
        redirectUri,
        redirect.getHost(),
        RedirectUris.isLoopback(redirect));
  }

  private Cached fetch(String id) {
    try {
      ClientDocument doc = fetcher.fetch(id);
      if (doc == null
          || !id.equals(doc.clientId())
          || doc.redirectUris() == null
          || !("none".equals(doc.tokenEndpointAuthMethod())
              || doc.tokenEndpointAuthMethodsSupported() != null
                  && doc.tokenEndpointAuthMethodsSupported().contains("none"))
          || doc.responseTypes() != null && !doc.responseTypes().contains("code")) {
        throw new UntrustedClientException(
            "The assistant's client document does not support this flow");
      }
      return new Cached(doc, null, clock.instant().plusSeconds(3600));
    } catch (UntrustedClientException e) {
      return new Cached(null, e.getMessage(), clock.instant().plusSeconds(60));
    }
  }

  record VerifiedClient(
      String id,
      String name,
      String host,
      String redirectUri,
      String redirectHost,
      boolean loopback) {}

  private record Cached(ClientDocument document, String error, Instant expiresAt) {}
}
