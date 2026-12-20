package dev.ysntrkc.focusflow.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ClientRegistryTest {
  private static final String CLIENT = "https://assistant.example/client.json";
  private static final URI ISSUER = URI.create("https://focusflow.example");
  private static final String REDIRECT = "https://assistant.example/consent";

  @ParameterizedTest
  @ValueSource(strings = {"identity", "auth", "responseTypes"})
  void should_refuseInvalidClientMetadata_when_theRedirectIsDeclared(String invalidField) {
    ClientDocument doc =
        new ClientDocument(
            invalidField.equals("identity") ? "https://another.example/client.json" : CLIENT,
            List.of(REDIRECT),
            invalidField.equals("auth") ? "client_secret_basic" : "none",
            null,
            invalidField.equals("responseTypes") ? List.of("token") : List.of("code"));
    assertThatThrownBy(() -> registry(ignored -> doc).verify(CLIENT, REDIRECT))
        .isInstanceOf(UntrustedClientException.class);
  }

  @Test
  void should_cacheAValidDocument_when_verifyingAClientAgain() {
    var calls = new AtomicInteger();
    var registry =
        registry(
            id -> {
              calls.incrementAndGet();
              return new ClientDocument(id, List.of(REDIRECT), "none", null, null);
            });
    assertThat(registry.verify(CLIENT, REDIRECT).name()).isEqualTo("Known assistant");
    assertThat(registry.verify(CLIENT, REDIRECT).redirectHost()).isEqualTo("assistant.example");
    assertThat(calls).hasValue(1);
  }

  @Test
  void should_cacheAFailedFetch_when_requestsRepeatWithinTheCooldown() {
    var calls = new AtomicInteger();
    var registry =
        registry(
            id -> {
              calls.incrementAndGet();
              throw new UntrustedClientException("Unavailable");
            });
    for (int attempt = 0; attempt < 2; attempt++) {
      assertThatThrownBy(() -> registry.verify(CLIENT, REDIRECT))
          .isInstanceOf(UntrustedClientException.class)
          .hasMessage("Unavailable");
    }
    assertThat(calls).hasValue(1);
  }

  private static ClientRegistry registry(ClientMetadataFetcher fetcher) {
    var config =
        new OAuthProperties(
            ISSUER,
            new OAuthProperties.OAuth(
                List.of(new OAuthProperties.Client(CLIENT, "Known assistant")),
                Duration.ofHours(1),
                Duration.ofDays(30)));
    return new ClientRegistry(config, fetcher, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
  }
}
