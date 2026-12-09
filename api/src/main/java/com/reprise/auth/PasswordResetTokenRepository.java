package com.reprise.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, UUID> {

  Optional<PasswordResetToken> findByTokenHash(String tokenHash);

  /**
   * Spends the offer, and only if nobody has spent it already. Reading {@code used_at} and then
   * writing it are two steps: two requests presenting the same live link both pass the read, and
   * both go on to set a password — the second silently replacing the first, so whoever recovered
   * the account is locked out of it by the other party. The {@code usedAt IS NULL} guard turns the
   * write into the decision: the row lock serialises the two and exactly one is answered 1.
   *
   * <p>The same shape as {@link InviteRepository#markAccepted} and {@link
   * RefreshTokenRepository#revokeGeneration}, for the same reason — every credential on this branch
   * that is consumed once is consumed by a conditional update, never by a check followed by a
   * write. <b>A zero return is not a no-op to ignore</b>: it means this link has already been
   * redeemed, and the caller must refuse in the words it uses for an unknown or expired one.
   *
   * @implNote A bulk update: it goes straight to the database and the persistence context is not
   *     synchronised with it, so a {@code PasswordResetToken} already loaded in this transaction
   *     still reports {@code usedAt == null} afterwards.
   * @return 1 if this call spent the offer, 0 if it was already spent
   */
  @Modifying
  @Query("UPDATE PasswordResetToken t SET t.usedAt = :at WHERE t.id = :id AND t.usedAt IS NULL")
  int markUsed(@Param("id") UUID id, @Param("at") Instant at);

  /**
   * Retires offers nobody can take up any more, on the same predicate {@link
   * RefreshTokenRepository#deleteExpiredBefore} uses and for the same first reason: an unexpired
   * row is a live offer sitting in somebody's mailbox, and deleting it refuses a recovery that was
   * never invalid.
   *
   * <p>The second reason does <em>not</em> carry over, and the difference is worth stating because
   * it is what sets the two retention windows apart. A spent refresh generation is evidence — the
   * next presentation of it ends a family. A spent reset token is not: {@code
   * PasswordResetService.reset} answers an unknown link, an expired one and a redeemed one with one
   * sentence, so deleting the row changes which branch produces that sentence and nothing else.
   * Nothing detects anything by finding this row. What is left is a short forensic trail — "this
   * account's password was recovered, and when" — which wants days rather than the month a refresh
   * chain's evidence wants.
   *
   * @implNote {@code @Transactional} here rather than on the caller, so that the sweep of this
   *     table and the sweep of {@code refresh_tokens} are two transactions and never one. {@link
   *     RefreshTokenRepository#deleteExpiredBefore} carries the argument; the short version is that
   *     {@code PasswordResetService.reset} holds a row in this table while it writes to that one,
   *     so a sweep spanning both in the other order would close a deadlock cycle.
   * @return how many rows were removed
   */
  @Modifying
  @Transactional
  @Query("DELETE FROM PasswordResetToken t WHERE t.expiresAt < :cutoff")
  int deleteExpiredBefore(@Param("cutoff") Instant cutoff);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query("DELETE FROM PasswordResetToken t WHERE t.userId = :userId")
  int purgeForUser(@Param("userId") UUID userId);
}
