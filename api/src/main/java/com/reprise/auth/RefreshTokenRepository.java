package com.reprise.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

  Optional<RefreshToken> findByTokenHash(String tokenHash);

  /**
   * Serialises everything that decides the fate of one family: a rotation, and the sweeps that end
   * a chain. {@link #revokeFamily} is a single statement on a single READ COMMITTED snapshot, so a
   * generation inserted after that snapshot was taken is invisible to it — a replay landing while
   * the owner is rotating revokes every generation it can see and leaves the brand-new one alive.
   * The chain then survives in the hands of whichever party was not refused, with the fork that
   * makes reuse detectable collapsed into one chain held by the wrong one. Callers take this lock
   * <em>before</em> deciding anything; the loser waits, and then reads a family that has already
   * been dealt with.
   *
   * <p>Repeating the sweep does not substitute for this. In exactly that interleaving the first
   * sweep revokes nothing — the rotator already spent the only live generation, and the sweep skips
   * it once the row lock is released — so a "repeat until a sweep revokes nothing" loop stops
   * before it ever takes the later snapshot in which the successor exists. Reproduced against a
   * real container, with and without the loop, before this lock was written.
   *
   * @implNote Transaction-scoped: released by commit or rollback, so it cannot leak. The
   *     two-argument form keys into a different space from the single-argument constant {@code
   *     UserRepository.lockBootstrap} uses, so the two can never collide however the keys fall.
   *     Always taken before any row lock, so it introduces no lock-ordering cycle.
   * @implNote Transaction-scoped cuts the other way too, and this is the failure mode to know
   *     about: called with <b>no transaction in progress this lock is a silent no-op</b>. Spring
   *     Data runs the statement in a transaction of its own, that transaction ends the moment the
   *     statement returns, and the lock goes with it — before the caller's next line. The call
   *     returns normally, nothing is logged, and every race this lock exists to close is open
   *     again. Measured against a real container: outside a transaction the call leaves zero
   *     advisory locks in this key space, inside one it leaves the expected one. {@code
   *     UserRepository.lockBootstrap} is guarded against exactly this by {@code
   *     Propagation.MANDATORY} on its only caller, {@code InviteService.isBootstrapCode}, which
   *     throws on the call rather than returning quietly; <b>this lock has no such guard</b>, so
   *     every caller is responsible for being inside a transaction that spans both the lock and the
   *     writes it is meant to serialise. {@code RefreshTokenRepositoryIT} pins that the locks are
   *     taken and in which key spaces — it cannot pin that a production caller held a transaction
   *     when it took one.
   */
  default void lockFamily(UUID familyId) {
    lockFamily(advisoryKey(familyId));
  }

  /**
   * The query {@link #lockFamily(UUID)} binds to. Call that one: mutual exclusion holds only while
   * every caller folds the same id the same way, and the overload is what stops a call site folding
   * it differently. It cannot be hidden — an interface method is implicitly public, and Spring Data
   * needs an abstract method to bind the query to — but the interface itself is package-private, so
   * the reach is this package.
   */
  @Query(value = "SELECT pg_advisory_xact_lock(6274401, :key)", nativeQuery = true)
  void lockFamily(@Param("key") int key);

  /**
   * Serialises everything that decides how many sessions a <em>user</em> has, which {@link
   * #lockFamily(UUID)} cannot: {@link #revokeAllForUser} sweeps across every family at once, so
   * there is no single family to lock, and one statement on one snapshot misses a generation
   * inserted behind it. That is the same race {@link #lockFamily(UUID)} closes, one level up — a
   * rotation in flight while a password is being reset commits its successor after the sweep's
   * snapshot was taken, and one session survives the password change. Taken by the reset before it
   * sweeps and by a rotation before it mints, so the two cannot overlap.
   *
   * <p>Taken by a login too, and that closes the last hole. A login reads the stored hash without
   * locking anything, spends roughly 200 ms verifying it, and only then writes — so a password
   * change committing inside that window ends every session it can see while the one about to be
   * inserted is not among them. {@code AuthService.login} therefore takes this lock <em>after</em>
   * the verification and re-reads the stored hash under it, refusing if it is no longer the hash it
   * verified. What makes that re-read authoritative is an invariant this lock carries and nothing
   * in the schema enforces: <b>every transaction that changes an existing {@code
   * users.password_hash} takes this lock before its first write</b>. There are exactly two — {@code
   * PasswordResetService.reset}, and {@code UserService.changePassword} through {@link
   * RefreshTokenRevoker} — and since the count is the claim, the two paths that touch the column
   * and do <em>not</em> hold this lock are named here rather than left to be rediscovered:
   *
   * <ul>
   *   <li>{@code AuthService.register} writes the column, on INSERT, and needs no lock: nobody can
   *       be changing the password of an account that did not exist a moment ago.
   *   <li>{@code UserService.updateProfile} writes the row but not the column — and only because
   *       {@code User} is {@code @DynamicUpdate}. Without that annotation Hibernate emits a static
   *       UPDATE carrying every mapped column, so a profile patch writes back the {@code
   *       password_hash} it loaded and reverts a change that committed while it was in flight. That
   *       is a third writer holding no lock, and the re-read above cannot catch it, because the
   *       reversion lands after the login window has closed. Reproduced against a real PostgreSQL;
   *       {@code UserProfileIT} holds the guard.
   * </ul>
   *
   * <p>{@code users.credentials_changed_at} is written by exactly those transactions and always
   * alongside the hash, which is why the login still re-reads only the hash: a hash that has not
   * moved is a stamp that has not moved. The list above therefore holds unchanged for the second
   * column, and so does the {@code @DynamicUpdate} exception — a static UPDATE from a profile patch
   * would revert the stamp as well, readmitting the access tokens the change had just ended. A
   * writer of either column that skipped this lock would break the same invariant, and a writer
   * that moved one column without the other would break a new one.
   *
   * <p>A further writer that skipped this lock would leave no test failing and put sessions back on
   * the far side of a password change.
   *
   * <p>Locking the credential read itself instead — {@code SELECT ... FROM users WHERE email =
   * CAST(:email AS citext) FOR SHARE}, which conflicts with the reset's {@code UPDATE users} — was
   * the obvious fix and is the wrong one. It holds a {@code users} row lock across the whole
   * verification and still needs this lock before the insert, which is precisely the "holds a row,
   * waits for the advisory lock" edge the note below says cannot form. A plain {@code SELECT} takes
   * no row lock, so the login as written waits here holding nothing.
   *
   * @implNote Transaction-scoped, like the others. The first key differs from {@link
   *     #lockFamily(UUID)}'s so a user and a family whose hashes collide cannot block each other,
   *     and both differ from the single-argument space {@code UserRepository.lockBootstrap} uses.
   *     Always taken <em>before</em> the family lock, so the two can never be held in opposite
   *     orders.
   * @implNote The advisory locks alone are acyclic, but they are not the only locks in play. The
   *     cycle that would exist is refresh waiting on the family lock, logout holding it and waiting
   *     on a row lock, and a reset holding that row and waiting on this one. It cannot form because
   *     {@code PasswordResetService.reset} takes this lock <em>before its first write</em>: a reset
   *     that is blocked here holds no row locks at all, so it is never the third edge. That
   *     ordering is the guarantee, not an accident of where the line sits: moving the lock below
   *     the password update reintroduces the cycle. It no longer does so silently — {@code
   *     PasswordResetTest.should_holdTheUserLockAcrossTheSweep_when_tokenIsValid} and {@code
   *     UserServiceTest.should_endEverySessionBeforeItWritesAnything_when_passwordIsChanged} pin
   *     the order with {@code InOrder}, and both red. This note used to say the build would not
   *     catch you, which was true when it was written and is an invitation not to run it.
   *     <p>The login waits here as well now, and is safe for the same reason stated the same way:
   *     everything it does before this line is a plain {@code SELECT} and a bcrypt comparison,
   *     neither of which takes a row lock. The rule every caller has to keep is one sentence —
   *     <b>never wait for this lock while holding a row</b> — and it is the only thing standing
   *     between these two lock kinds and a deadlock under load.
   */
  default void lockUser(UUID userId) {
    lockUser(advisoryKey(userId));
  }

  /**
   * The query {@link #lockUser(UUID)} binds to, public for the reason {@link #lockFamily(int)}
   * records. Call the {@code UUID} form.
   */
  @Query(value = "SELECT pg_advisory_xact_lock(6274402, :key)", nativeQuery = true)
  void lockUser(@Param("key") int key);

  /**
   * The one place a lock key is derived, which is the whole point of the overloads above. Rotation,
   * logout, recovery and a password change exclude each other only while all four fold the same id
   * the same way; derived independently at each call site, a divergent fold would leave the sweep
   * silently not excluding the rotation — sessions surviving a password change, no test failing,
   * nothing to see. Behind the type it cannot diverge.
   *
   * <p>{@code UUID.hashCode} folds all 128 bits into the {@code int} the lock takes, and the two
   * key spaces are separated by the first argument rather than by this value, so a collision costs
   * two unrelated users — or two unrelated families — a short wait and nothing else.
   */
  private static int advisoryKey(UUID id) {
    return id.hashCode();
  }

  /**
   * Revoking by family is how token theft is contained: presenting an already-rotated token
   * invalidates every generation of that chain at once. The {@code revokedAt IS NULL} guard makes
   * the sweep idempotent, so a second call cannot rewrite the original revocation time. Derive
   * {@code familyId} from a row looked up by digest, never from client input — it is a revocation
   * key for a whole chain of sessions.
   *
   * @implNote A bulk update. The statement goes straight to the database and the persistence
   *     context is not synchronised with it, so a {@code RefreshToken} already loaded in this
   *     transaction still reports {@code revokedAt == null} — and because the identity map wins, a
   *     re-read hands that same stale instance back rather than refreshing it. A caller that must
   *     observe the revoked state (reading {@code getRevokedAt()} after revoking, say) needs {@code
   *     EntityManager.clear()} or a new transaction first.
   */
  @Modifying
  @Query(
      "UPDATE RefreshToken t SET t.revokedAt = :at "
          + "WHERE t.familyId = :familyId AND t.revokedAt IS NULL")
  int revokeFamily(@Param("familyId") UUID familyId, @Param("at") Instant at);

  /**
   * Spends one generation, and only if nobody has spent it already. Rotation reads a token and then
   * revokes it, and those are two steps: several callers presenting the same live token all pass
   * the read. The {@code revokedAt IS NULL} guard turns the write into the decision — the row lock
   * serialises them and exactly one caller is answered 1. <b>A zero return is not a no-op to
   * ignore: it means this generation was already spent</b>, which is the reuse signal.
   *
   * @implNote A bulk update, with the same consequence as {@link #revokeFamily}: the caller's
   *     loaded copy still reports {@code revokedAt == null} afterwards.
   * @return 1 if this call spent the generation, 0 if it was already spent
   */
  @Modifying
  @Query("UPDATE RefreshToken t SET t.revokedAt = :at WHERE t.id = :id AND t.revokedAt IS NULL")
  int revokeGeneration(@Param("id") UUID id, @Param("at") Instant at);

  /**
   * Used when a password changes: every session for that user ends. Callers must hold {@link
   * #lockUser(UUID)} first — one statement on one snapshot cannot see a generation another
   * transaction is about to commit, and a survivor here is a live session that outlived the
   * password change.
   *
   * @implNote A bulk update, with the same consequence as {@link #revokeFamily}: the persistence
   *     context is not synchronised, so tokens already loaded in this transaction keep reporting
   *     {@code revokedAt == null} until the context is cleared or re-read in a new transaction.
   */
  @Modifying
  @Query(
      "UPDATE RefreshToken t SET t.revokedAt = :at "
          + "WHERE t.userId = :userId AND t.revokedAt IS NULL")
  int revokeAllForUser(@Param("userId") UUID userId, @Param("at") Instant at);

  /**
   * Retires generations nothing can act on any more. The predicate is {@code expires_at}, and
   * <b>only</b> {@code expires_at} — deliberately not {@code revoked_at}, which is the column the
   * schema document <em>used to</em> invite you to key on, in a retention row reading "deletes
   * expired and revoked tokens". That row now says revocation and use are not deletion triggers,
   * and records the correction; the argument below is why it was made.
   *
   * <p>Revocation is not a licence to delete, it is the reason to keep. Reuse detection in {@code
   * RefreshRotationService.refresh} works by recognising a digest it has already seen: a replayed
   * generation is found, observed to be revoked, and ends its whole family. Delete that row and the
   * replay looks exactly like a guess — a bare 401 — while the successor the thief may also be
   * holding lives out its full thirty days. The evidence is the mechanism, so it outlives the
   * credential.
   *
   * <p>The other half of the floor is liveness: an unexpired, unrevoked row <em>is</em> somebody's
   * session, and deleting it logs them out mid-use with no event to explain it. One predicate
   * respects both floors, because a row past its expiry can neither be exchanged nor sustain a
   * session. How far past is the caller's retention window; see {@code AuthTokenCleanupJob}.
   *
   * @implNote {@code @Transactional} here rather than on the caller, and that placement is the
   *     whole lock argument. This statement takes row locks on the rows it removes, and {@code
   *     PasswordResetService.reset} runs in the opposite direction — it holds a {@code
   *     password_reset_tokens} row and then updates {@code refresh_tokens} through {@link
   *     #revokeAllForUser}. A sweep that deleted from both tables in one transaction would hold
   *     refresh rows while waiting for reset rows, which is that cycle closed. Each table is swept
   *     in a transaction of its own instead, so no ordering between the two exists to invert.
   * @implNote Takes no advisory lock, so it can never supply the "holds a row, waits for the
   *     advisory lock" edge {@link #lockUser(UUID)} forbids. It does <em>not</em> follow that it
   *     waits for nothing, and an earlier version of this note said so: a multi-row bulk {@code
   *     DELETE} waits on row locks, including those held by {@link #revokeAllForUser}'s bulk {@code
   *     UPDATE}, and their target sets genuinely overlap — a lapsed, never-revoked generation
   *     matches both {@code expires_at < cutoff} and {@code revoked_at IS NULL}. Two bulk
   *     statements locking overlapping rows in opposite orders is a {@code 40P01}.
   *     <p>What actually makes it safe is narrower and worth stating so that whoever changes it
   *     knows what they are changing. Since PostgreSQL 12 a btree stores duplicates in heap-TID
   *     order, so {@code idx_refresh_tokens_user}'s entries for one {@code user_id} are in physical
   *     order — the order a forward index scan, a seq scan and a bitmap heap scan all use — and
   *     PostgreSQL does not parallelise DML. So every plan either statement can choose locks the
   *     overlapping subset in the same relative order. That is a property of the current index set
   *     and scan directions, not of this code: a new index, a forced backward scan or a plan change
   *     could break it without either query being edited. Reasoned out rather than staged; the
   *     experiment that would settle it is {@code SET enable_seqscan = off} on the {@code UPDATE}
   *     side with a backward index scan.
   * @implNote A bulk delete, so the persistence context is not synchronised with it — the same
   *     caveat the updates above carry. The job holds no entities, so nothing observes it.
   * @return how many rows were removed
   */
  @Modifying
  @Transactional
  @Query("DELETE FROM RefreshToken t WHERE t.expiresAt < :cutoff")
  int deleteExpiredBefore(@Param("cutoff") Instant cutoff);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query("DELETE FROM RefreshToken t WHERE t.userId = :userId")
  int purgeForUser(@Param("userId") UUID userId);
}
