package dev.ysntrkc.focusflow.oauth;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.ysntrkc.focusflow.oauth.ClientRegistry.VerifiedClient;
import dev.ysntrkc.focusflow.security.FixedWindowCounter;
import io.swagger.v3.oas.annotations.Hidden;

@Hidden
@RestController
class OAuthProtocolController {
  static final String AUTHORIZE = "/api/v1/oauth/authorize";
  static final String TOKEN = "/api/v1/oauth/token";
  private static final String REFERRER_POLICY = "Referrer-Policy";

  private static final CacheControl DISCOVERY_CACHE = CacheControl.maxAge(Duration.ofMinutes(5));
  private static final Pattern SHA256_CHALLENGE = Pattern.compile("[A-Za-z0-9_-]{43}");
  private final ClientRegistry registry;
  private final OAuthProperties properties;
  private final PendingAuthorizations pending;
  private final OAuthTokenStore tokens;
  private final FixedWindowCounter authorizeLimit;
  private final FixedWindowCounter tokenLimit;

  OAuthProtocolController(
      ClientRegistry registry,
      OAuthProperties properties,
      PendingAuthorizations pending,
      OAuthTokenStore tokens,
      Clock clock) {
    this.registry = registry;
    this.properties = properties;
    this.pending = pending;
    this.tokens = tokens;
    this.authorizeLimit = new FixedWindowCounter(60, Duration.ofMinutes(1), 10_000, clock);
    this.tokenLimit = new FixedWindowCounter(60, Duration.ofMinutes(1), 10_000, clock);
  }

  @GetMapping(OAuthProperties.AUTHORIZATION_METADATA)
  ResponseEntity<Map<String, Object>> authorizationMetadata() {
    String issuer = properties.issuer();
    return ResponseEntity.ok()
        .cacheControl(DISCOVERY_CACHE)
        .body(
            Map.of(
                "issuer",
                issuer,
                "authorization_endpoint",
                issuer + AUTHORIZE,
                "token_endpoint",
                issuer + TOKEN,
                "response_types_supported",
                List.of("code"),
                "grant_types_supported",
                List.of("authorization_code", "refresh_token"),
                "code_challenge_methods_supported",
                List.of("S256"),
                "token_endpoint_auth_methods_supported",
                List.of("none"),
                "client_id_metadata_document_supported",
                true,
                "authorization_response_iss_parameter_supported",
                true,
                "scopes_supported",
                List.of("read", "offline_access")));
  }

  @GetMapping({OAuthProperties.PROTECTED_METADATA + "/mcp", OAuthProperties.PROTECTED_METADATA})
  ResponseEntity<Map<String, Object>> protectedMetadata() {
    return ResponseEntity.ok()
        .cacheControl(DISCOVERY_CACHE)
        .body(
            Map.of(
                "resource",
                properties.resource(),
                "authorization_servers",
                List.of(properties.issuer()),
                "scopes_supported",
                PendingAuthorizations.READ,
                "bearer_methods_supported",
                List.of("header")));
  }

