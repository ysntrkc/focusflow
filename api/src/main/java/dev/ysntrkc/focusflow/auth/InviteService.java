package dev.ysntrkc.focusflow.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.exception.UnauthenticatedException;
import dev.ysntrkc.focusflow.user.UserRepository;

@Service
class InviteService {
  static final String REFUSAL = "Invitation is not valid";

  private final InviteRepository invites;
  private final UserRepository users;
  private final Clock clock;
  private final String bootstrapCode;
  private final String publicUrl;

  InviteService(
      InviteRepository invites,
      UserRepository users,
      Clock clock,
      @Value("${app.auth.bootstrap-invite-code:}") String bootstrapCode,
      @Value("${app.public-url}") String publicUrl) {
    this.invites = invites;
    this.users = users;
    this.clock = clock;
    this.bootstrapCode = bootstrapCode;
    this.publicUrl = publicUrl.replaceAll("/+$", "");
  }

  @Transactional
  public InviteResponse issue(UUID createdBy, CreateInviteRequest request) {
    String rawCode = TokenHasher.newRawToken();
    Invite invite = new Invite();
    invite.setId(UuidV7.generate());
    invite.setCodeHash(TokenHasher.sha256Hex(rawCode));
    invite.setCreatedBy(createdBy);
    invite.setEmail(request.email());
    invite.setExpiresAt(clock.instant().plus(Duration.ofDays(request.expiresInDays())));
    Invite saved = invites.save(invite);
    return new InviteResponse(
        saved.getId(),
        rawCode,
        publicUrl + "/register#code=" + rawCode,
        saved.getEmail(),
        saved.getExpiresAt());
  }

  @Transactional(readOnly = true)
  public List<InviteSummaryResponse> list() {
    Instant now = clock.instant();
    return invites.findAllByOrderByCreatedAtDescIdDesc().stream()
        .map(
            invite ->
                new InviteSummaryResponse(
                    invite.getId(), invite.getEmail(), invite.getExpiresAt(), invite.status(now)))
        .toList();
  }

  @Transactional
  public void revoke(UUID id) {
    if (invites.revokePending(id, clock.instant()) == 0) {
      if (!invites.existsById(id)) {
        throw new ResourceNotFoundException("No such invite");
      }
      throw new BusinessRuleException("Only pending invites can be revoked");
    }
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public boolean isBootstrapCode(String rawCode) {
    if (bootstrapCode.isBlank()
        || !MessageDigest.isEqual(
            bootstrapCode.getBytes(StandardCharsets.UTF_8),
            rawCode.getBytes(StandardCharsets.UTF_8))) {
      return false;
    }
    users.lockBootstrap();
    return !users.existsBy();
  }

  @Transactional(readOnly = true)
  public Invite requireOpenInvite(String rawCode, String email) {
    Invite invite =
        invites
            .findByCodeHash(TokenHasher.sha256Hex(rawCode))
            .orElseThrow(() -> new UnauthenticatedException(REFUSAL));
    if (invite.status(clock.instant()) != Invite.Status.PENDING
        || !matchesBoundEmail(invite.getEmail(), email)) {
      throw new UnauthenticatedException(REFUSAL);
    }
    return invite;
  }

  @Transactional
  public void markAccepted(Invite invite, UUID userId) {
    if (invites.markAccepted(invite.getId(), userId, clock.instant()) == 0) {
      throw new UnauthenticatedException(REFUSAL);
    }
  }

  private static boolean matchesBoundEmail(String bound, String submitted) {
    return bound == null
        || bound.toLowerCase(Locale.ROOT).equals(submitted.toLowerCase(Locale.ROOT));
  }
}
