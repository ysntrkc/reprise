package com.reprise.oauth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Persistence operations for {@link OAuthToken}; tokens are looked up by digest. */
interface OAuthTokenRepository extends JpaRepository<OAuthToken, UUID> {

  @Query("select t from OAuthToken t where t.tokenHash = :hash")
  Optional<OAuthToken> findByTokenHash(@Param("hash") String hash);

  /** Loads the token row locked, so two concurrent refreshes of one token serialise. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select t from OAuthToken t where t.tokenHash = :hash")
  Optional<OAuthToken> findByTokenHashForUpdate(@Param("hash") String hash);

  /** Marks a token spent; returns 0 if it already was, which is what makes a refresh single-use. */
  @Modifying
  @Transactional
  @Query(
      "update OAuthToken t set t.spentAt = :now, t.updatedAt = :now where t.id = :id and"
          + " t.spentAt is null")
  int markSpent(@Param("id") UUID id, @Param("now") Instant now);
}
