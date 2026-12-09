package com.reprise.auth;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.auth.dto.request.LoginRequest;
import com.reprise.auth.dto.request.RegisterRequest;
import com.reprise.auth.dto.response.TokenPairResponse;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.place.PlaceSeeder;
import com.reprise.user.CredentialsChangeRecorder;
import com.reprise.user.Role;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

import lombok.RequiredArgsConstructor;

/**
 * Who may have a session, and on what evidence: registration against an invitation, and login
 * against a credential. What keeps one alive afterwards — rotation and logout — is {@link
 * RefreshRotationService}; what a session is physically made of is {@link TokenPairIssuer}. This
 * class decides, those two carry it.
 *
 * <p>The type is package-private while its transactional methods are public — a non-public
 * {@code @Transactional} method gets no transaction attribute at all ({@link InviteService}).
 */
@Service
@RequiredArgsConstructor
class AuthService {

  /**
   * Compared against when no account matches, so an unknown email costs the same as a known one.
   * Without this the response time answers "does this address have an account?".
   */
  private static final String DUMMY_HASH =
      "$2a$12$C6UzMDM.H6dfI/f/IKcEe.Nx1Xo9dZ9J7uHhKPEHOoU0JZ2f5R0kK";

  private static final String INVALID_CREDENTIALS = "Email or password is incorrect";

  /** As {@code V1__create_users_and_auth.sql} names it; matched by name in {@link #insert}. */
  private static final String EMAIL_INDEX = "idx_users_email";

  private final UserRepository userRepository;
  private final RefreshTokenRepository refreshTokenRepository;
  private final InviteService inviteService;
  private final PasswordEncoder passwordEncoder;
  private final CredentialsChangeRecorder credentialsChangeRecorder;
  private final TokenPairIssuer tokenPairIssuer;
  private final PlaceSeeder placeSeeder;
  private final Clock clock;

  /**
   * One transaction for the whole enrolment: the account is created and the seat is consumed
   * together, or neither happens. Splitting them leaves a window in which two callers presenting
   * the same code both pass the check and both get an account.
   */
  @Transactional
  public TokenPairResponse register(RegisterRequest request, String userAgent) {
    boolean bootstrap = inviteService.isBootstrapCode(request.inviteCode());
    Invite invite =
        bootstrap ? null : inviteService.requireOpenInvite(request.inviteCode(), request.email());

    // Deliberately the same refusal as a bad invite, in the same words: a distinct "already
    // registered" response would let anyone holding one open invite enumerate the user list.
    // findByEmail casts the parameter to citext, so this agrees with the unique index it is
    // there to pre-empt; a case-sensitive lookup would let "Ada@..." through to fail as a 500.
    if (userRepository.findByEmail(request.email()).isPresent()) {
      throw new UnauthenticatedException(InviteService.REFUSAL);
    }

    User user = new User();
    user.setId(UuidV7.generate());
    user.setEmail(request.email());
    user.setPasswordHash(passwordEncoder.encode(request.password()));
    // Registration sets a credential, so it is this account's first stamp — and the pair below
    // is minted from the value this line writes, in this transaction, which is the only way the
    // token and the row can be guaranteed to agree.
    credentialsChangeRecorder.recordChange(user, clock.instant());
    user.setDisplayName(request.displayName());
    user.setRole(bootstrap ? Role.ADMIN : Role.USER);
    User saved = insert(user);

    // In this transaction deliberately. An AFTER_COMMIT listener would leave a registered user
    // with no places and nothing to retry it.
    placeSeeder.seedDefaults(saved.getId());

    if (invite != null) {
      inviteService.markAccepted(invite, saved.getId());
    }
    return tokenPairIssuer.issue(saved, UUID.randomUUID(), userAgent);
  }

