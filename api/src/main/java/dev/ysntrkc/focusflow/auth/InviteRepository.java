package dev.ysntrkc.focusflow.auth;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface InviteRepository extends JpaRepository<Invite, UUID> {
  Optional<Invite> findByCodeHash(String codeHash);

  List<Invite> findAllByOrderByCreatedAtDescIdDesc();

  // The conditional writes make concurrent redemption and revocation mutually exclusive.
  @Modifying(flushAutomatically = true)
  @Query(
      """
      UPDATE Invite i SET i.acceptedAt = :at, i.acceptedBy = :userId, i.updatedAt = :at
      WHERE i.id = :id AND i.acceptedAt IS NULL AND i.revokedAt IS NULL AND i.expiresAt > :at
      """)
  int markAccepted(@Param("id") UUID id, @Param("userId") UUID userId, @Param("at") Instant at);

  @Modifying
  @Query(
      """
      UPDATE Invite i SET i.revokedAt = :at, i.updatedAt = :at
      WHERE i.id = :id AND i.acceptedAt IS NULL AND i.revokedAt IS NULL AND i.expiresAt > :at
      """)
  int revokePending(@Param("id") UUID id, @Param("at") Instant at);
}
