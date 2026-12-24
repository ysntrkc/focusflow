package dev.ysntrkc.focusflow.push;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.Jwts;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Sends through the Firebase Cloud Messaging HTTP v1 API. Written by hand rather than with the
 * Admin SDK, whose gRPC and Google Cloud dependencies are too heavy for this server's heap.
 */
@Component
@EnableConfigurationProperties(PushProperties.class)
class FcmClient {
  static final String ANDROID_PACKAGE = "dev.ysntrkc.focusflow";
  private static final Logger LOG = LoggerFactory.getLogger(FcmClient.class);
  private static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
  private static final Duration TIMEOUT = Duration.ofSeconds(10);
  private static final Duration TOKEN_MARGIN = Duration.ofMinutes(5);
  private static final int ATTEMPTS = 3;
  private static final long MAX_WAIT_SECONDS = 60;

  enum Outcome {
    SENT,
    /** The app was removed or registered elsewhere; the address is no longer any use. */
    GONE,
    FAILED
  }

  private record Account(String email, PrivateKey key, URI tokenUri) {}

  private record AccessToken(String value, Instant expiresAt) {}

  private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
  private final ObjectMapper json;
  private final Clock clock;
  private final URI fcmUrl;
  private final Account account;
  private final PushConfigResponse config;
  private AccessToken token;

  FcmClient(PushProperties properties, ObjectMapper json, Clock clock) {
    this.json = json;
    this.clock = clock;
    this.fcmUrl = properties.fcmUrl();
    Account loadedAccount = null;
    PushConfigResponse loadedConfig = null;
    if (exists(properties.serviceAccount()) && exists(properties.clientConfig())) {
      try {
        var secret = json.readTree(Files.readAllBytes(Path.of(properties.serviceAccount())));
        loadedConfig =
            clientConfig(json.readTree(Files.readAllBytes(Path.of(properties.clientConfig()))));
        if (!loadedConfig.projectId().equals(text(secret, "/project_id"))) {
          throw new IllegalStateException("The two files belong to different Firebase projects");
        }
        loadedAccount =
            new Account(
                text(secret, "/client_email"),
                privateKey(text(secret, "/private_key")),
                URI.create(text(secret, "/token_uri")));
      } catch (IOException | GeneralSecurityException | RuntimeException e) {
        // The timer matters more than its messages, so the api starts without them. No stack
        // trace: a parser may quote the file.
        LOG.error("Phone messages are off, the Firebase files are not usable: {}", reason(e));
        loadedConfig = null;
        loadedAccount = null;
      }
    }
    this.account = loadedAccount;
    this.config = loadedConfig;
    LOG.info("Phone messages are {}", config == null ? "off" : "on");
  }

  /** Empty when this server sends no phone messages. */
  Optional<PushConfigResponse> clientConfig() {
    return Optional.ofNullable(config);
  }