  /**
   * Inserts the account, and answers a lost race for the address in the words a bad invite gets.
   *
   * <p>The duplicate check in {@link #register} cannot close this race: two registrations for one
   * address both read before either writes, so neither sees the other's uncommitted row under READ
   * COMMITTED, and the second meets {@code idx_users_email} instead — a <b>500</b> where every
   * other refusal here is a 401, constraint 16's one caller-provokable shape.
   *
   * <p><b>{@code saveAndFlush}, not {@code save}</b>, and that is the load-bearing half: the id is
   * client-assigned, so nothing forces an insert before the commit, and a violation raised by the
   * commit arrives after this method has returned where no catch here can reach it.
   *
   * <p>The catch is deliberately narrow. Only that one unique index is a refusal; a value too long
   * for its column or a null the schema forbids is a bug and stays a 500 — {@code
   * AuthRegistrationIT.should_escapeRatherThanCountAsARefusal_when_aRacerFailsUnexpectedly} says
   * so, and is why this does not catch every {@code DataIntegrityViolationException}: renaming the
   * index reds that test instead of passing quietly.
   *
   * @implNote The flush takes a {@code users} row lock earlier in the transaction than before.
   *     Nothing after it waits for an advisory lock — {@code lockBootstrap} is already held or
   *     never taken, and registration takes no user or family lock at all — so the rule {@link
   *     RefreshTokenRepository#lockUser} states is untouched.
   */
  private User insert(User user) {
    try {
      return userRepository.saveAndFlush(user);
    } catch (DataIntegrityViolationException e) {
      if (!(e.getCause() instanceof ConstraintViolationException violation)
          || !EMAIL_INDEX.equals(violation.getConstraintName())) {
        throw e;
      }
      // Deliberately without the cause: it carries the address in its message, and constraint 17
      // is not qualified by which level somebody later decides to log a chain at.
      throw new UnauthenticatedException(InviteService.REFUSAL);
    }
  }

  /**
   * Read, verify, lock, re-read, mint — in that order, and the order is the point.
   *
   * <p>bcrypt at strength 12 costs roughly 200 ms, spent here between reading the stored hash and
   * writing anything. A password reset or a {@code PUT /users/me/password} committing inside that
   * window ends every session it can see, and the token this login is about to insert is not one of
   * them — so without the check below a login that began before the change lands a live thirty-day
   * session behind the sweep's snapshot and outlives it.
   *
   * <p>{@link RefreshTokenRepository#lockUser} closes that, because every transaction that changes
   * an existing hash takes the same lock before its first write — that note enumerates who, and the
   * two paths excepted. While this transaction holds it no change can be in flight, and one that
   * already committed is visible to the fresh READ COMMITTED snapshot the re-read takes. So either
   * the hash is still the one verified, and the sweep waiting on this lock then takes its snapshot
   * after this token is committed and revokes it; or it is not, and this login is refused.
   *
   * <p>Refused in the ordinary words, deliberately. The caller supplied a password that was right
   * when it was read and stale when it was checked, and saying so would distinguish a refusal by
   * its cause. Constraint 16 carves out no exception for the honest case, and the remedy is the
   * same either way: log in again with the password they now have.
   *
   * @implNote Nothing before the lock holds a row lock — a plain {@code SELECT} takes none — so
   *     this path waits for the advisory lock holding nothing and can never be the "holds a row,
   *     waits for the advisory lock" edge of the deadlock cycle. Locking the credential read
   *     instead ({@code ... FOR SHARE}) would supply exactly that edge, and would also let any
   *     anonymous caller pin a row lock on a stranger's account for 200 ms per wrong guess. The
   *     full argument is on {@link RefreshTokenRepository#lockUser}.
   * @implNote The lock belongs here, not inside {@link TokenPairIssuer}, which {@link #register}
   *     also calls: by then registration holds an inserted user and a spent invite, so a lock in
   *     the shared mechanism would be a transaction holding rows and waiting for an advisory lock.
   *     Registration needs none — nobody can be changing the password of an account that did not
   *     exist a moment ago.
   */
  @Transactional
  public TokenPairResponse login(LoginRequest request, String userAgent) {
    Optional<User> found = userRepository.findByEmail(request.email());
    String hash = found.map(User::getPasswordHash).orElse(DUMMY_HASH);
    boolean matches = passwordEncoder.matches(request.password(), hash);
    if (found.isEmpty() || !matches) {
      throw new UnauthenticatedException(INVALID_CREDENTIALS);
    }
    User user = found.get();
    refreshTokenRepository.lockUser(user.getId());
    // A scalar projection, never findById: the identity map would answer an entity load with the
    // instance holding the very hash this line distrusts. See UserRepository.findPasswordHashById.
    if (userRepository.findPasswordHashById(user.getId()).filter(hash::equals).isEmpty()) {
      throw new UnauthenticatedException(INVALID_CREDENTIALS);
    }
    return tokenPairIssuer.issue(user, UUID.randomUUID(), userAgent);
  }
}
