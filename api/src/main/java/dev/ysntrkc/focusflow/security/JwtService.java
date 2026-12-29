package dev.ysntrkc.focusflow.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import javax.crypto.SecretKey;

import dev.ysntrkc.focusflow.exception.UnauthenticatedException;
import dev.ysntrkc.focusflow.user.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/** Issues and verifies HS512 access tokens for the FocusFlow API. */
public class JwtService {
  public static final Duration ACCESS_TTL = Duration.ofMinutes(15);
  private static final String ISSUER = "focusflow";
  private static final String TOKEN_REJECTED = "Access token is invalid or has expired";

  private final Clock clock;
  private final SecretKey key;
  private final JwtParser parser;

  public JwtService(Clock clock, String secret) {
    this.clock = clock;
    this.key = requireHs512KeyMaterial(secret);
    this.parser =
        Jwts.parser()
            .verifyWith(key)
            .requireIssuer(ISSUER)
            .clock(() -> Date.from(clock.instant()))
            .sig()
            .clear()
            .add(Jwts.SIG.HS512)
            .and()
            // Accept no compression: jjwt inflates a payload with no size limit
            // (CVE-2026-142242), and no token issued here is compressed.
            .zip()
            .clear()
            .and()
            .build();
  }

  public String issueAccessToken(UUID userId, String email, Role role, UUID familyId) {
    Instant now = clock.instant();
    return Jwts.builder()
        .issuer(ISSUER)
        .subject(userId.toString())
        .claim("email", email)
        .claim("role", role.name())
        .claim("sid", familyId.toString())
        .issuedAt(Date.from(now))
        .expiration(Date.from(now.plus(ACCESS_TTL)))
        .signWith(key, Jwts.SIG.HS512)
        .compact();
  }

  public CurrentUser parse(String token) {
    try {
      Claims claims = parser.parseSignedClaims(token).getPayload();
      String subject = claims.getSubject();
      String email = claims.get("email", String.class);
      String role = claims.get("role", String.class);
      String family = claims.get("sid", String.class);
      Date expiration = claims.getExpiration();
      if (subject == null
          || email == null
          || role == null
          || family == null
          || expiration == null
          || !expiration.toInstant().isAfter(clock.instant())) {
        throw new UnauthenticatedException(TOKEN_REJECTED);
      }
      return new CurrentUser(
          UUID.fromString(subject),
          email,
          Role.valueOf(role),
          UUID.fromString(family),
          expiration.toInstant());
    } catch (JwtException | IllegalArgumentException e) {
      throw new UnauthenticatedException(TOKEN_REJECTED);
    }
  }

  private static SecretKey requireHs512KeyMaterial(String secret) {
    byte[] material;
    try {
      material = Base64.getDecoder().decode(secret);
    } catch (IllegalArgumentException e) {
      throw new IllegalStateException("app.jwt.secret must be valid base64. Check JWT_SECRET.");
    }
    if (material.length < 64) {
      throw new IllegalStateException(
          "app.jwt.secret must decode to at least 512 bits. Check JWT_SECRET.");
    }
    return Keys.hmacShaKeyFor(material);
  }
}
