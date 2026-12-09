package com.reprise.oauth;

import java.time.Clock;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/** Implements the published {@link OAuthGrantRevoker} port and revokes single grants. */
@Component
@RequiredArgsConstructor
class GrantRevocation implements OAuthGrantRevoker {

  private final OAuthGrantRepository grants;
  private final Clock clock;
  private final AuthorizationCodes codes;
  private final PendingRequests pending;

  @Override
  @Transactional
  public void revokeAll(UUID userId) {
    grants.revokeAllForUser(userId, clock.instant());
    codes.forgetUser(userId);
    pending.forgetUser(userId);
  }

  /**
   * Revokes one grant in its own transaction, so the revocation commits even when the caller's
   * transaction rolls back (a replayed refresh token is refused, and the refusal rolls back).
   *
   * <p>Never call while holding this grant's row lock: the new transaction would wait on it.
   */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  void revokeNow(UUID grantId) {
    grants.revoke(grantId, clock.instant());
  }
}
