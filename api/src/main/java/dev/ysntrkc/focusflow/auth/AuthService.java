package dev.ysntrkc.focusflow.auth;

import java.util.Optional;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.UnauthenticatedException;
import dev.ysntrkc.focusflow.security.BcryptLength;
import dev.ysntrkc.focusflow.tag.DefaultTags;
import dev.ysntrkc.focusflow.user.Role;
import dev.ysntrkc.focusflow.user.User;
import dev.ysntrkc.focusflow.user.UserRepository;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class AuthService {
  // Unknown addresses still pay for a bcrypt comparison at the same cost.
  private static final String DUMMY_HASH =
      "$2a$12$C6UzMDM.H6dfI/f/IKcEe.Nx1Xo9dZ9J7uHhKPEHOoU0JZ2f5R0kK";
  private static final String INVALID_CREDENTIALS = "Email or password is incorrect";

  private final UserRepository userRepository;
  private final RefreshTokenRepository refreshTokenRepository;
  private final InviteService inviteService;
  private final PasswordEncoder passwordEncoder;
  private final TokenPairIssuer tokenPairIssuer;
  private final DefaultTags defaultTags;

  @Transactional
  public TokenPairResponse register(RegisterRequest request, Language language) {
    boolean bootstrap = inviteService.isBootstrapCode(request.inviteCode());
    Invite invite =
        bootstrap ? null : inviteService.requireOpenInvite(request.inviteCode(), request.email());
    if (userRepository.findByEmail(request.email()).isPresent()) {
      throw new UnauthenticatedException(InviteService.REFUSAL);
    }

    User user = new User();
    user.setId(UuidV7.generate());
    user.setEmail(request.email());
    user.setPasswordHash(passwordEncoder.encode(request.password()));
    user.setDisplayName(request.displayName());
    user.setRole(bootstrap ? Role.ADMIN : Role.USER);
    User saved = insert(user);
    defaultTags.createFor(saved.getId(), language);
    if (invite != null) {
      inviteService.markAccepted(invite, saved.getId());
    }
    return tokenPairIssuer.issue(saved, UUID.randomUUID());
  }

  private User insert(User user) {
    try {
      return userRepository.saveAndFlush(user);
    } catch (DataIntegrityViolationException e) {
      if (e.getCause() instanceof ConstraintViolationException violation
          && "idx_users_email".equals(violation.getConstraintName())) {
        throw new UnauthenticatedException(InviteService.REFUSAL);
      }
      throw e;
    }
  }

  @Transactional
  public TokenPairResponse login(LoginRequest request) {
    boolean fits = BcryptLength.Validator.fits(request.password());
    Optional<User> found = userRepository.findByEmail(request.email());
    String hash = found.map(User::getPasswordHash).orElse(DUMMY_HASH);
    boolean matches = passwordEncoder.matches(fits ? request.password() : "invalid-password", hash);
    if (found.isEmpty() || !fits || !matches) {
      throw new UnauthenticatedException(INVALID_CREDENTIALS);
    }
    User user = found.get();
    // A password change may have committed during bcrypt. Re-read under its lock before minting.
    refreshTokenRepository.lockUser(user.getId());
    if (userRepository.findPasswordHashById(user.getId()).filter(hash::equals).isEmpty()) {
      throw new UnauthenticatedException(INVALID_CREDENTIALS);
    }
    return tokenPairIssuer.issue(user, UUID.randomUUID());
  }
}
