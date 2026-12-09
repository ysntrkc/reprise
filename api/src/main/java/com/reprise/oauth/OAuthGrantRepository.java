package com.reprise.oauth;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence operations for {@link OAuthGrant}. Bulk updates bypass JPA auditing, so each sets
 * {@code updatedAt = :now} explicitly, as {@code ApiTokenRepository} does.
 */
interface OAuthGrantRepository extends JpaRepository<OAuthGrant, UUID> {

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select g from OAuthGrant g where g.id = :id")
  Optional<OAuthGrant> findForUpdate(@Param("id") UUID id);

  /** Grants a client can still use: not revoked, and holding an unexpired refresh token. */
  @Query(
      "select g from OAuthGrant g where g.userId = :userId and g.revokedAt is null and exists"
          + " (select 1 from OAuthToken t where t.grantId = g.id and t.kind ="
          + " com.reprise.oauth.TokenKind.REFRESH and t.expiresAt > :now) order by g.createdAt desc")
  List<OAuthGrant> findUsable(@Param("userId") UUID userId, @Param("now") Instant now);

  /** Revokes one grant; returns 0 if it was already revoked. */
  @Modifying
  @Transactional
  @Query(
      "update OAuthGrant g set g.revokedAt = :now, g.updatedAt = :now where g.id = :id and"
          + " g.revokedAt is null")
  int revoke(@Param("id") UUID id, @Param("now") Instant now);

  /** Revokes one grant if it belongs to the user; returns 0 if not theirs or already revoked. */
  @Modifying
  @Transactional
  @Query(
      "update OAuthGrant g set g.revokedAt = :now, g.updatedAt = :now where g.id = :id and"
          + " g.userId = :userId and g.revokedAt is null")
  int revokeOwned(@Param("id") UUID id, @Param("userId") UUID userId, @Param("now") Instant now);

  /** Revokes every live grant of the user, on password recovery and account deletion. */
  @Modifying
  @Transactional
  @Query(
      "update OAuthGrant g set g.revokedAt = :now, g.updatedAt = :now where g.userId = :userId and"
          + " g.revokedAt is null")
  int revokeAllForUser(@Param("userId") UUID userId, @Param("now") Instant now);

  /** Throttled {@code last_used_at} update: 1 if written, 0 if still fresh. */
  @Modifying
  @Transactional
  @Query(
      "update OAuthGrant g set g.lastUsedAt = :now, g.updatedAt = :now where g.id = :id and"
          + " (g.lastUsedAt is null or g.lastUsedAt < :threshold)")
  int touch(@Param("id") UUID id, @Param("now") Instant now, @Param("threshold") Instant threshold);
}
