package com.reprise.auth;

import java.time.Instant;
import java.util.UUID;

/**
 * Lets other packages end a user's sessions without reaching into auth's internals. {@code
 * RefreshTokenRepository} is package-private and stays that way: sessions are this package's
 * business, and one method is the whole of what anyone else needs.
 */
public interface RefreshTokenRevoker {

  /**
   * Ends every session the user has, and takes the lock that makes the sweep mean something.
   *
   * <p><b>Call this before your own transaction writes anything.</b> The lock is a PostgreSQL
   * advisory lock taken inside this call, and a caller that has already dirtied a row is holding a
   * row lock while it waits for it — which is exactly the deadlock cycle {@code
   * RefreshTokenRepository.lockUser} documents, and exactly the ordering {@code
   * PasswordResetService.reset} keeps. Everything commits with the caller's transaction, so the
   * statement order within it is otherwise free.
   *
   * @param at the revocation timestamp, from the caller's injected {@code Clock}
   */
  void revokeAllForUser(UUID userId, Instant at);
}
