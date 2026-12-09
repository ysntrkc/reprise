package com.reprise.auth;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/**
 * The one thing {@code user} needs from {@code auth}, and nothing more. Package-private class,
 * public method: the method implements a public interface, and a non-public {@code @Transactional}
 * method would be silently ignored by Spring anyway.
 */
@Component
@RequiredArgsConstructor
class DefaultRefreshTokenRevoker implements RefreshTokenRevoker {

  private final RefreshTokenRepository refreshTokenRepository;

  /**
   * Locks, then sweeps — the ordering {@code RefreshTokenRepository.revokeAllForUser} requires of
   * every caller. The lock is taken here rather than left to the caller because the repository that
   * exposes it is package-private, so no other package could take it, and a seam that let callers
   * forget it would be a seam that quietly leaves sessions alive.
   *
   * <p>Propagation is the default {@code REQUIRED} deliberately: the lock is transaction-scoped, so
   * a new transaction here would release it at this method's own commit and protect nothing. It
   * joins the caller's transaction and is held until the caller commits.
   */
  @Override
  @Transactional
  public void revokeAllForUser(UUID userId, Instant at) {
    refreshTokenRepository.lockUser(userId);
    refreshTokenRepository.revokeAllForUser(userId, at);
  }
}
