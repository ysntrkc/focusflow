package dev.ysntrkc.focusflow.common;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;

import lombok.Getter;
import lombok.Setter;

@MappedSuperclass
@Getter
@Setter
public abstract class VersionedEntity extends BaseEntity {
  @Column(nullable = false, updatable = false)
  private UUID userId;

  @Column(nullable = false)
  private long version;

  private Instant deletedAt;

  public void advanceVersion() {
    version++;
  }

  public void delete(Instant at) {
    deletedAt = at;
    advanceVersion();
  }
}
