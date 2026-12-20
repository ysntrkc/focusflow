package dev.ysntrkc.focusflow.settings;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface SettingsRepository extends JpaRepository<UserSettings, UUID> {

  @Modifying
  @Query(
      value =
          """
      INSERT INTO user_settings (user_id, created_at, updated_at) VALUES (:userId, :at, :at)
      ON CONFLICT (user_id) DO NOTHING
      """,
      nativeQuery = true)
  void initialize(UUID userId, Instant at);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT s FROM UserSettings s WHERE s.userId = :userId")
  Optional<UserSettings> lock(UUID userId);

  @Query("SELECT s.longBreakEvery FROM UserSettings s WHERE s.userId = :userId")
  Optional<Integer> findLongBreakEvery(UUID userId);
}
