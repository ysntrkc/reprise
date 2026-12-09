package com.reprise.user;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

import com.reprise.common.entity.BaseEntity;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

/**
 * An account. Owner of every other record in the system.
 *
 * <p>{@link DynamicUpdate} is load-bearing, not a performance tweak. Without it Hibernate emits one
 * static {@code UPDATE users SET email=?, password_hash=?, display_name=?, …} carrying every mapped
 * column on every write, with the values the transaction loaded — so a transaction that dirtied
 * only {@code display_name} still writes back the {@code password_hash} it read. A {@code PATCH
 * /users/me} in flight while a password change commits then reverts it and revives a credential its
 * owner has just retired, with the sessions still swept so nothing looks wrong until the old
 * password opens the account. Reproduced against a real PostgreSQL before this annotation existed;
 * {@code UserProfileIT.should_keepTheNewPassword_when_aProfilePatchIsInFlightAsThePasswordChanges}
 * is the standing guard.
 *
 * <p>It is also what keeps the invariant {@code RefreshTokenRepository.lockUser} documents true:
 * with only the dirty columns written, the transactions that change an existing {@code
 * password_hash} are exactly the two that take that lock. Removing this annotation silently adds a
 * third, and the login re-read cannot see it — the reversion happens after the login window closes.
 *
 * <p>It now guards a second column for the same reason. {@link #credentialsChangedAt} is what every
 * access token is checked against, so a static UPDATE from a profile patch writes back the stamp it
 * loaded alongside the hash — and readmits, for the rest of their fifteen minutes, exactly the
 * access tokens the password change had just ended. The two columns fail together, which is at
 * least honest: no state exists in which the credential is new and the tokens are old.
 *
 * <p>The protection has one premise: it works by diffing against the loaded state, so it holds only
 * for a <em>managed</em> instance. A detached {@code User} passed to {@code save()} is merged, and
 * the merge writes back every field it carries — including a {@code password_hash} that has since
 * changed. No path does that today, and none should: load, mutate, let the transaction flush.
 *
 * <p>Scoped to this entity rather than applied across the repository: it is the credential column
 * that makes a stale write dangerous, and no test demands it anywhere else yet.
 */
@Entity
@Table(name = "users")
@DynamicUpdate
@Getter
@Setter
public class User extends BaseEntity {

  /**
   * V1 declares this column citext, which the driver reports as Types#OTHER. Without the explicit
   * definition Hibernate expects varchar and ddl-auto: validate rejects the mapping at startup.
   */
  @Column(name = "email", nullable = false, columnDefinition = "citext")
  private String email;

  @Column(name = "password_hash", nullable = false)
  private String passwordHash;

  /**
   * When {@link #passwordHash} was last set. Every access token carries this value as a claim and
   * {@code JwtService.parse} refuses a token that does not match it, which is what makes "a
   * password change ends every session" cover the fifteen minutes an already-issued access token
   * would otherwise keep working for.
   *
   * <p>Set only through {@link CredentialsChangeRecorder}, never with the setter: the recorder also
   * arranges for the cached copy of this column to be dropped when the transaction ends, and a
   * stamp without that eviction leaves the retired token being checked against a value that no
   * longer exists.
   *
   * <p>Written by exactly the transactions that write {@link #passwordHash}, and always with it.
   * That pairing is what lets {@code AuthService.login} keep re-reading only the hash: a hash that
   * has not moved implies a stamp that has not moved either.
   */
  @Setter(AccessLevel.PACKAGE)
  @Column(name = "credentials_changed_at", nullable = false)
  private Instant credentialsChangedAt;

  @Column(name = "display_name", nullable = false)
  private String displayName;

  @Column(name = "locale", nullable = false)
  private String locale = "en-GB";

  @Enumerated(EnumType.STRING)
  @Column(name = "unit_system", nullable = false)
  private UnitSystem unitSystem = UnitSystem.METRIC;

  @Column(name = "timezone", nullable = false)
  private String timezone = "Europe/Istanbul";

  @Enumerated(EnumType.STRING)
  @Column(name = "role", nullable = false)
  private Role role = Role.USER;

  @Column(name = "email_verified_at")
  private Instant emailVerifiedAt;

  @Column(name = "deletion_requested_at")
  private Instant deletionRequestedAt;
}
