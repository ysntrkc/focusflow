package dev.ysntrkc.focusflow.auth;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
class DefaultRefreshTokenRevoker implements RefreshTokenRevoker {
  private final RefreshTokenRepository refreshTokens;

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void revokeOtherFamilies(UUID userId, UUID currentFamily, Instant at) {
    refreshTokens.lockUser(userId);
    refreshTokens.revokeOtherFamilies(userId, currentFamily, at);
  }
}
