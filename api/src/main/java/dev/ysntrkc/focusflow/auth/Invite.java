package dev.ysntrkc.focusflow.auth;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dev.ysntrkc.focusflow.common.BaseEntity;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "invites")
@Getter
@Setter
class Invite extends BaseEntity {
  @Column(name = "code_hash", nullable = false, updatable = false, columnDefinition = "bpchar(64)")
  private String codeHash;

  @Column(name = "created_by", nullable = false, updatable = false)
  private UUID createdBy;

  @Column(columnDefinition = "citext")
  private String email;

  @Column(name = "expires_at", nullable = false)
  private Instant expiresAt;

  @Column(name = "accepted_at")
  private Instant acceptedAt;

  @Column(name = "accepted_by")
  private UUID acceptedBy;

  @Column(name = "revoked_at")
  private Instant revokedAt;

  enum Status {
    PENDING,
    ACCEPTED,
    EXPIRED,
    REVOKED
  }

  Status status(Instant now) {
    if (acceptedAt != null) {
      return Status.ACCEPTED;
    }
    if (revokedAt != null) {
      return Status.REVOKED;
    }
    return expiresAt.isAfter(now) ? Status.PENDING : Status.EXPIRED;
  }
}
