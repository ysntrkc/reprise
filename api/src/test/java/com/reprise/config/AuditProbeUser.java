package com.reprise.config;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import com.reprise.common.entity.BaseEntity;

/** Test-only mapping of the users table, used to prove auditing works end to end. */
@Entity
@Table(name = "users")
class AuditProbeUser extends BaseEntity {

  /**
   * V1 declares this column {@code citext}, which the PostgreSQL driver reports as {@code
   * Types#OTHER}. Without an explicit definition Hibernate expects {@code varchar} and {@code
   * ddl-auto: validate} rejects the mapping outright, so the real {@code User} entity will need
   * this too.
   */
  @Column(name = "email", nullable = false, columnDefinition = "citext")
  private String email;

  @Column(name = "password_hash", nullable = false)
  private String passwordHash;

  @Column(name = "display_name", nullable = false)
  private String displayName;

  void setEmail(String email) {
    this.email = email;
  }

  void setPasswordHash(String passwordHash) {
    this.passwordHash = passwordHash;
  }

  String getDisplayName() {
    return displayName;
  }

  void setDisplayName(String displayName) {
    this.displayName = displayName;
  }
}
