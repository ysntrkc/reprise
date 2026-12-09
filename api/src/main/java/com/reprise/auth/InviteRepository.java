package com.reprise.auth;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface InviteRepository extends JpaRepository<Invite, UUID> {

  /** The only way in: an invite is found by the digest of the code its holder presents. */
  Optional<Invite> findByCodeHash(String codeHash);

  /**
   * The administrator's listing. Unpaged on purpose — the user base is single digits and every
   * invite ever issued still fits comfortably in one response.
   *
   * @implNote There is deliberately no {@code findByEmail} here. {@code invites.email} is {@code
   *     citext} and pgjdbc binds a String parameter as {@code varchar}, so a derived query would
   *     compare case-<em>sensitively</em> and silently miss "Ada@Example.com" when the row holds
   *     "ada@example.com". Any lookup by that column has to cast the parameter — {@code CAST(:email
   *     AS citext)} — the way {@code UserRepository.findByEmail} does.
   */
  List<Invite> findAllByOrderByCreatedAtDesc();

  /**
   * Consumes the seat, conditionally. {@code accepted_at IS NULL} is the whole guard: reading the
   * invite, deciding it is open and then writing the acceptance in two steps leaves a window in
   * which two registrations both pass the check and the second silently overwrites the first — one
   * invitation, two accounts, no error. Here the second caller blocks on the row lock, re-evaluates
   * the predicate against the committed row and matches nothing, so a return of 0 means "the seat
   * has gone" for every reason at once: taken, or revoked.
   *
   * @implNote A bulk update. {@code flushAutomatically} is load-bearing rather than defensive:
   *     {@code accepted_by} is a foreign key to {@code users}, and the row it points at is inserted
   *     earlier in this same transaction. Hibernate does not auto-flush before a statement whose
   *     query space it does not share, so without the flush the update would reach the database
   *     ahead of the insert and fail the constraint. As with every bulk update, the persistence
   *     context is not synchronised: an {@code Invite} already loaded here still reports {@code
   *     acceptedAt == null} afterwards.
   */
  @Modifying(flushAutomatically = true)
  @Query(
      "UPDATE Invite i SET i.acceptedAt = :at, i.acceptedBy = :userId, i.updatedAt = :at "
          + "WHERE i.id = :id AND i.acceptedAt IS NULL")
  int markAccepted(@Param("id") UUID id, @Param("userId") UUID userId, @Param("at") Instant at);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query("DELETE FROM Invite i WHERE i.createdBy = :userId OR i.acceptedBy = :userId")
  int purgeForUser(@Param("userId") UUID userId);
}