  @GetMapping(AUTHORIZE)
  ResponseEntity<?> authorize(
      @RequestParam MultiValueMap<String, String> params, HttpServletRequest request) {
    long retryAfter = authorizeLimit.count(request.getRemoteAddr());
    if (retryAfter > 0) {
      return limited(retryAfter);
    }
    VerifiedClient client;
    try {
      client = registry.verify(single(params, "client_id"), single(params, "redirect_uri"));
    } catch (UntrustedClientException | OAuthError e) {
      return ResponseEntity.badRequest()
          .contentType(MediaType.TEXT_PLAIN)
          .cacheControl(CacheControl.noStore())
          .header(REFERRER_POLICY, "no-referrer")
          .body(e.getMessage());
    }
    String location;
    try {
      rejectDuplicates(params);
      if (!"code".equals(params.getFirst("response_type"))) {
        throw new OAuthError(
            "unsupported_response_type", "Only response_type=code is supported", 400);
      }
      String challenge = params.getFirst("code_challenge");
      if (!"S256".equals(params.getFirst("code_challenge_method"))
          || challenge == null
          || !SHA256_CHALLENGE.matcher(challenge).matches()) {
        throw OAuthError.invalidRequest("A valid S256 code challenge is required");
      }
      String resource = params.getFirst("resource");
      if (resource != null && !properties.resource().equals(resource)) {
        throw OAuthError.invalidTarget();
      }
      // Requested scopes are not read: the user picks on the consent page, where tasks:write is
      // off by default. Metadata does not advertise it, so no client starts asking for it (or
      // sends it with the refresh token of a read-only grant) on its own.
      location =
          "/oauth/consent?request=" + pending.open(client, params.getFirst("state"), challenge);
    } catch (OAuthError e) {
      location =
          Redirects.error(
              client.redirectUri(),
              e.getError(),
              e.getMessage(),
              params.getFirst("state"),
              properties.issuer());
    }
    return ResponseEntity.status(HttpStatus.FOUND)
        .location(URI.create(location))
        .cacheControl(CacheControl.noStore())
        .header(REFERRER_POLICY, "no-referrer")
        .build();
  }

  @PostMapping(path = TOKEN, consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
  ResponseEntity<?> token(
      @RequestParam MultiValueMap<String, String> form, HttpServletRequest request) {
    long retryAfter = tokenLimit.count(request.getRemoteAddr());
    if (retryAfter > 0) {
      return limited(retryAfter);
    }
    if (request.getQueryString() != null && !request.getQueryString().isEmpty()) {
      throw OAuthError.invalidRequest("Parameters belong in the form body");
    }
    rejectDuplicates(form);
    String grantType = required(form, "grant_type");
    if (!"authorization_code".equals(grantType) && !"refresh_token".equals(grantType)) {
      throw new OAuthError(
          "unsupported_grant_type", "Use authorization_code or refresh_token", 400);
    }
    String client = form.getFirst("client_id");
    if (!registry.known(client)
        || request.getHeader(HttpHeaders.AUTHORIZATION) != null
        || form.containsKey("client_secret")
        || form.containsKey("client_assertion")
        || form.containsKey("client_assertion_type")) {
      throw new OAuthError(
          "invalid_client", "Use a supported public client without credentials", 401);
    }
    String resource = form.getFirst("resource");
    var response =
        "authorization_code".equals(grantType)
            ? pending.redeem(
                required(form, "code"),
                client,
                required(form, "redirect_uri"),
                required(form, "code_verifier"),
                resource)
            : tokens.refresh(
                required(form, "refresh_token"), client, resource, form.getFirst("scope"));
    return noStore(HttpStatus.OK.value()).body(response);
  }

  @ExceptionHandler(OAuthError.class)
  ResponseEntity<Map<String, String>> oauthError(OAuthError error) {
    return noStore(error.getStatus())
        .body(Map.of("error", error.getError(), "error_description", error.getMessage()));
  }

  private static ResponseEntity.BodyBuilder noStore(int status) {
    return ResponseEntity.status(status)
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.PRAGMA, "no-cache");
  }

  private static ResponseEntity<Map<String, String>> limited(long seconds) {
    return noStore(429)
        .header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
        .body(
            Map.of(
                "error",
                "temporarily_unavailable",
                "error_description",
                "Try again after the indicated delay"));
  }

  private static String required(MultiValueMap<String, String> params, String key) {
    String value = params.getFirst(key);
    if (value == null || value.isEmpty()) {
      throw OAuthError.invalidRequest("Missing " + key);
    }
    return value;
  }

  private static String single(MultiValueMap<String, String> params, String key) {
    List<String> values = params.get(key);
    if (values != null && values.size() > 1) {
      throw OAuthError.invalidRequest("Repeated OAuth parameter");
    }
    return params.getFirst(key);
  }

  private static void rejectDuplicates(MultiValueMap<String, String> params) {
    if (params.values().stream().anyMatch(values -> values.size() != 1)) {
      throw OAuthError.invalidRequest("Repeated OAuth parameter");
    }
  }
}
