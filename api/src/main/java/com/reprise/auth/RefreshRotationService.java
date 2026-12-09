package com.reprise.auth;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.auth.dto.request.RefreshRequest;
import com.reprise.auth.dto.response.TokenPairResponse;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

import lombok.RequiredArgsConstructor;

/**
 * What keeps a session alive and what ends it: rotation against a refresh generation, and logout.
 * {@link AuthService} decides who may have a session at all; this class governs the chain that
 * session becomes, and {@link TokenPairIssuer} mints each link of it.
 *
 * <p>Split from {@link AuthService} by concern and by lock, not by collaborator: the two share four
 * of them, and a seam drawn where the injection lists stop overlapping would not have found this
 * one. Every public method here takes {@link RefreshTokenRepository#lockFamily} and reasons about
 * one family's generations; nothing here reads an invitation, a password or a credential stamp, and
 * nothing in {@code AuthService} reads a refresh row except {@code login}'s user lock.
 *
 * <p>The type is package-private while its transactional methods are public — a non-public
 * {@code @Transactional} method gets no transaction attribute at all ({@link InviteService}).
 */
@Service
@RequiredArgsConstructor
class RefreshRotationService {

  private static final Logger LOG = LoggerFactory.getLogger(RefreshRotationService.class);

  /**
   * The single answer to an unknown token, an expired one, a revoked one and a replayed one. The
   * server treats the last of those very differently — it ends the family — but the client is told
   * only that it must log in again: a distinct "that token was already used" would confirm to
   * whoever stole it that they hold a real one.
   */
  private static final String INVALID_SESSION = "Session is no longer valid";

  private final UserRepository userRepository;
  private final RefreshTokenRepository refreshTokenRepository;
  private final TokenPairIssuer tokenPairIssuer;
  private final Clock clock;

  /**
   * Rotation: the presented generation is spent and its successor issued in the same family, both
   * or neither.
   *
   * <p>{@code noRollbackFor} is what makes theft detection real rather than logged. The family
   * revocation below is performed and then immediately refused, and a refusal that rolls back takes
   * the revocation with it — the reuse would be detected, warned about, and undone, leaving the
   * stolen chain alive. Nothing else here writes before a refusal, so committing on the way out
   * commits exactly the revocation and nothing more.
   */
  @Transactional(noRollbackFor = UnauthenticatedException.class)
  public TokenPairResponse refresh(RefreshRequest request, String userAgent) {
    Instant now = clock.instant();
    RefreshToken stored =
        refreshTokenRepository
            .findByTokenHash(TokenHasher.sha256Hex(request.refreshToken()))
            .orElseThrow(() -> new UnauthenticatedException(INVALID_SESSION));
    // Everything below decides the fate of this chain, and every branch of it is read-then-write.
    // Held until this transaction ends, so a rotation and a revocation of one family cannot
    // overlap and no sweep can run against a snapshot that predates a successor.
    //
    // The user lock is the same argument one level up, for the sweep a password reset performs:
    // that one crosses every family this user has, so it cannot take the family lock, and
    // without this a successor committed behind its snapshot is a session that outlives the
    // password change. Always taken in this order — user, then family — so the two locks can
    // never be held in opposite orders by two callers.
    refreshTokenRepository.lockUser(stored.getUserId());
    refreshTokenRepository.lockFamily(stored.getFamilyId());

    if (stored.getRevokedAt() != null) {
      throw endFamily(stored, now);
    }
    if (!stored.getExpiresAt().isAfter(now)) {
      throw new UnauthenticatedException(INVALID_SESSION);
    }
    User user =
        userRepository
            .findById(stored.getUserId())
            .orElseThrow(() -> new UnauthenticatedException(INVALID_SESSION));

    // Spending the generation is the decision, not the check above: two clients presenting the
    // same live token both pass that check, and both would be issued a successor — one chain
    // forked in two, neither ever colliding with the other again, reuse detection dead for the
    // rest of the session. The conditional update lets exactly one of them win.
    if (refreshTokenRepository.revokeGeneration(stored.getId(), now) == 0) {
      throw endFamily(stored, now);
    }
    // The statement above bypasses the persistence context, so the loaded copy is brought level
    // with the row by hand rather than left claiming this generation is still usable. It costs a
    // second, identical UPDATE at flush; an entity that lies about a spent credential costs more.
    stored.setRevokedAt(now);
    return tokenPairIssuer.issue(user, stored.getFamilyId(), userAgent);
  }

  /**
   * Ends the session the token belongs to — the whole family, not merely this generation, so the
   * device cannot rotate its way back in.
   *
   * <p>Idempotent by design: a client clearing a token it already lost must not see an error.
   * Deliberately silent when the token belongs to somebody else too, for the same reason: {@code
   * /auth/logout} is the one auth endpoint that requires a JWT, so the caller is known, and the
   * family is taken from a row matched by digest and confirmed to be theirs. A distinguishable
   * answer would turn the endpoint into a test for whether a guessed value is a live token.
   */
  @Transactional
  public void logout(UUID userId, RefreshRequest request) {
    refreshTokenRepository
        .findByTokenHash(TokenHasher.sha256Hex(request.refreshToken()))
        .filter(token -> token.getUserId().equals(userId))
        .ifPresent(
            token -> {
              // Under the same lock rotation takes, and for the same reason: a logout racing a
              // background refresh would otherwise sweep from a snapshot taken before the new
              // generation existed, answer 204, and leave a token live for its full 30 days.
              // "Log me out" is a promise, not a best effort.
              refreshTokenRepository.lockFamily(token.getFamilyId());
              refreshTokenRepository.revokeFamily(token.getFamilyId(), clock.instant());
            });
  }

  /**
   * Re-presenting a rotated token means two parties hold this chain: the legitimate client and
   * whoever copied it. There is no way to tell which is which, so the whole family ends and both
   * must log in again.
   *
   * <p>One sweep is enough, and only because {@link #refresh} already holds the family lock: no
   * rotation of this family can be in flight, so there is no generation this statement's snapshot
   * could miss and none can be inserted behind it. Without that lock a single sweep leaves a
   * concurrently-created successor alive and a retry loop does not find it either — see {@code
   * RefreshTokenRepository.lockFamily}. Every caller must hold the lock before calling this.
   *
   * <p>Returns the refusal rather than throwing it, so the call site reads as the {@code throw} it
   * is and the compiler can see the flow ends there.
   */
  private UnauthenticatedException endFamily(RefreshToken stored, Instant now) {
    LOG.warn(
        "Refresh token reuse detected for family {}; revoking the family", stored.getFamilyId());
    refreshTokenRepository.revokeFamily(stored.getFamilyId(), now);
    return new UnauthenticatedException(INVALID_SESSION);
  }
}
