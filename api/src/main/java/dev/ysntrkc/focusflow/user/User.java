package dev.ysntrkc.focusflow.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

import dev.ysntrkc.focusflow.common.BaseEntity;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "users")
@DynamicUpdate // A profile patch must never write back a password hash it loaded before a change.
@Getter
@Setter
public class User extends BaseEntity {
  @Column(nullable = false, columnDefinition = "citext")
  private String email;

  @Column(name = "password_hash", nullable = false)
  private String passwordHash;

  @Column(name = "display_name", nullable = false, length = 80)
  private String displayName;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private Role role = Role.USER;
}
