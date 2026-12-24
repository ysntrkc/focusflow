package dev.ysntrkc.focusflow.security;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import dev.ysntrkc.focusflow.apitoken.ApiTokenService;
import dev.ysntrkc.focusflow.auth.TokenHasher;
import dev.ysntrkc.focusflow.oauth.OAuthProperties;
import dev.ysntrkc.focusflow.oauth.OAuthTokenStore;

public class McpAuthenticationFilter extends OncePerRequestFilter {
  public static final String RPC_METHOD = McpAuthenticationFilter.class.getName() + ".method";
  public static final String TOOL = McpAuthenticationFilter.class.getName() + ".tool";
  public static final String SCOPE_AUTHORITY = "SCOPE_";
  private static final Logger LOG = LoggerFactory.getLogger(McpAuthenticationFilter.class);
  private static final String BEARER = "Bearer ";
  private static final int PREFIX_LENGTH = 12;
  private final OAuthProperties properties;
  private final ApiTokenService personal;
  private final OAuthTokenStore oauth;
  private final FixedWindowCounter limit;
  private final FixedWindowCounter misses;

  public McpAuthenticationFilter(
      OAuthProperties properties, ApiTokenService personal, OAuthTokenStore oauth, Clock clock) {
    this.properties = properties;
    this.personal = personal;
    this.oauth = oauth;
    limit = new FixedWindowCounter(60, Duration.ofMinutes(1), 10_000, clock);
    // Unknown bearers cost a database lookup each: an address that keeps guessing is refused first.
    misses = new FixedWindowCounter(100, Duration.ofMinutes(1), 10_000, clock);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    long start = System.nanoTime();
    String bearer = bearer(request);
    String prefix = bearer == null ? "-" : bearer.substring(0, PREFIX_LENGTH);
    int status = 500;
    try {
      var origins = Collections.list(request.getHeaders(HttpHeaders.ORIGIN));
      if (!origins.isEmpty() && !origins.equals(List.of(properties.issuer()))) {
        reject(response, 403, "Origin does not match the public origin");
      } else if (!"POST".equals(request.getMethod())) {
        response.setHeader(HttpHeaders.ALLOW, "POST");
        reject(response, 405, "Use POST for MCP requests");
      } else {
        if (bearer != null) {
          long guessing = misses.waiting(request.getRemoteAddr());
          if (guessing > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(guessing));
            reject(response, 429, "Try again after the indicated delay");
            status = 429;
            return;
          }
          String digest = TokenHasher.sha256Hex(bearer);
          Use use = resolve(bearer, digest);
          if (use == null) {
            misses.count(request.getRemoteAddr());
          } else {
            // Per grant, not per access token: a refresh mints a new token without spending the
            // old.
            long wait = limit.count(use.budget());
            if (wait > 0) {
              response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(wait));
              reject(response, 429, "Try again after the indicated delay");
              status = 429;
              return;
            }
            if (!use.scopes().contains(ApiTokenService.SCOPE_READ)) {
              response.setHeader(
                  HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"insufficient_scope\"");
              reject(response, 403, "Token lacks the required read scope");
              status = 403;
              return;
            }
            touch(use);
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                    use.owner(),
                    null,
                    use.scopes().stream()
                        .map(scope -> new SimpleGrantedAuthority(SCOPE_AUTHORITY + scope))
                        .toList()));
            SecurityContextHolder.setContext(context);
          }
        }
        chain.doFilter(request, response);
      }
      status = response.getStatus();
    } finally {
      LOG.info(
          "MCP method={} tool={} status={} durationMs={} tokenPrefix={}",
          request.getAttribute(RPC_METHOD),
          request.getAttribute(TOOL),
          status,
          Duration.ofNanos(System.nanoTime() - start).toMillis(),
          prefix);
    }
  }

  private static String bearer(HttpServletRequest request) {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
      return null;
    }
    String raw = header.substring(BEARER.length());
    // Each recognized prefix is seven characters, followed by 256 base64url bits.
    return raw.length() == 50
            && (raw.startsWith(ApiTokenService.PREFIX)
                || raw.startsWith(OAuthTokenStore.ACCESS_PREFIX))
            && raw.substring(7).matches("[A-Za-z0-9_-]{43}")
        ? raw
        : null;
  }

  private Use resolve(String raw, String digest) {
    if (raw.startsWith(ApiTokenService.PREFIX)) {
      return personal
          .authenticate(digest)
          .map(
              use ->
                  new Use(use.userId(), use.scopes(), "pat:" + use.id(), () -> personal.touch(use)))
          .orElse(null);
    }
    if (raw.startsWith(OAuthTokenStore.ACCESS_PREFIX)) {
      return oauth
          .authenticate(digest)
          .map(
              use ->
                  new Use(
                      use.userId(), use.scopes(), "grant:" + use.grantId(), () -> oauth.touch(use)))
          .orElse(null);
    }
    return null;
  }

  private static void touch(Use use) {
    try {
      use.touch().run();
    } catch (DataAccessException ignored) {
      // Last-use timestamps are approximate. An unavailable touch must not block a valid call.
    }
  }

  public static void challenge(HttpServletResponse response, OAuthProperties properties)
      throws IOException {
    response.setHeader(
        HttpHeaders.WWW_AUTHENTICATE,
        "Bearer resource_metadata=\""
            + properties.issuer()
            + OAuthProperties.PROTECTED_METADATA
            + "/mcp\"");
    reject(response, 401, "A valid MCP bearer is required");
  }

  private static void reject(HttpServletResponse response, int status, String message)
      throws IOException {
    response.setStatus(status);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.getWriter().write("{\"error\":\"" + message + "\"}");
  }

  private record Use(UUID owner, Set<String> scopes, String budget, Runnable touch) {}
}
