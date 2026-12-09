package com.reprise.oauth;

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

/**
 * One access or refresh token of a grant, stored only as a SHA-256 digest. The {@code token_hash}
 * column is mapped as {@code bpchar(64)} to match PostgreSQL's {@code char(64)}, as {@code
 * ApiToken} does.
 */
@Entity
@Table(name = "oauth_tokens")
@Getter
@Setter
class OAuthToken extends BaseEntity {

  @Column(name = "grant_id", nullable = false)
  private UUID grantId;

  @Enumerated(EnumType.STRING)
  @Column(name = "kind", nullable = false, length = 8)
  private TokenKind kind;

  @Column(name = "token_hash", nullable = false, columnDefinition = "bpchar(64)")
  private String tokenHash;

  @Column(name = "expires_at", nullable = false)
  private Instant expiresAt;

  @Column(name = "spent_at")
  private Instant spentAt;
}
