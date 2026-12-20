package dev.ysntrkc.focusflow.oauth;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.stereotype.Component;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

@Component
class HttpClientMetadataFetcher implements ClientMetadataFetcher {
  private static final Duration DEADLINE = Duration.ofSeconds(5);
  private static final int MAX_BYTES = 64 * 1024;
  private final HttpClient http =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(3))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();
  private final ObjectMapper json;

  HttpClientMetadataFetcher(ObjectMapper json) {
    this.json = json;
  }

  @Override
  public ClientDocument fetch(String clientId) {
    var request =
        HttpRequest.newBuilder(URI.create(clientId))
            .timeout(DEADLINE)
            .header("Accept", "application/json")
            .GET()
            .build();
    var pending =
        http.sendAsync(
            request,
            info -> {
              if (!json200(
                  info.statusCode(), info.headers().firstValue("Content-Type").orElse(""))) {
                return HttpResponse.BodySubscribers.replacing(new byte[0]);
              }
              return HttpResponse.BodySubscribers.limiting(
                  HttpResponse.BodySubscribers.ofByteArray(), MAX_BYTES);
            });
    try {
      var reply = pending.get(DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
      if (json200(reply.statusCode(), reply.headers().firstValue("Content-Type").orElse(""))) {
        return json.readerFor(ClientDocument.class)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .readValue(reply.body());
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (ExecutionException | TimeoutException | RuntimeException e) {
      // Fetch failures are cached by the registry. Keep remote content out of the logs.
    } finally {
      pending.cancel(true);
    }
    throw new UntrustedClientException("The assistant's client document could not be read");
  }

  private static boolean json200(int status, String type) {
    return status == 200
        && "application/json".equals(type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT));
  }
}
