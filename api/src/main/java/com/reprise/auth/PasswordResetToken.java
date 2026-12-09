package com.reprise.auth;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.domain.Persistable;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

/**
 * One offer to choose a new password: created once, spent once. V12 gives the table an {@code id}
 * and a {@code created_at} but no {@code updated_at}, so — like {@link RefreshToken} — this entity
 * is deliberately not a {@code BaseEntity}; extending it fails {@code ddl-auto: validate} at
 * startup. {@code Persistable} is required for the same reason it is there: with a client-assigned
 * id, Spring Data would otherwise merge rather than persist.
 */
@Entity
@Table(name = "password_reset_tokens")
@EntityListeners(AuditingEntityListener.class)
@Getter
@Setter
class PasswordResetToken implements Persistable<UUID> {

  @Id
  @Column(name = "id", nullable = false, updatable = false)
  private UUID id;

  @Column(name = "user_id", nullable = false, updatable = false)
  private UUID userId;

  /**
   * {@code char(64)} in V12 — the exact width of a hex SHA-256 digest — which the driver reports as
   * {@code bpchar (Types#CHAR)} while Hibernate expects {@code varchar} for a String. Without the
   * explicit definition {@code ddl-auto: validate} rejects the mapping at startup, the same class
   * of trap as {@code citext} on {@code users.email}.
   */
  @Column(name = "token_hash", nullable = false, updatable = false, columnDefinition = "bpchar(64)")
  private String tokenHash;

  @Column(name = "expires_at", nullable = false, updatable = false)
  private Instant expiresAt;

  /** Null until the offer is taken up. Set once, which is what makes the token single-use. */
  @Column(name = "used_at")
  private Instant usedAt;

  @CreatedDate
  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  /**
   * Not settable, for the reason {@link RefreshToken} records: the class-level {@code @Setter}
   * would otherwise expose {@code setNew(boolean)}, and flipping this back to true on a loaded
   * token routes the next {@code save()} through {@code persist} and fails on the primary key.
   */
  @Setter(AccessLevel.NONE)
  @Transient
  private boolean isNew = true;

  @Override
  public boolean isNew() {
    return isNew;
  }

  @PostLoad
  @PostPersist
  void markNotNew() {
    this.isNew = false;
  }
}
