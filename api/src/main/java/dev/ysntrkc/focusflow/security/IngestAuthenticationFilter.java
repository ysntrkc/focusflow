package dev.ysntrkc.focusflow.security;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import dev.ysntrkc.focusflow.apitoken.ApiTokenService;
import dev.ysntrkc.focusflow.auth.TokenHasher;

public class IngestAuthenticationFilter extends OncePerRequestFilter {
  public static final int MAX_BODY_BYTES = 64 * 1024;
  private static final String BEARER = "Bearer ";
  private static final String RUNS_PREFIX = "/api/v1/ingest/runs/";
  private static final String HEARTBEAT_SUFFIX = "/heartbeat";
  private static final String WORD_COUNTS_PATH = "/api/v1/ingest/word-counts";

  private final ApiTokenService personal;
  private final FixedWindowCounter tokenLimit;
  private final FixedWindowCounter failedAuthLimit;

  public IngestAuthenticationFilter(ApiTokenService personal, Clock clock) {
    this.personal = personal;
    this.tokenLimit = new FixedWindowCounter(120, Duration.ofMinutes(1), 10_000, clock);
    this.failedAuthLimit = new FixedWindowCounter(30, Duration.ofMinutes(1), 10_000, clock);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    String remoteAddr = request.getRemoteAddr();
    long blocked = failedAuthLimit.waiting(remoteAddr);
    if (blocked > 0) {
      response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(blocked));
      reject(response, 429, "Try again after the indicated delay");
      return;
    }

    String bearer = personalBearer(request);
    ApiTokenService.Use use =
        bearer == null ? null : personal.authenticate(TokenHasher.sha256Hex(bearer)).orElse(null);
    if (use == null) {
      long wait = failedAuthLimit.count(remoteAddr);
      if (wait > 0) {
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(wait));
        reject(response, 429, "Try again after the indicated delay");
        return;
      }
      response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
      reject(response, 401, "A valid personal API token is required");
      return;
    }

    long wait = tokenLimit.count("pat:" + use.id());
    if (wait > 0) {
      response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(wait));
      reject(response, 429, "Try again after the indicated delay");
      return;
    }

    touch(use);

    String requiredScope = requiredScope(request);
    if (requiredScope == null) {
      reject(response, 404, "Endpoint not found");
      return;
    }
    if (!use.scopes().contains(requiredScope)) {
      response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"insufficient_scope\"");
      reject(response, 403, "Token lacks the required scope: " + requiredScope);
      return;
    }

    if (request.getContentLengthLong() > MAX_BODY_BYTES) {
      reject(response, 413, "Request body exceeds 64 KiB");
      return;
    }
    byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
    if (body.length > MAX_BODY_BYTES) {
      reject(response, 413, "Request body exceeds 64 KiB");
      return;
    }

    List<SimpleGrantedAuthority> authorities =
        use.scopes().stream().map(scope -> new SimpleGrantedAuthority("SCOPE_" + scope)).toList();
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(use.userId(), null, authorities));
    SecurityContextHolder.setContext(context);
    try {
      chain.doFilter(new CachedBodyRequest(request, body), response);
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  private static String requiredScope(HttpServletRequest request) {
    String contextPath = request.getContextPath();
    String uri = request.getRequestURI();
    String path =
        contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)
            ? uri.substring(contextPath.length())
            : uri;
    String method = request.getMethod();
    if ("POST".equals(method) && WORD_COUNTS_PATH.equals(path)) {
      return ApiTokenService.SCOPE_WORDS_WRITE;
    }
    if (path.startsWith(RUNS_PREFIX)) {
      String tail = path.substring(RUNS_PREFIX.length());
      if ("PUT".equals(method) && !tail.isEmpty() && tail.indexOf('/') < 0) {
        return ApiTokenService.SCOPE_RUNS_WRITE;
      }
      if ("POST".equals(method) && tail.endsWith(HEARTBEAT_SUFFIX)) {
        String idPart = tail.substring(0, tail.length() - HEARTBEAT_SUFFIX.length());
        if (!idPart.isEmpty() && idPart.indexOf('/') < 0) {
          return ApiTokenService.SCOPE_RUNS_WRITE;
        }
      }
    }
    return null;
  }

  private static String personalBearer(HttpServletRequest request) {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
      return null;
    }
    String raw = header.substring(BEARER.length());
    return raw.length() == 50
            && raw.startsWith(ApiTokenService.PREFIX)
            && raw.substring(7).matches("[A-Za-z0-9_-]{43}")
        ? raw
        : null;
  }

  private void touch(ApiTokenService.Use use) {
    try {
      personal.touch(use);
    } catch (DataAccessException ignored) {
      // Approximate last-use timestamp must not block valid ingest calls.
    }
  }

  private static void reject(HttpServletResponse response, int status, String message)
      throws IOException {
    response.setStatus(status);
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response.getWriter().write("{\"status\":" + status + ",\"detail\":\"" + message + "\"}");
  }

  private static final class CachedBodyRequest extends HttpServletRequestWrapper {
    private final byte[] body;

    CachedBodyRequest(HttpServletRequest request, byte[] body) {
      super(request);
      this.body = body;
    }

    @Override
    public ServletInputStream getInputStream() {
      var stream = new ByteArrayInputStream(body);
      return new ServletInputStream() {
        @Override
        public boolean isFinished() {
          return stream.available() == 0;
        }

        @Override
        public boolean isReady() {
          return true;
        }

        @Override
        public void setReadListener(ReadListener readListener) {}

        @Override
        public int read() {
          return stream.read();
        }
      };
    }

    @Override
    public BufferedReader getReader() {
      return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
    }

    @Override
    public int getContentLength() {
      return body.length;
    }

    @Override
    public long getContentLengthLong() {
      return body.length;
    }
  }
}