  Outcome send(String installationId, PushMessage message) throws InterruptedException {
    byte[] body =
        json.writeValueAsBytes(
            Map.of(
                "message",
                Map.of(
                    "fid",
                    installationId,
                    "data",
                    message.data(),
                    "android",
                    Map.of(
                        "priority",
                        "HIGH",
                        "collapseKey",
                        message.collapseKey(),
                        "ttl",
                        message.ttl().toSeconds() + "s"))));
    String error = "no answer";
    for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
      long wait = 1L << attempt;
      try {
        String bearer = accessToken();
        var reply =
            post(
                fcmUrl.resolve("/v1/projects/" + config.projectId() + "/messages:send"),
                "application/json",
                body,
                bearer);
        if (reply.statusCode() == 200) {
          return Outcome.SENT;
        }
        error = errorCode(reply);
        if (error.equals("UNREGISTERED") || error.equals("SENDER_ID_MISMATCH")) {
          return Outcome.GONE;
        }
        if (reply.statusCode() == 401) {
          forget(bearer);
        } else if (reply.statusCode() != 429 && reply.statusCode() < 500) {
          break;
        }
        wait = Math.max(wait, retryAfter(reply));
      } catch (IOException e) {
        error = e.toString();
      }
      if (attempt == ATTEMPTS || wait > MAX_WAIT_SECONDS) {
        break;
      }
      Thread.sleep(Duration.ofSeconds(wait));
    }
    LOG.warn("A phone message was not accepted: {}", error);
    return Outcome.FAILED;
  }

  private synchronized String accessToken() throws IOException, InterruptedException {
    Instant now = clock.instant();
    if (token == null || !token.expiresAt().minus(TOKEN_MARGIN).isAfter(now)) {
      String assertion =
          Jwts.builder()
              .issuer(account.email())
              .claim("scope", SCOPE)
              .claim("aud", account.tokenUri().toString())
              .issuedAt(Date.from(now))
              .expiration(Date.from(now.plus(Duration.ofHours(1))))
              .signWith(account.key(), Jwts.SIG.RS256)
              .compact();
      String form =
          "grant_type="
              + URLEncoder.encode(
                  "urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
              + "&assertion="
              + assertion;
      var reply =
          post(
              account.tokenUri(),
              "application/x-www-form-urlencoded",
              form.getBytes(StandardCharsets.UTF_8),
              null);
      if (reply.statusCode() != 200) {
        throw new IOException("Google refused the service account: " + reply.statusCode());
      }
      var issued = json.readTree(reply.body());
      token =
          new AccessToken(
              text(issued, "/access_token"),
              now.plusSeconds(issued.path("expires_in").asLong(3600)));
    }
    return token.value();
  }

  private synchronized void forget(String refused) {
    if (token != null && token.value().equals(refused)) {
      token = null;
    }
  }

  private HttpResponse<byte[]> post(URI uri, String type, byte[] body, String bearer)
      throws IOException, InterruptedException {
    var request =
        HttpRequest.newBuilder(uri)
            .timeout(TIMEOUT)
            .header("Content-Type", type)
            .POST(BodyPublishers.ofByteArray(body));
    if (bearer != null) {
      request.header("Authorization", "Bearer " + bearer);
    }
    return http.send(request.build(), BodyHandlers.ofByteArray());
  }

  /** FCM's own code when there is one; the HTTP status alone also means "wrong project". */
  private String errorCode(HttpResponse<byte[]> reply) {
    try {
      for (JsonNode detail : json.readTree(reply.body()).at("/error/details")) {
        if (detail.path("errorCode").isString()) {
          return detail.path("errorCode").asString();
        }
      }
    } catch (RuntimeException e) {
      // Not JSON, for example a proxy's page.
    }
    return "HTTP " + reply.statusCode();
  }

  private static long retryAfter(HttpResponse<?> reply) {
    try {
      return reply.headers().firstValue("Retry-After").map(Long::parseLong).orElse(0L);
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  private static PushConfigResponse clientConfig(JsonNode services) {
    for (JsonNode client : services.path("client")) {
      if (ANDROID_PACKAGE.equals(
          client.at("/client_info/android_client_info/package_name").asString(""))) {
        return new PushConfigResponse(
            text(services, "/project_info/project_id"),
            text(client, "/client_info/mobilesdk_app_id"),
            text(client, "/api_key/0/current_key"),
            text(services, "/project_info/project_number"));
      }
    }
    throw new IllegalStateException("No Android app " + ANDROID_PACKAGE);
  }

  private static PrivateKey privateKey(String pem) throws GeneralSecurityException {
    String body = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
    return KeyFactory.getInstance("RSA")
        .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
  }

  private static String text(JsonNode node, String pointer) {
    String value = node.at(pointer).asString("");
    if (value.isBlank()) {
      throw new IllegalStateException("Missing " + pointer);
    }
    return value;
  }

  private static boolean exists(String path) {
    return path != null && !path.isBlank() && Files.exists(Path.of(path));
  }

  private static String reason(Exception e) {
    return e instanceof IllegalStateException ? e.getMessage() : e.getClass().getSimpleName();
  }
}
