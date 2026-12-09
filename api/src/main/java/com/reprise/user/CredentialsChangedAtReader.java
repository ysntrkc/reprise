package com.reprise.user;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Answers when an account's credential was last set. The read half of {@code
 * users.credentials_changed_at}; {@link CredentialsChangeRecorder} is the write half, and they are
 * separate interfaces because their callers are: {@code com.reprise.security} verifies tokens and
 * must never be able to stamp the column, while the three services that stamp it never read it
 * back.
 *
 * <p>Consulted on <em>every</em> authenticated request, by {@code JwtService.parse}. The
 * implementation is expected to answer without a database read on the common path; what it must
 * never do is answer with a value older than one a committed transaction has written, because a
 * stale answer here readmits a token a password change was supposed to have ended.
 *
 * @see CredentialsChangeRecorder
 */
public interface CredentialsChangedAtReader {

  /**
   * @return the stamp on that account, or empty when no such account exists — which is not
   *     "unchanged" and must be read as a refusal by every caller
   */
  Optional<Instant> forUser(UUID userId);
}
