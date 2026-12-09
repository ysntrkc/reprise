package com.reprise.user;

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

public interface UserRepository extends JpaRepository<User, UUID> {

  /**
   * Case-insensitive by the database's own doing, but only because of the cast. JDBC binds the
   * parameter as {@code varchar}, and PostgreSQL resolves {@code citext = varchar} through the
   * implicit citext-to-text cast — a case-<em>sensitive</em> {@code text = text} comparison, so a
   * derived {@code findByEmail} silently misses "User@Example.com" when asked for
   * "user@example.com". Casting the parameter instead keeps both sides {@code citext}, which is
   * also what the unique index on the column compares, so this lookup and that constraint agree.
   */
  @Query(value = "SELECT * FROM users WHERE email = CAST(:email AS citext)", nativeQuery = true)
  Optional<User> findByEmail(@Param("email") String email);

  /**
   * The stored hash, read past the persistence context. {@code AuthService.login} uses it to check
   * that the credential it verified is still the credential on the row before it mints a session;
   * see that method for the ordering the check depends on.
   *
   * <p>A scalar projection rather than {@link #findById}, and that is the whole reason this method
   * exists. The login has already loaded the row through {@link #findByEmail}, so a second entity
   * load is answered from the identity map with the instance already in memory — the very hash the
   * re-read is there to distrust. A projection has no managed instance to be served from, so it is
   * a real statement, on the fresh READ COMMITTED snapshot every statement takes, and a change
   * another transaction has committed since is visible to it.
   *
   * <p>Only meaningful while the caller holds {@code RefreshTokenRepository.lockUser}: without it
   * the answer can be stale again before the next statement runs. And only meaningful to a caller
   * that has not itself dirtied the row — Hibernate auto-flushes before the query, so such a caller
   * reads back its own uncommitted write and learns nothing.
   */
  @Query("SELECT u.passwordHash FROM User u WHERE u.id = :id")
  Optional<String> findPasswordHashById(@Param("id") UUID id);

  /**
   * When this account's credential was last set. Read on every authenticated request — through the
   * cache in {@code CachingCredentialsChangeTracker}, so this statement runs only on a miss.
   *
   * <p>A scalar projection rather than {@link #findById} for a second reason on top of the one
   * {@link #findPasswordHashById} gives: the caller is the JWT filter, which runs before any
   * transaction the request will open and outside {@code open-in-view}, so an entity load here
   * would build and discard a persistence context per request for one column.
   */
  @Query("SELECT u.credentialsChangedAt FROM User u WHERE u.id = :id")
  Optional<Instant> findCredentialsChangedAtById(@Param("id") UUID id);

  /** Number of accounts with the given role. Used to prevent deleting the last administrator. */
  long countByRole(Role role);

  @Query("SELECT u.id FROM User u WHERE u.deletionRequestedAt <= :cutoff")
  List<UUID> findDueIds(@Param("cutoff") Instant cutoff);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT u FROM User u WHERE u.id = :id")
  Optional<User> findByIdForUpdate(@Param("id") UUID id);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(value = "DELETE FROM users WHERE id = :id", nativeQuery = true)
  int purgeById(@Param("id") UUID id);

  /** True when any account exists. Gates the bootstrap invite code. */
  boolean existsBy();

  /**
   * Serialises the bootstrap gate. {@link #existsBy()} is a check whose act is minting the first
   * administrator, and nothing in the schema constrains that: two registrations presenting the
   * bootstrap code together both read an empty table under READ COMMITTED — each statement takes
   * its own snapshot and neither sees the other's uncommitted row — so both are admitted and the
   * system ends up with two owners. Callers take this lock <em>before</em> the read; the loser
   * waits, then reads a table that is no longer empty and is refused like any other bad code.
   *
   * @implNote The lock is transaction-scoped, so it is released by the caller's commit or rollback
   *     and never leaks. It therefore only means anything inside a transaction that spans the check
   *     and the insert, which is why {@code InviteService.isBootstrapCode} demands one. The key is
   *     an arbitrary constant; it only has to be unique within this application.
   */
  @Query(value = "SELECT pg_advisory_xact_lock(8575310)", nativeQuery = true)
  void lockBootstrap();
}
