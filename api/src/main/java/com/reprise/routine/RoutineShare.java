package com.reprise.routine;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import com.reprise.common.entity.BaseEntity;

import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "routine_shares")
@Getter
@Setter
class RoutineShare extends BaseEntity {
  @Column(name = "routine_id", nullable = false)
  private UUID routineId;

  @Column(name = "shared_by_user_id", nullable = false)
  private UUID sharedByUserId;

  @Column(name = "shared_with_user_id")
  private UUID sharedWithUserId;

  /** SHA-256 hex of the raw link token; null on an email share and on an acceptance row. */
  @Column(name = "share_token", columnDefinition = "bpchar(64)")
  private String shareToken;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false, length = 20)
  private RoutineShareStatus status;

  @Column(name = "expires_at")
  private Instant expiresAt;

  @Column(name = "responded_at")
  private Instant respondedAt;

  @Column(name = "reusable", nullable = false)
  private boolean reusable;

  /** Set only on the acceptance row of a reusable link: the link it came from. */
  @Column(name = "link_share_id")
  private UUID linkShareId;

  boolean isLink() {
    return shareToken != null;
  }

  boolean isEmail() {
    return shareToken == null && linkShareId == null;
  }
}
