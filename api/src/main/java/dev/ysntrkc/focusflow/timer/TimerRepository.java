package dev.ysntrkc.focusflow.timer;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface TimerRepository extends JpaRepository<TimerRow, UUID> {

  @Modifying
  @Query(
      value =
          """
      INSERT INTO timer_states (user_id, created_at, updated_at) VALUES (:userId, :at, :at)
      ON CONFLICT (user_id) DO NOTHING
      """,
      nativeQuery = true)
  void initialize(UUID userId, Instant at);

  @Query(
      value = "SELECT * FROM timer_states WHERE user_id = :userId FOR UPDATE",
      nativeQuery = true)
  Optional<TimerRow> lock(UUID userId);

  @Query(
      value = "SELECT user_id FROM timer_states WHERE status = 'RUNNING' AND ends_at <= :now",
      nativeQuery = true)
  List<UUID> findDue(Instant now);

  @Query(
      value =
          """
      SELECT kind FROM timer_commands WHERE user_id = :userId AND command_id = :commandId
      """,
      nativeQuery = true)
  Optional<String> findReceiptKind(UUID userId, UUID commandId);

  default Optional<ReceiptKind> receiptKind(UUID userId, UUID commandId) {
    return findReceiptKind(userId, commandId).map(ReceiptKind::valueOf);
  }

  enum ReceiptKind {
    COMMAND,
    OFFLINE_SYNC,
    CONSUMED_COMMAND
  }

  @Modifying
  @Query(
      value =
          """
      INSERT INTO timer_commands
        (user_id, command_id, applied_at, applied_version, previous_user_changed_version, stored_session_id)
      VALUES (:userId, :commandId, :at, :version, :previousChange, :storedSessionId)
      """,
      nativeQuery = true)
  void record(
      UUID userId,
      UUID commandId,
      Instant at,
      long version,
      long previousChange,
      UUID storedSessionId);

  @Modifying
  @Query(
      value =
          """
      INSERT INTO timer_commands (user_id, command_id, applied_at, applied_version, kind)
      VALUES (:userId, :syncId, :at, :version, 'OFFLINE_SYNC')
      """,
      nativeQuery = true)
  void recordSync(UUID userId, UUID syncId, Instant at, long version);

  @Query(
      value =
          """
      SELECT EXISTS (
        SELECT 1 FROM timer_commands
        WHERE user_id = :userId AND command_id = ANY(CAST(:ids AS uuid[])) AND kind = 'OFFLINE_SYNC'
      )
      """,
      nativeQuery = true)
  boolean hasSyncReceipt(UUID userId, UUID[] ids);

  @Modifying
  @Query(
      value =
          """
      INSERT INTO timer_commands (user_id, command_id, applied_at, applied_version, kind)
      SELECT :userId, unnest(CAST(:ids AS uuid[])), :at, :version, 'CONSUMED_COMMAND'
      ON CONFLICT (user_id, command_id) DO NOTHING
      """,
      nativeQuery = true)
  void recordConsumed(UUID userId, UUID[] ids, Instant at, long version);

  @Query(
      value =
          """
      SELECT command_id AS "id", applied_at AS "appliedAt", applied_version AS "version",
        previous_user_changed_version AS "previousChange", stored_session_id AS "storedSessionId"
      FROM timer_commands
      WHERE user_id = :userId AND kind = 'COMMAND'
      ORDER BY applied_version DESC
      """,
      nativeQuery = true)
  List<AppliedCommand> recentCommands(UUID userId);

  interface AppliedCommand {
    UUID getId();

    Instant getAppliedAt();

    long getVersion();

    Long getPreviousChange();

    UUID getStoredSessionId();
  }

  @Modifying
  @Query(
      value =
          """
      DELETE FROM timer_commands
      WHERE user_id = :userId AND kind = 'COMMAND' AND applied_version <= (
        SELECT applied_version FROM timer_commands WHERE user_id = :userId AND kind = 'COMMAND'
        ORDER BY applied_version DESC OFFSET 200 LIMIT 1
      )
      """,
      nativeQuery = true)
  void prune(UUID userId);
}
