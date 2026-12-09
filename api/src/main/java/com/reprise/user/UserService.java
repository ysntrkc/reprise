package com.reprise.user;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.auth.RefreshTokenRevoker;
import com.reprise.exception.IncorrectCurrentPasswordException;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.user.dto.request.ChangePasswordRequest;
import com.reprise.user.dto.request.UpdateProfileRequest;
import com.reprise.user.dto.response.UserResponse;

import lombok.RequiredArgsConstructor;

/**
 * The authenticated caller's own account: reading it, patching it, and replacing its password.
 * Every method is keyed on the caller's own id, so there is no path here that reaches another
 * account.
 *
 * <p>The type is package-private while its transactional methods are public, for the reason {@code
 * InviteService} records: Spring computes no transaction attribute for a non-public method, so a
 * package-private {@code @Transactional} would silently run with no transaction at all.
 */
@Service
@RequiredArgsConstructor
class UserService implements UserProfileReader {

  private final UserRepository userRepository;
  private final PasswordEncoder passwordEncoder;
  private final RefreshTokenRevoker refreshTokenRevoker;
  private final CredentialsChangeRecorder credentialsChangeRecorder;
  private final UserMapper userMapper;
  private final Clock clock;

  @Override
  @Transactional(readOnly = true)
  public UserResponse profile(UUID userId) {
    return userMapper.toResponse(require(userId));
  }

  /**
   * A patch: a field the request does not name is left as it was, rather than blanked. The
   * distinction is the endpoint's whole meaning — a client that sends one field must not have to
   * send the other three to keep them.
   *
   * <p>It holds at the SQL level only because {@code User} is {@code @DynamicUpdate}. A static
   * UPDATE carries every mapped column, so this method would write back the {@code password_hash}
   * it loaded — leaving a rename that raced a password change to revive the retired credential,
   * while the sessions stayed swept and nothing looked wrong. Do not save a {@code User} loaded in
   * one transaction and mutated across a window without reading that annotation's javadoc first.
   */
  @Transactional
  public UserResponse updateProfile(UUID userId, UpdateProfileRequest request) {
    User user = require(userId);
    if (request.displayName() != null) {
      user.setDisplayName(request.displayName());
    }
    if (request.locale() != null) {
      user.setLocale(request.locale());
    }
    if (request.unitSystem() != null) {
      user.setUnitSystem(request.unitSystem());
    }
    if (request.timezone() != null) {
      user.setTimezone(request.timezone());
    }
    return userMapper.toResponse(userRepository.save(user));
  }

  /**
   * Replaces the password and ends every session the account has.
   *
   * <p>The sweep runs first, and that ordering is load-bearing rather than a matter of taste.
   * {@code RefreshTokenRevoker.revokeAllForUser} takes the per-user advisory lock, and it has to be
   * taken before this transaction touches a row. Dirtying the loaded {@link User} is enough to
   * count as touching one: Hibernate auto-flushes the pending {@code UPDATE users} before the next
   * native query, which is what the lock is, so a change that swept afterwards would be holding
   * that row while it waited for the lock — the third edge of the deadlock cycle {@code
   * RefreshTokenRepository.lockUser} documents, and the same ordering {@code
   * PasswordResetService.reset} keeps for the same reason. Measured against a real PostgreSQL
   * rather than assumed: before the native query a second connection takes {@code FOR UPDATE} on
   * that row freely, and after it that connection blocks until the transaction ends.
   *
   * <p>Sweeping first costs nothing: both statements commit together, so no client ever observes
   * the intermediate state.
   *
   * <p>"Every session" means every refresh token <em>and</em> every access token. The refresh
   * tokens are swept above. An access token is a signed bearer credential no table is consulted
   * for, so it cannot be swept — it is ended instead by {@link CredentialsChangeRecorder}, which
   * stamps {@code users.credentials_changed_at} with the value every access token carries as a
   * claim, so a token minted before this line stops matching the row. Recovery does the same. It
   * costs a lookup per authenticated request, served from memory and reaching the database only on
   * a miss.
   *
   * <p>A login already in flight is covered, exactly as in recovery, and by the same mechanism:
   * {@code AuthService.login} takes this same lock after its bcrypt verification and re-reads the
   * stored hash under it, so a login that began before this change refuses rather than minting a
   * session the sweep above has already missed. That re-read is worth something only while every
   * transaction that changes an existing hash keeps taking the lock before its first write, as this
   * one does: it is what lets a login holding the lock conclude that no change is <em>in
   * flight</em>, rather than merely that none has committed yet. {@link #updateProfile} is the near
   * miss — it is exempt only because {@code User} is {@code @DynamicUpdate}, so its patch never
   * carries a password_hash it did not set. See {@code RefreshTokenRepository.lockUser} for the
   * full list.
   */
  @Transactional
  public void changePassword(UUID userId, ChangePasswordRequest request) {
    Instant now = clock.instant();
    User user = require(userId);
    // Requiring the current password means a stolen access token alone cannot take the account.
    if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
      // 403, not 401: a client reads 401 as an expired token and signs the user out over a typo.
      throw new IncorrectCurrentPasswordException("Current password is incorrect");
    }
    // Before the write, not after it: see the note above.
    refreshTokenRevoker.revokeAllForUser(userId, now);
    user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
    // With the hash, on this side of the sweep, and through the recorder rather than the setter.
    // Setting it dirties the row exactly as the hash does, so a stamp taken before the sweep
    // would be a transaction holding a row while it waited for the user lock.
    credentialsChangeRecorder.recordChange(user, now);
    userRepository.save(user);
  }

  /**
   * 401, not 404. Every route here is {@code /me}, so this id came out of a signed token and never
   * out of a path: there is no resource the caller asked for and failed to find, only a credential
   * that no longer names anybody. The contract documents 200/401 for all three endpoints and no
   * 404, and a 404 would be a refusal that tells whoever holds the token which of the two things
   * went wrong — the distinction constraint 16 exists to deny.
   *
   * <p>Reachable, not theoretical. {@code JwtService} refuses a token whose account has no {@code
   * credentials_changed_at} row, but it reads that column through a cache no {@code DELETE} can be
   * observed by, so for up to {@code CachingCredentialsChangeTracker.MAX_STALENESS} after a row is
   * removed without {@link CredentialsChangeRecorder#forget} the filter still admits the principal
   * and lands here. {@code CredentialChangeIT} stages exactly that and watched it answer 404.
   *
   * <p>The message is the entry point's own wording ({@code SecurityProblemResponses.commence}), so
   * a caller cannot tell this refusal from the one a missing or expired token gets.
   */
  private User require(UUID userId) {
    return userRepository
        .findById(userId)
        .orElseThrow(() -> new UnauthenticatedException("Authentication is required"));
  }
}
