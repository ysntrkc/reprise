package com.reprise.apitoken;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence operations for {@link ApiToken}.
 *
 * <p>Tokens are queried by SHA-256 digest on authentication and listed by owner for management.
 * Modifying operations ({@link #touch}, {@link #revoke}, {@link #revokeAll}) run bulk updates
 * directly against PostgreSQL and carry {@link Transactional} so that callers such as the
 * authentication filter can invoke them without an existing transaction. Because bulk JPQL updates
 * bypass JPA auditing, each modifying query explicitly sets {@code t.updatedAt = :now}.
 */
interface ApiTokenRepository extends JpaRepository<ApiToken, UUID> {

  @Query("select t from ApiToken t where t.tokenHash = :hash")
  Optional<ApiToken> findByTokenHash(@Param("hash") String hash);

  @Query(
      "select t from ApiToken t where t.userId = :owner and t.revokedAt is null and t.expiresAt >"
          + " :now order by t.createdAt desc")
  List<ApiToken> findLiveByUserId(@Param("owner") UUID owner, @Param("now") Instant now);

  @Query(
      "select count(t) from ApiToken t where t.userId = :owner and t.revokedAt is null and"
          + " t.expiresAt > :now")
  long countLiveByUserId(@Param("owner") UUID owner, @Param("now") Instant now);

  /**
   * Updates {@code last_used_at} conditionally if it is null or older than {@code threshold}.
   *
   * <p>Throttled to roughly once every five minutes to keep token authentication from writing on
   * every single request. Returns 1 if the timestamp was updated, 0 if throttled.
   */
  @Modifying
  @Transactional
  @Query(
      "update ApiToken t set t.lastUsedAt = :now, t.updatedAt = :now where t.id = :id and"
          + " (t.lastUsedAt is null or t.lastUsedAt < :threshold)")
  int touch(@Param("id") UUID id, @Param("now") Instant now, @Param("threshold") Instant threshold);

  /**
   * Revokes a single token belonging to {@code owner} by setting {@code revoked_at = :now}.
   *
   * <p>Only non-revoked tokens are touched, keeping revocation idempotent.
   */
  @Modifying
  @Transactional
  @Query(
      "update ApiToken t set t.revokedAt = :now, t.updatedAt = :now where t.id = :id and"
          + " t.userId = :owner and t.revokedAt is null")
  int revoke(@Param("id") UUID id, @Param("owner") UUID owner, @Param("now") Instant now);

  /**
   * Revokes every unrevoked token for {@code owner}, used on account deletion and password
   * recovery.
   */
  @Modifying
  @Transactional
  @Query(
      "update ApiToken t set t.revokedAt = :now, t.updatedAt = :now where t.userId = :owner and"
          + " t.revokedAt is null")
  int revokeAll(@Param("owner") UUID owner, @Param("now") Instant now);
}
