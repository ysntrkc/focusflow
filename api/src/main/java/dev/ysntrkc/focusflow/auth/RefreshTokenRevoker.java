package dev.ysntrkc.focusflow.auth;

import java.time.Instant;
import java.util.UUID;

public interface RefreshTokenRevoker {
  /** Revokes other families and holds the user's refresh lock until the caller commits. */
  void revokeOtherFamilies(UUID userId, UUID currentFamily, Instant at);
}
