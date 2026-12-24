package dev.ysntrkc.focusflow.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import dev.ysntrkc.focusflow.push.FcmClient.Outcome;
import io.jsonwebtoken.Jwts;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class FcmClientTest {
  private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
  private static final KeyPair KEYS = Jwts.SIG.RS256.keyPair().build();
  private static final PushMessage MESSAGE =
      new PushMessage(Map.of("version", "7", "active", "true"), "timer", Duration.ofMinutes(25));

  private record Reply(int status, String body) {}

  private final ObjectMapper json = JsonMapper.builder().build();
  private final Deque<Reply> replies = new ArrayDeque<>();
  private final List<String> sent = new CopyOnWriteArrayList<>();
  private final List<String> bearers = new CopyOnWriteArrayList<>();
  private final List<String> assertions = new CopyOnWriteArrayList<>();
  private HttpServer google;
  @TempDir private Path files;

  @BeforeEach
  void startGoogle() throws IOException {
    google = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    google.createContext(
        "/token",
        exchange -> {
          assertions.add(body(exchange).replaceFirst(".*&assertion=", ""));
          answer(
              exchange,
              new Reply(
                  200,
                  "{\"access_token\":\"google-%d\",\"expires_in\":3600}"
                      .formatted(assertions.size())));
        });
    google.createContext(
        "/v1/projects/focus-test/messages:send",
        exchange -> {
          bearers.add(exchange.getRequestHeaders().getFirst("Authorization"));
          sent.add(body(exchange));
          answer(exchange, replies.isEmpty() ? new Reply(200, "{}") : replies.poll());
        });
    google.start();
  }

  @AfterEach
  void stopGoogle() {
    google.stop(0);
  }

  @Test
  void should_sendTheDataAsTheServiceAccount_when_theFilesAreInPlace() throws Exception {
    var fcm = client("focus-test", FcmClient.ANDROID_PACKAGE);

    assertThat(fcm.send("phone-1", MESSAGE)).isEqualTo(Outcome.SENT);
    assertThat(fcm.send("phone-2", MESSAGE)).isEqualTo(Outcome.SENT);

    assertThat(json.readTree(sent.getFirst()))
        .isEqualTo(
            json.readTree(
                """
                {"message":{"fid":"phone-1","data":{"version":"7","active":"true"},
                 "android":{"priority":"HIGH","collapseKey":"timer","ttl":"1500s"}}}
                """));
    assertThat(assertions).as("the access token is reused").hasSize(1);
    assertThat(bearers).containsOnly("Bearer google-1");
    var claims =
        Jwts.parser()
            .verifyWith(KEYS.getPublic())
            .clock(() -> Date.from(NOW))
            .build()
            .parseSignedClaims(assertions.getFirst())
            .getPayload();
    assertThat(claims.getIssuer()).isEqualTo("sender@focus-test.example");
    assertThat(claims.get("scope")).isEqualTo("https://www.googleapis.com/auth/firebase.messaging");
    assertThat(fcm.clientConfig())
        .contains(new PushConfigResponse("focus-test", "1:42:android:ab", "public-key", "42"));
  }

  @Test
  void should_reportThePhoneGone_when_fcmNoLongerKnowsIt() throws Exception {
    var fcm = client("focus-test", FcmClient.ANDROID_PACKAGE);
    replies.add(new Reply(404, "{\"error\":{\"details\":[{\"errorCode\":\"UNREGISTERED\"}]}}"));
    replies.add(new Reply(404, "{\"error\":{\"status\":\"NOT_FOUND\"}}"));

    assertThat(fcm.send("phone-1", MESSAGE)).isEqualTo(Outcome.GONE);
    assertThat(fcm.send("phone-1", MESSAGE))
        .as("a wrong project must not delete addresses")
        .isEqualTo(Outcome.FAILED);
  }

  @Test
  void should_tryAgainWithANewToken_when_theOldOneIsRefused() throws Exception {
    var fcm = client("focus-test", FcmClient.ANDROID_PACKAGE);
    replies.add(new Reply(401, "{}"));

    assertThat(fcm.send("phone-1", MESSAGE)).isEqualTo(Outcome.SENT);

    assertThat(bearers).containsExactly("Bearer google-1", "Bearer google-2");
  }

  @Test
  void should_tryAgain_when_fcmIsUnavailable() throws Exception {
    var fcm = client("focus-test", FcmClient.ANDROID_PACKAGE);
    replies.add(new Reply(503, "busy"));

    assertThat(fcm.send("phone-1", MESSAGE)).isEqualTo(Outcome.SENT);

    assertThat(sent).hasSize(2);
  }

  @Test
  void should_stayOff_when_theFilesAreMissingOrDoNotMatch() throws Exception {
    var missing =
        new FcmClient(
            new PushProperties(files.resolve("no").toString(), "", googleUrl()), json, clock());

    assertThat(missing.clientConfig()).isEmpty();
    assertThat(client("another-project", FcmClient.ANDROID_PACKAGE).clientConfig()).isEmpty();
    assertThat(client("focus-test", "com.example.other").clientConfig()).isEmpty();
  }

  private FcmClient client(String clientProject, String androidPackage) throws IOException {
    String key =
        "-----BEGIN PRIVATE KEY-----\n"
            + Base64.getMimeEncoder().encodeToString(KEYS.getPrivate().getEncoded())
            + "\n-----END PRIVATE KEY-----\n";
    var account =
        Files.write(
            files.resolve("service-account.json"),
            json.writeValueAsBytes(
                Map.of(
                    "project_id",
                    "focus-test",
                    "client_email",
                    "sender@focus-test.example",
                    "private_key",
                    key,
                    "token_uri",
                    googleUrl() + "/token")));
    var services =
        Files.writeString(
            files.resolve("google-services.json"),
            """
            {"project_info":{"project_number":"42","project_id":"%s"},
             "client":[{"client_info":{"mobilesdk_app_id":"1:42:android:ab",
               "android_client_info":{"package_name":"%s"}},
               "api_key":[{"current_key":"public-key"}]}]}
            """
                .formatted(clientProject, androidPackage));
    return new FcmClient(
        new PushProperties(account.toString(), services.toString(), googleUrl()), json, clock());
  }

  private URI googleUrl() {
    return URI.create("http://127.0.0.1:" + google.getAddress().getPort());
  }

  private static Clock clock() {
    return Clock.fixed(NOW, ZoneOffset.UTC);
  }

  private static String body(HttpExchange exchange) throws IOException {
    return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
  }

  private static void answer(HttpExchange exchange, Reply reply) throws IOException {
    byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
    exchange.sendResponseHeaders(reply.status(), body.length);
    exchange.getResponseBody().write(body);
    exchange.close();
  }
}
