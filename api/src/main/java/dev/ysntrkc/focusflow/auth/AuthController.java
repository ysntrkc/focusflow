package dev.ysntrkc.focusflow.auth;

import java.time.Duration;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.exception.UnauthenticatedException;
import dev.ysntrkc.focusflow.security.AuthRateLimiter;
import dev.ysntrkc.focusflow.security.CurrentUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(value = AuthController.AUTH_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
class AuthController {
  static final String AUTH_PATH = "/api/v1/auth";
  private static final String REFRESH_COOKIE = "ff_refresh";
  private static final String TRANSPORT = "X-Refresh-Transport";

  private final AuthService authService;
  private final RefreshRotationService rotation;
  private final AuthRateLimiter rateLimiter;
  private final Environment environment;

  @PostMapping("/register")
  @ResponseStatus(HttpStatus.CREATED)
  TokenPairResponse register(
      @Valid @RequestBody RegisterRequest request,
      @RequestHeader(name = TRANSPORT, required = false) String transport,
      @RequestHeader(name = Language.HEADER, required = false) String language,
      HttpServletRequest http,
      HttpServletResponse response) {
    checkAttempt(http, request.email());
    return send(authService.register(request, Language.fromHeader(language)), transport, response);
  }

  @PostMapping("/login")
  TokenPairResponse login(
      @Valid @RequestBody LoginRequest request,
      @RequestHeader(name = TRANSPORT, required = false) String transport,
      HttpServletRequest http,
      HttpServletResponse response) {
    checkAttempt(http, request.email());
    return send(authService.login(request), transport, response);
  }

  @PostMapping("/refresh")
  TokenPairResponse refresh(
      @Valid @RequestBody(required = false) RefreshRequest request,
      @RequestHeader(name = TRANSPORT, required = false) String transport,
      @Parameter(description = "Used when X-Refresh-Transport is omitted")
          @CookieValue(name = REFRESH_COOKIE, required = false)
          String cookie,
      HttpServletRequest http,
      HttpServletResponse response) {
    rateLimiter.checkRefresh(http.getRemoteAddr());
    String token = presentedToken(request, transport, cookie);
    if (token == null || token.isBlank() || token.length() > 200) {
      throw new UnauthenticatedException(RefreshRotationService.INVALID_SESSION);
    }
    return send(rotation.refresh(token), transport, response);
  }

  @PostMapping("/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @SecurityRequirement(name = "bearerAuth")
  void logout(
      @AuthenticationPrincipal CurrentUser principal,
      @Valid @RequestBody(required = false) RefreshRequest request,
      @RequestHeader(name = TRANSPORT, required = false) String transport,
      @CookieValue(name = REFRESH_COOKIE, required = false) String cookie,
      HttpServletResponse response) {
    CurrentUser user = CurrentUser.require(principal);
    String token = presentedToken(request, transport, cookie);
    if (token != null && !token.isBlank() && token.length() <= 200) {
      rotation.logout(user.userId(), token);
    }
    if (!isBody(transport)) {
      setCookie(response, "", Duration.ZERO);
    }
  }

  private void checkAttempt(HttpServletRequest http, String email) {
    rateLimiter.checkClient(http.getRemoteAddr());
    rateLimiter.checkAccount(email);
  }

  private static boolean isBody(String transport) {
    return "body".equalsIgnoreCase(transport);
  }

  private static String presentedToken(RefreshRequest request, String transport, String cookie) {
    if (isBody(transport)) {
      return request == null ? null : request.refreshToken();
    }
    return cookie;
  }

  private TokenPairResponse send(
      TokenPairResponse pair, String transport, HttpServletResponse response) {
    if (isBody(transport)) {
      return pair;
    }
    setCookie(response, pair.refreshToken(), TokenPairIssuer.REFRESH_TTL);
    return pair.withoutRefreshToken();
  }

  private void setCookie(HttpServletResponse response, String value, Duration maxAge) {
    var cookie =
        ResponseCookie.from(REFRESH_COOKIE, value)
            .httpOnly(true)
            .secure(environment.matchesProfiles("prod"))
            .sameSite("Strict")
            .path(AUTH_PATH)
            .maxAge(maxAge)
            .build();
    response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
  }
}
