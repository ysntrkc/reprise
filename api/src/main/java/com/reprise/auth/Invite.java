package com.reprise.auth;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import com.reprise.common.entity.BaseEntity;

import lombok.Getter;
import lombok.Setter;

/** A single seat in an invite-only system. The raw code exists only in the creation response. */
@Entity
@Table(name = "invites")
@Getter
@Setter
class Invite extends BaseEntity {

  /**
   * V11 declares this column {@code char(64)} — the exact width of a hex SHA-256 digest — which the
   * driver reports as {@code bpchar (Types#CHAR)} while Hibernate expects {@code varchar} for a
   * String. Without the explicit definition {@code ddl-auto: validate} rejects the mapping at
   * startup, the same trap as {@code RefreshToken.tokenHash}.
   */
  @Column(name = "code_hash", nullable = false, updatable = false, columnDefinition = "bpchar(64)")
  private String codeHash;

  @Column(name = "created_by", nullable = false, updatable = false)
  private UUID createdBy;

  /**
   * Optional binding to one address. The column is {@code citext}, which the driver reports as
   * {@code Types#OTHER}, so the definition is not decoration — without it the context does not
   * start. Case folding is the database's, which is why {@code InviteService} folds case in Java
   * too rather than comparing the stored string verbatim.
   */
  @Column(name = "email", columnDefinition = "citext")
  private String email;

  @Column(name = "expires_at")
  private Instant expiresAt;

  @Column(name = "accepted_at")
  private Instant acceptedAt;

  @Column(name = "accepted_by")
  private UUID acceptedBy;

  /**
   * @implNote {@code accepted_at} and {@code accepted_by} move together or not at all — {@code
   *     chk_invites_acceptance} rejects a row carrying one without the other.
   */
  boolean isOpen(Instant now) {
    return acceptedAt == null && (expiresAt == null || expiresAt.isAfter(now));
  }
}
