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
 * One generation of a refresh-token chain. Rows are created and then either rotated or revoked, so
 * the table has no {@code updated_at} and this entity is deliberately not a {@code BaseEntity}.
 * {@code Persistable} is required for the same reason it is on {@code BaseEntity}: with a
 * client-assigned id, Spring Data would otherwise merge rather than persist.
 */
@Entity
@Table(name = "refresh_tokens")
@EntityListeners(AuditingEntityListener.class)
@Getter
@Setter
class RefreshToken implements Persistable<UUID> {

  @Id
  @Column(name = "id", nullable = false, updatable = false)
  private UUID id;

  @Column(name = "user_id", nullable = false, updatable = false)
  private UUID userId;

  /**
   * V1 declares this column {@code char(64)} — the exact width of a hex SHA-256 digest — which the
   * driver reports as {@code bpchar (Types#CHAR)} while Hibernate expects {@code varchar} for a
   * String. Without the explicit definition {@code ddl-auto: validate} rejects the mapping at
   * startup, the same class of trap as {@code citext} on {@code users.email}.
   */
  @Column(name = "token_hash", nullable = false, updatable = false, columnDefinition = "bpchar(64)")
  private String tokenHash;

  @Column(name = "family_id", nullable = false, updatable = false)
  private UUID familyId;

  @Column(name = "expires_at", nullable = false, updatable = false)
  private Instant expiresAt;

  @Column(name = "revoked_at")
  private Instant revokedAt;

  @Column(name = "user_agent")
  private String userAgent;

  @CreatedDate
  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  /**
   * Not settable: the class-level {@code @Setter} would otherwise expose {@code setNew(boolean)},
   * and flipping this back to true on a loaded token routes the next {@code save()} through {@code
   * persist} and fails on the primary key. {@code BaseEntity} avoids the same trap by hand-writing
   * its accessors.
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
