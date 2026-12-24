package dev.ysntrkc.focusflow.oauth;

import static java.sql.Timestamp.from;

import java.net.URI;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.annotation.JsonProperty;

import dev.ysntrkc.focusflow.auth.TokenHasher;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class OAuthTokenStore {
  public static final String ACCESS_PREFIX = "ff_oat_";
  private static final String REFRESH_PREFIX = "ff_ort_";

  private final Clock clock;
  private final JdbcClient db;
  private final OAuthProperties properties;

  @Transactional
  public IssuedGrant issueGrant(PendingAuthorizations.Pending request, List<String> scopes) {
    UUID grant = UuidV7.generate();
    Instant now = clock.instant();
    db.sql(
            """
        INSERT INTO oauth_grants (id, user_id, client_id, client_name, redirect_uri, resource, scopes, created_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        """)
        .params(
            grant,
            request.user(),
            request.client().id(),
            request.client().name(),
            request.client().redirectUri(),
            request.resource(),
            scopes.toArray(String[]::new),
            from(now))
        .update();
    return new IssuedGrant(grant, issue(grant, null, now, scopes));
  }

  // Replay throws an OAuth refusal after revoking the locked grant. The refusal commits.
  @Transactional(noRollbackFor = OAuthError.class)
  public TokenResponse refresh(String raw, String client, String resource, String scope) {
    if (!raw.startsWith(REFRESH_PREFIX)) {
      throw invalidRefresh();
    }
    String digest = TokenHasher.sha256Hex(raw);
    UUID grantId =
        db.sql("SELECT grant_id FROM oauth_tokens WHERE token_hash = ? AND kind = 'REFRESH'")
            .param(digest)
            .query(UUID.class)
            .optional()
            .orElseThrow(OAuthTokenStore::invalidRefresh);
    Grant grant =
        db.sql(
                """
        SELECT client_id, resource, scopes, revoked_at FROM oauth_grants WHERE id = ? FOR UPDATE
        """)
            .param(grantId)
            .query(
                (rs, row) ->
                    new Grant(
                        rs.getString("client_id"),
                        rs.getString("resource"),
                        readScopes(rs.getArray("scopes")),
                        at(rs, "revoked_at")))
            .optional()
            .orElseThrow(OAuthTokenStore::invalidRefresh);
    if (grant.revokedAt() != null) {
      throw invalidRefresh();
    }
    Refresh refresh =
        db.sql(
                """
        SELECT id, expires_at, spent_at FROM oauth_tokens WHERE token_hash = ?
        """)
            .param(digest)
            .query(
                (rs, row) ->
                    new Refresh(
                        rs.getObject("id", UUID.class), at(rs, "expires_at"), at(rs, "spent_at")))
            .optional()
            .orElseThrow(OAuthTokenStore::invalidRefresh);
    Instant now = clock.instant();
    if (refresh.spentAt() != null) {
      revokeReplay(grantId);
      throw OAuthError.invalidGrant("The refresh token has already been used");
    }
    if (!client.equals(grant.client()) || !refresh.expiresAt().isAfter(now)) {
      throw invalidRefresh();
    }
    if (!grant.resource().equals(properties.resource())
        || (resource != null && !resource.equals(grant.resource()))) {
      throw OAuthError.invalidTarget();
    }
    if (scope != null) {
      for (String value : scope.strip().split("\\s+")) {
        if (!value.isEmpty()
            && !grant.scopes().contains(value)
            && !value.equals("offline_access")) {
          throw new OAuthError("invalid_scope", "The scope exceeds what the user approved", 400);
        }
      }
    }
    db.sql("UPDATE oauth_tokens SET spent_at = ? WHERE id = ?")
        .params(from(now), refresh.id())
        .update();
    return issue(grantId, refresh.id(), now, grant.scopes());
  }

  public void revokeReplay(UUID grantId) {
    db.sql("UPDATE oauth_grants SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL")
        .params(from(clock.instant()), grantId)
        .update();
  }

  public void revoke(UUID owner, UUID id) {
    int changed =
        db.sql(
                """
        UPDATE oauth_grants SET revoked_at = COALESCE(revoked_at, ?) WHERE id = ? AND user_id = ?
        """)
            .params(from(clock.instant()), id, owner)
            .update();
    if (changed == 0) {
      throw new ResourceNotFoundException("No such grant");
    }
  }

  public List<GrantResponse> list(UUID owner) {
    return db.sql(
            """
          SELECT id, client_id, client_name, scopes, created_at, last_used_at
          FROM oauth_grants g WHERE user_id = ? AND revoked_at IS NULL
          AND EXISTS (SELECT 1 FROM oauth_tokens t WHERE t.grant_id = g.id AND t.kind = 'REFRESH'
            AND t.spent_at IS NULL AND t.expires_at > ?)
          ORDER BY created_at DESC, id DESC
          """)
        .params(owner, from(clock.instant()))
        .query(
            (rs, row) ->
                new GrantResponse(
                    rs.getObject("id", UUID.class),
                    rs.getString("client_name"),
                    URI.create(rs.getString("client_id")).getHost(),
                    readScopes(rs.getArray("scopes")),
                    at(rs, "created_at"),
                    at(rs, "last_used_at")))
        .list();
  }

  public Optional<Use> authenticate(String digest) {
    return db.sql(
            """
        SELECT g.id, g.user_id, g.scopes, g.last_used_at FROM oauth_tokens t JOIN oauth_grants g ON g.id = t.grant_id
        WHERE t.token_hash = ? AND t.kind = 'ACCESS' AND t.expires_at > ?
          AND g.revoked_at IS NULL AND g.resource = ?
        """)
        .params(digest, from(clock.instant()), properties.resource())
        .query(
            (rs, row) ->
                new Use(
                    rs.getObject("id", UUID.class),
                    rs.getObject("user_id", UUID.class),
                    Set.copyOf(readScopes(rs.getArray("scopes"))),
                    at(rs, "last_used_at")))
        .optional();
  }

  public void touch(Use use) {
    Instant now = clock.instant();
    Instant threshold = now.minusSeconds(60);
    if (use.lastUsedAt() == null || !use.lastUsedAt().isAfter(threshold)) {
      db.sql(
              """
          UPDATE oauth_grants SET last_used_at = ? WHERE id = ? AND revoked_at IS NULL
          AND (last_used_at IS NULL OR last_used_at <= ?)
          """)
          .params(from(now), use.grantId(), from(threshold))
          .update();
    }
  }

  private TokenResponse issue(UUID grant, UUID previousRefresh, Instant now, List<String> scopes) {
    String access = ACCESS_PREFIX + TokenHasher.newRawToken();
    String refresh = REFRESH_PREFIX + TokenHasher.newRawToken();
    var config = properties.oauth();
    insertToken(grant, previousRefresh, "ACCESS", access, now, now.plus(config.accessTtl()));
    insertToken(grant, previousRefresh, "REFRESH", refresh, now, now.plus(config.refreshTtl()));
    return new TokenResponse(
        access, refresh, "Bearer", config.accessTtl().toSeconds(), String.join(" ", scopes));
  }

  private void insertToken(
      UUID grant, UUID parent, String kind, String raw, Instant now, Instant expires) {
    db.sql(
            """
        INSERT INTO oauth_tokens (id, grant_id, parent_id, kind, token_hash, created_at, expires_at)
        VALUES (?, ?, ?, ?, ?, ?, ?)
        """)
        .param(UuidV7.generate())
        .param(grant)
        .param(parent)
        .param(kind)
        .param(TokenHasher.sha256Hex(raw))
        .param(from(now))
        .param(from(expires))
        .update();
  }

  private static OAuthError invalidRefresh() {
    return OAuthError.invalidGrant("The refresh token is invalid or has expired");
  }

  private static Instant at(ResultSet rs, String column) throws SQLException {
    Timestamp value = rs.getTimestamp(column);
    return value == null ? null : value.toInstant();
  }

  private static List<String> readScopes(Array array) throws SQLException {
    if (array == null) {
      return PendingAuthorizations.READ;
    }
    return Arrays.asList((String[]) array.getArray());
  }

  private record Refresh(UUID id, Instant expiresAt, Instant spentAt) {}

  private record Grant(String client, String resource, List<String> scopes, Instant revokedAt) {}

  public record Use(UUID grantId, UUID userId, Set<String> scopes, Instant lastUsedAt) {}

  record IssuedGrant(UUID grantId, TokenResponse tokens) {}

  record GrantResponse(
      UUID id,
      String clientName,
      String clientHost,
      List<String> scopes,
      Instant createdAt,
      Instant lastUsedAt) {}

  record TokenResponse(
      @JsonProperty("access_token") String accessToken,
      @JsonProperty("refresh_token") String refreshToken,
      @JsonProperty("token_type") String tokenType,
      @JsonProperty("expires_in") long expiresIn,
      String scope) {}
}
