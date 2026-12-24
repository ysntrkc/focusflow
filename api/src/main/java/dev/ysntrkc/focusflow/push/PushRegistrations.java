package dev.ysntrkc.focusflow.push;

import static java.sql.Timestamp.from;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class PushRegistrations {
  private final Clock clock;
  private final JdbcClient db;

  record Target(UUID familyId, String installationId) {}

  @Transactional
  public void save(UUID userId, UUID familyId, String installationId) {
    // Signing in again on the same phone starts a new family with the same installation.
    db.sql("DELETE FROM push_registrations WHERE installation_id = ? AND family_id <> ?")
        .params(installationId, familyId)
        .update();
    db.sql(
            """
        INSERT INTO push_registrations (family_id, user_id, installation_id, updated_at)
        VALUES (?, ?, ?, ?)
        ON CONFLICT (family_id) DO UPDATE
          SET installation_id = excluded.installation_id, updated_at = excluded.updated_at
        """)
        .params(familyId, userId, installationId, from(clock.instant()))
        .update();
  }

  @Transactional
  public void remove(UUID familyId) {
    db.sql("DELETE FROM push_registrations WHERE family_id = ?").param(familyId).update();
  }

  @Transactional
  public void forget(String installationId) {
    db.sql("DELETE FROM push_registrations WHERE installation_id = ?")
        .param(installationId)
        .update();
  }

  /** Only devices that are still signed in. */
  @Transactional(readOnly = true)
  public List<Target> targets(UUID userId) {
    return db.sql(
            """
        SELECT p.family_id, p.installation_id FROM push_registrations p
        WHERE p.user_id = ? AND EXISTS (
          SELECT 1 FROM refresh_tokens live WHERE live.family_id = p.family_id
          AND live.expires_at > ? AND live.revoked_at IS NULL)
        """)
        .params(userId, from(clock.instant()))
        .query(Target.class)
        .list();
  }
}
