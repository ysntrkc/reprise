package com.reprise.apitoken;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import com.reprise.common.entity.BaseEntity;

import lombok.Getter;
import lombok.Setter;

/**
 * A personal API token used to authenticate programmatic clients (e.g. the MCP server).
 *
 * <p>Tokens are stored solely as SHA-256 digests in {@code token_hash} so that a compromised
 * database copy cannot be redeemed for access credentials. The plain token exists only in the
 * initial creation response. {@code token_prefix} stores the first eight characters of the random
 * token body for UI display and identification.
 *
 * <p>Scopes are mapped to {@code api_token_scopes} as an {@link ElementCollection} converted by
 * {@link ApiScopeConverter} to satisfy the database check constraint {@code
 * chk_api_token_scopes_scope}.
 *
 * <p>The {@code token_hash} and {@code token_prefix} columns are mapped with explicit {@code
 * bpchar} definitions matching PostgreSQL's {@code char(64)} and {@code char(8)} types to satisfy
 * Hibernate schema validation.
 */
@Entity
@Table(name = "api_tokens")
@Getter
@Setter
class ApiToken extends BaseEntity {

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  @Column(name = "name", nullable = false, length = 80)
  private String name;

  @Column(name = "token_hash", nullable = false, columnDefinition = "bpchar(64)")
  private String tokenHash;

  @Column(name = "token_prefix", nullable = false, columnDefinition = "bpchar(8)")
  private String tokenPrefix;

  @Column(name = "expires_at")
  private Instant expiresAt;

  @Column(name = "last_used_at")
  private Instant lastUsedAt;

  @Column(name = "revoked_at")
  private Instant revokedAt;

  @ElementCollection(fetch = FetchType.EAGER)
  @CollectionTable(name = "api_token_scopes", joinColumns = @JoinColumn(name = "token_id"))
  @Column(name = "scope", nullable = false)
  private Set<ApiScope> scopes = new HashSet<>();

  public void setScopes(Set<ApiScope> scopes) {
    this.scopes = scopes == null ? new HashSet<>() : new HashSet<>(scopes);
  }

  boolean isLive(Instant now) {
    return revokedAt == null && expiresAt != null && expiresAt.isAfter(now);
  }
}
