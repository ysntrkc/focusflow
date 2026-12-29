package dev.ysntrkc.focusflow.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.ysntrkc.focusflow.exception.UnauthenticatedException;
import dev.ysntrkc.focusflow.user.Role;
import io.jsonwebtoken.Jwts;

@ExtendWith(MockitoExtension.class)
class JwtServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  private final String secret =
      Base64.getEncoder().encodeToString(Jwts.SIG.HS512.key().build().getEncoded());
  @Mock private Clock clock;

  @Test
  void should_roundTripTheUserFamilyAndExpiry_when_anAccessTokenIsIssued() {
    // Given
    given(clock.instant()).willReturn(NOW);
    var service = new JwtService(clock, secret);
    var principal =
        new CurrentUser(
            UUID.randomUUID(),
            "member@example.com",
            Role.USER,
            UUID.randomUUID(),
            NOW.plusSeconds(900));

    // When
    String token =
        service.issueAccessToken(
            principal.userId(), principal.email(), principal.role(), principal.familyId());

    // Then
    assertThat(service.parse(token)).isEqualTo(principal);
  }

  @Test
  void should_refuseAnExpiredToken_when_fifteenMinutesHaveElapsed() {
    // Given
    given(clock.instant()).willReturn(NOW, NOW.plusSeconds(900));
    var service = new JwtService(clock, secret);
    String token =
        service.issueAccessToken(
            UUID.randomUUID(), "member@example.com", Role.USER, UUID.randomUUID());

    // When / Then
    assertThatThrownBy(() -> service.parse(token)).isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_refuseAnOtherwiseValidToken_when_signedWithHs256() {
    // Given
    var service = new JwtService(Clock.fixed(NOW, ZoneOffset.UTC), secret);
    var key = new SecretKeySpec(Base64.getDecoder().decode(secret), "HmacSHA256");
    String token =
        Jwts.builder()
            .issuer("focusflow")
            .subject(UUID.randomUUID().toString())
            .claim("email", "member@example.com")
            .claim("role", "USER")
            .claim("sid", UUID.randomUUID().toString())
            .expiration(Date.from(NOW.plusSeconds(900)))
            .signWith(key, Jwts.SIG.HS256)
            .compact();

    // When / Then
    assertThatThrownBy(() -> service.parse(token)).isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_refuseAnOtherwiseValidToken_when_itsPayloadIsCompressed() {
    // Given
    var service = new JwtService(Clock.fixed(NOW, ZoneOffset.UTC), secret);
    var key = new SecretKeySpec(Base64.getDecoder().decode(secret), "HmacSHA512");
    String token =
        Jwts.builder()
            .issuer("focusflow")
            .subject(UUID.randomUUID().toString())
            .claim("email", "member@example.com")
            .claim("role", "USER")
            .claim("sid", UUID.randomUUID().toString())
            .expiration(Date.from(NOW.plusSeconds(900)))
            .compressWith(Jwts.ZIP.DEF)
            .signWith(key, Jwts.SIG.HS512)
            .compact();

    // When / Then
    assertThatThrownBy(() -> service.parse(token)).isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_failConstruction_when_theKeyIsMissingOrTooShort() {
    // Given
    String shortKey = Base64.getEncoder().encodeToString(new byte[32]);

    // When / Then
    assertThatThrownBy(() -> new JwtService(clock, "")).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> new JwtService(clock, shortKey))
        .isInstanceOf(IllegalStateException.class);
  }
}
