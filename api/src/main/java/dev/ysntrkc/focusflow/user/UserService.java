package dev.ysntrkc.focusflow.user;

import java.time.Clock;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.auth.RefreshTokenRevoker;
import dev.ysntrkc.focusflow.exception.IncorrectCurrentPasswordException;
import dev.ysntrkc.focusflow.exception.UnauthenticatedException;
import dev.ysntrkc.focusflow.security.BcryptLength;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class UserService {
  private final UserRepository users;
  private final PasswordEncoder passwords;
  private final RefreshTokenRevoker refreshTokens;
  private final Clock clock;

  @Transactional(readOnly = true)
  public UserResponse profile(UUID userId) {
    return UserResponse.from(require(userId));
  }

  @Transactional
  public UserResponse updateProfile(UUID userId, UpdateProfileRequest request) {
    User user = require(userId);
    if (request.displayName() != null) {
      user.setDisplayName(request.displayName());
    }
    return UserResponse.from(user);
  }

  @Transactional
  public void changePassword(UUID userId, UUID currentFamily, ChangePasswordRequest request) {
    User user = require(userId);
    String oldHash = user.getPasswordHash();
    if (!BcryptLength.Validator.fits(request.currentPassword())
        || !passwords.matches(request.currentPassword(), oldHash)) {
      throw incorrectPassword();
    }

    String replacement = passwords.encode(request.newPassword());
    // The sweep holds the same user lock as login and rotation until this transaction commits.
    refreshTokens.revokeOtherFamilies(userId, currentFamily, clock.instant());
    if (users.findPasswordHashById(userId).filter(oldHash::equals).isEmpty()) {
      throw incorrectPassword();
    }
    user.setPasswordHash(replacement);
  }

  private User require(UUID userId) {
    return users
        .findById(userId)
        .orElseThrow(() -> new UnauthenticatedException("Authentication is required"));
  }

  private static IncorrectCurrentPasswordException incorrectPassword() {
    return new IncorrectCurrentPasswordException("Current password is incorrect");
  }
}
