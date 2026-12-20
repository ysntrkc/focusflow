package dev.ysntrkc.focusflow.auth;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.exception.UnauthenticatedException;
import dev.ysntrkc.focusflow.user.User;
import dev.ysntrkc.focusflow.user.UserRepository;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class RefreshRotationService {
  static final String INVALID_SESSION = "Session is no longer valid";
  private static final Logger LOG = LoggerFactory.getLogger(RefreshRotationService.class);

  private final UserRepository users;
  private final RefreshTokenRepository tokens;
  private final TokenPairIssuer issuer;
  private final Clock clock;

  // A replay refusal must commit the family revocation.
  @Transactional(noRollbackFor = UnauthenticatedException.class)
  public TokenPairResponse refresh(String rawToken) {
    RefreshToken stored =
        tokens
            .findByTokenHash(TokenHasher.sha256Hex(rawToken))
            .orElseThrow(() -> new UnauthenticatedException(INVALID_SESSION));
    User user =
        users
            .findById(stored.getUserId())
            .orElseThrow(() -> new UnauthenticatedException(INVALID_SESSION));

    tokens.lockUser(user.getId());
    tokens.lockFamily(stored.getFamilyId());
    Instant now = clock.instant();
    if (stored.getRevokedAt() != null) {
      throw endFamily(stored.getFamilyId(), now);
    }
    if (!stored.getExpiresAt().isAfter(now)) {
      throw new UnauthenticatedException(INVALID_SESSION);
    }
    // A caller may have spent the generation while this request waited for the locks.
    if (tokens.revokeGeneration(stored.getId(), now) == 0) {
      throw endFamily(stored.getFamilyId(), now);
    }
    return issuer.issue(user, stored.getFamilyId());
  }

  @Transactional
  public void logout(UUID userId, String rawToken) {
    tokens
        .findByTokenHash(TokenHasher.sha256Hex(rawToken))
        .filter(token -> token.getUserId().equals(userId))
        .ifPresent(
            token -> {
              tokens.lockFamily(token.getFamilyId());
              tokens.revokeFamily(token.getFamilyId(), clock.instant());
            });
  }

  private UnauthenticatedException endFamily(UUID family, Instant now) {
    LOG.warn("Refresh token reuse detected for family {}", family);
    tokens.revokeFamily(family, now);
    return new UnauthenticatedException(INVALID_SESSION);
  }
}
