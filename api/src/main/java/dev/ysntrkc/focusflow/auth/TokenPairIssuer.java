package dev.ysntrkc.focusflow.auth;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import org.springframework.stereotype.Component;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.security.JwtService;
import dev.ysntrkc.focusflow.user.User;
import dev.ysntrkc.focusflow.user.UserResponse;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
class TokenPairIssuer {
  static final Duration REFRESH_TTL = Duration.ofDays(30);
  private final RefreshTokenRepository refreshTokens;
  private final JwtService jwt;
  private final Clock clock;

  TokenPairResponse issue(User user, UUID familyId) {
    String raw = TokenHasher.newRawToken();
    RefreshToken token = new RefreshToken();
    token.setId(UuidV7.generate());
    token.setUserId(user.getId());
    token.setFamilyId(familyId);
    token.setTokenHash(TokenHasher.sha256Hex(raw));
    token.setExpiresAt(clock.instant().plus(REFRESH_TTL));
    refreshTokens.save(token);

    return new TokenPairResponse(
        jwt.issueAccessToken(user.getId(), user.getEmail(), user.getRole(), familyId),
        raw,
        JwtService.ACCESS_TTL.toSeconds(),
        UserResponse.from(user));
  }
}
