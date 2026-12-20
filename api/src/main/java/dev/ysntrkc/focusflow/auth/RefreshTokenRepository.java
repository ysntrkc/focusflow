package dev.ysntrkc.focusflow.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
  Optional<RefreshToken> findByTokenHash(String tokenHash);

  // Rotation takes the user lock before the family lock. Logout only needs the family lock.
  default void lockUser(UUID id) {
    lockUser(id.hashCode());
  }

  default void lockFamily(UUID id) {
    lockFamily(id.hashCode());
  }

  @Query(value = "SELECT pg_advisory_xact_lock(6274402, :key)", nativeQuery = true)
  void lockUser(@Param("key") int key);

  @Query(value = "SELECT pg_advisory_xact_lock(6274401, :key)", nativeQuery = true)
  void lockFamily(@Param("key") int key);

  @Modifying
  @Query("UPDATE RefreshToken t SET t.revokedAt = :at WHERE t.id = :id AND t.revokedAt IS NULL")
  int revokeGeneration(@Param("id") UUID id, @Param("at") Instant at);

  @Modifying
  @Query(
      "UPDATE RefreshToken t SET t.revokedAt = :at WHERE t.familyId = :family AND t.revokedAt IS NULL")
  int revokeFamily(@Param("family") UUID family, @Param("at") Instant at);

  @Modifying
  @Query(
      """
      UPDATE RefreshToken t SET t.revokedAt = :at
      WHERE t.userId = :userId AND t.familyId <> :currentFamily AND t.revokedAt IS NULL
      """)
  void revokeOtherFamilies(
      @Param("userId") UUID userId,
      @Param("currentFamily") UUID currentFamily,
      @Param("at") Instant at);
}
