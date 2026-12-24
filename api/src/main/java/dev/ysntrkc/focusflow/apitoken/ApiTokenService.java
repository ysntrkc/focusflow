package dev.ysntrkc.focusflow.apitoken;

import static java.sql.Timestamp.from;

import java.sql.Array;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.auth.TokenHasher;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.exception.UnauthenticatedException;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ApiTokenService {
  public static final String PREFIX = "ff_pat_";
  public static final String SCOPE_READ = "read";
  public static final String SCOPE_TASKS_WRITE = "tasks:write";
  public static final String SCOPE_RUNS_WRITE = "runs:write";
  public static final String SCOPE_WORDS_WRITE = "words:write";
  private static final List<String> ALLOWED_SCOPES =
      List.of(SCOPE_READ, SCOPE_TASKS_WRITE, SCOPE_RUNS_WRITE, SCOPE_WORDS_WRITE);
  private static final List<String> DEFAULT_SCOPES = List.of(SCOPE_READ);

  private final JdbcClient db;
  private final Clock clock;

  @Transactional
  public CreatedApiToken create(UUID owner, String name, int days) {
    return create(owner, name, days, DEFAULT_SCOPES);
  }

  @Transactional
  public CreatedApiToken create(UUID owner, String name, int days, List<String> requestedScopes) {
    if (days != 30 && days != 90 && days != 365) {
      throw new FieldViolationException("expiresInDays", "must be 30, 90 or 365");
    }
    List<String> scopes = normalizeScopes(requestedScopes);
    // Serialize quota checks and inserts for a user, without blocking FK checks.
    db.sql("SELECT id FROM users WHERE id = ? FOR NO KEY UPDATE")
        .param(owner)
        .query(UUID.class)
        .optional()
        .orElseThrow(() -> new UnauthenticatedException("Authentication is required"));
    Instant now = clock.instant();
    long active =
        db.sql(
                """
        SELECT count(*) FROM api_tokens WHERE user_id = ? AND revoked_at IS NULL AND expires_at > ?
        """)
            .params(owner, from(now))
            .query(Long.class)
            .single();
    if (active >= 10) {
      throw new BusinessRuleException("At most 10 active API tokens are allowed");
    }
    UUID id = UuidV7.generate();
    Instant expires = now.plus(days, ChronoUnit.DAYS);
    String raw = PREFIX + TokenHasher.newRawToken();
    db.sql(
            """
        INSERT INTO api_tokens (id, user_id, name, scopes, token_hash, created_at, expires_at)
        VALUES (?, ?, ?, ?, ?, ?, ?)
        """)
        .params(
            id,
            owner,
            name.strip(),
            scopes.toArray(String[]::new),
            TokenHasher.sha256Hex(raw),
            from(now),
            from(expires))
        .update();
    return new CreatedApiToken(id, name.strip(), scopes, now, expires, raw);
  }

  public List<ApiToken> list(UUID owner) {
    return db.sql(
            """
        SELECT id, name, scopes, created_at, expires_at, last_used_at
        FROM api_tokens WHERE user_id = ? AND revoked_at IS NULL AND expires_at > ?
        ORDER BY created_at DESC, id DESC
        """)
        .params(owner, from(clock.instant()))
        .query(
            (rs, row) ->
                new ApiToken(
                    rs.getObject("id", UUID.class),
                    rs.getString("name"),
                    readScopes(rs.getArray("scopes")),
                    rs.getTimestamp("created_at").toInstant(),
                    rs.getTimestamp("expires_at").toInstant(),
                    Optional.ofNullable(rs.getTimestamp("last_used_at"))
                        .map(java.sql.Timestamp::toInstant)
                        .orElse(null)))
        .list();
  }

  public void revoke(UUID owner, UUID id) {
    int updated =
        db.sql(
                """
        UPDATE api_tokens SET revoked_at = COALESCE(revoked_at, ?) WHERE id = ? AND user_id = ?
        """)
            .params(from(clock.instant()), id, owner)
            .update();
    if (updated == 0) {
      throw new ResourceNotFoundException("No such API token");
    }
  }

  public Optional<Use> authenticate(String digest) {
    Instant now = clock.instant();
    return db.sql(
            """
        SELECT id, user_id, scopes, last_used_at FROM api_tokens
        WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > ?
        """)
        .params(digest, from(now))
        .query(
            (rs, row) ->
                new Use(
                    rs.getObject("id", UUID.class),
                    rs.getObject("user_id", UUID.class),
                    Set.copyOf(readScopes(rs.getArray("scopes"))),
                    Optional.ofNullable(rs.getTimestamp("last_used_at"))
                        .map(java.sql.Timestamp::toInstant)
                        .orElse(null)))
        .optional();
  }

  public void touch(Use use) {
    Instant now = clock.instant();
    Instant threshold = now.minusSeconds(60);
    if (use.lastUsedAt() == null || !use.lastUsedAt().isAfter(threshold)) {
      db.sql(
              """
          UPDATE api_tokens SET last_used_at = ? WHERE id = ? AND revoked_at IS NULL
          AND (last_used_at IS NULL OR last_used_at <= ?)
          """)
          .params(from(now), use.id(), from(threshold))
          .update();
    }
  }

  private static List<String> normalizeScopes(List<String> requestedScopes) {
    if (requestedScopes == null) {
      return DEFAULT_SCOPES;
    }
    if (requestedScopes.isEmpty()) {
      throw new FieldViolationException("scopes", "must include at least one scope");
    }
    var seen = new LinkedHashSet<String>();
    for (String scope : requestedScopes) {
      if (scope == null || !ALLOWED_SCOPES.contains(scope)) {
        throw new FieldViolationException(
            "scopes", "must contain only read, tasks:write, runs:write, or words:write");
      }
      seen.add(scope);
    }
    // Task changes go through /mcp, which every caller needs read for.
    if (seen.contains(SCOPE_TASKS_WRITE) && !seen.contains(SCOPE_READ)) {
      throw new FieldViolationException("scopes", "tasks:write also needs read");
    }
    return ALLOWED_SCOPES.stream().filter(seen::contains).toList();
  }

  private static List<String> readScopes(Array array) throws SQLException {
    if (array == null) {
      return DEFAULT_SCOPES;
    }
    String[] values = (String[]) array.getArray();
    return Arrays.asList(values);
  }

  public record Use(UUID id, UUID userId, Set<String> scopes, Instant lastUsedAt) {}

  record ApiToken(
      UUID id,
      String name,
      List<String> scopes,
      Instant createdAt,
      Instant expiresAt,
      Instant lastUsedAt) {}

  record CreatedApiToken(
      UUID id,
      String name,
      List<String> scopes,
      Instant createdAt,
      Instant expiresAt,
      String token) {}
}
