package dev.ysntrkc.focusflow.oauth;

import static java.sql.Timestamp.from;

import java.time.Clock;
import java.time.temporal.ChronoUnit;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
class TokenCleanupJob {
  private final Clock clock;
  private final JdbcClient db;

  @Scheduled(cron = "${app.auth.token-cleanup-cron}", zone = "UTC")
  @Transactional
  public void sweep() {
    var now = clock.instant();
    var monthAgo = from(now.minus(30, ChronoUnit.DAYS));
    db.sql(
            """
        DELETE FROM oauth_grants g WHERE revoked_at < ?
          OR (created_at < ? AND NOT EXISTS (
             SELECT 1 FROM oauth_tokens t
             WHERE t.grant_id = g.id AND t.kind = 'REFRESH' AND t.expires_at >= ?))
        """)
        .params(monthAgo, monthAgo, monthAgo)
        .update();
    db.sql(
            """
        DELETE FROM oauth_tokens t WHERE (t.kind = 'ACCESS' AND t.expires_at < ?)
          OR (t.kind = 'REFRESH' AND t.expires_at < ? AND NOT EXISTS (
             SELECT 1 FROM oauth_tokens live WHERE live.grant_id = t.grant_id
             AND live.kind = 'REFRESH' AND live.spent_at IS NULL AND live.expires_at > ?))
        """)
        .params(from(now.minus(7, ChronoUnit.DAYS)), monthAgo, from(now))
        .update();
    db.sql("DELETE FROM api_tokens WHERE expires_at < ? OR revoked_at < ?")
        .params(monthAgo, monthAgo)
        .update();
    db.sql("DELETE FROM assistant_previews WHERE expires_at < ?")
        .param(from(now.minus(1, ChronoUnit.DAYS)))
        .update();
    // Preserve reuse detection for a session family as long as any live generation exists.
    db.sql(
            """
        DELETE FROM refresh_tokens t WHERE t.expires_at < ? AND NOT EXISTS (
          SELECT 1 FROM refresh_tokens live WHERE live.family_id = t.family_id
          AND live.expires_at > ? AND live.revoked_at IS NULL)
        """)
        .params(monthAgo, from(now))
        .update();
    // A phone whose session has ended gets no more messages, so its address is not kept.
    db.sql(
            """
        DELETE FROM push_registrations p WHERE NOT EXISTS (
          SELECT 1 FROM refresh_tokens live WHERE live.family_id = p.family_id
          AND live.expires_at > ? AND live.revoked_at IS NULL)
        """)
        .param(from(now))
        .update();
  }
}
