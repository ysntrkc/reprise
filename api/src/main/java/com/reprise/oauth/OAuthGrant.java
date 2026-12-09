package com.reprise.oauth;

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

import com.reprise.apitoken.ApiScope;
import com.reprise.common.entity.BaseEntity;

import lombok.Getter;
import lombok.Setter;

/**
 * What a user consented to for one client: the unit the user sees and revokes. Its tokens live in
 * {@code oauth_tokens}; revoking the grant ends them all.
 *
 * <p>Scopes map to {@code oauth_grant_scopes}, converted by the {@code autoApply} {@code
 * ApiScopeConverter}. The table's check constraint excludes the symptom scopes.
 */
@Entity
@Table(name = "oauth_grants")
@Getter
@Setter
class OAuthGrant extends BaseEntity {

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  @Column(name = "client_id", nullable = false)
  private String clientId;

  @Column(name = "client_name", nullable = false, length = 80)
  private String clientName;

  @Column(name = "redirect_uri", nullable = false)
  private String redirectUri;

  @Column(name = "resource", nullable = false)
  private String resource;

  @Column(name = "last_used_at")
  private Instant lastUsedAt;

  @Column(name = "revoked_at")
  private Instant revokedAt;

  @ElementCollection(fetch = FetchType.EAGER)
  @CollectionTable(name = "oauth_grant_scopes", joinColumns = @JoinColumn(name = "grant_id"))
  @Column(name = "scope", nullable = false)
  private Set<ApiScope> scopes = new HashSet<>();

  public void setScopes(Set<ApiScope> scopes) {
    this.scopes = scopes == null ? new HashSet<>() : new HashSet<>(scopes);
  }

  boolean isLive() {
    return revokedAt == null;
  }
}
